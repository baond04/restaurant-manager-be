package com.restaurant.manager.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.restaurant.manager.exception.ApiException;

/**
 * Refresh token: chuỗi ngẫu nhiên 256 bit, Redis chỉ giữ SHA-256 của nó (lộ Redis cũng không dùng lại được token).
 * Mỗi lần refresh xóa token cũ và cấp token mới (xoay vòng), giữ nguyên thông tin thiết bị.
 * Khóa Redis:
 *   rt:{hash}       → userId (hết hạn sau 7 ngày)
 *   rtm:{hash}      → "thiết bị|IP|thời điểm đăng nhập" (cùng hạn)
 *   us:{userId}     → tập các hash đang hiệu lực, để liệt kê và thu hồi phiên
 *   rl:{loại}:{key} → đếm số lần thử (đăng nhập sai, quên mật khẩu, đánh giá)
 *   pr:{hash}       → userId của link đặt lại mật khẩu (30 phút, dùng một lần)
 */
@Component
public class TokenStore {

	public static final Duration REFRESH_TTL = Duration.ofDays(7);
	private static final int MAX_FAILS = 5;
	private static final Duration FAIL_WINDOW = Duration.ofMinutes(15);
	private static final Duration RESET_TTL = Duration.ofMinutes(30);

	private final StringRedisTemplate redis;
	private final SecureRandom random = new SecureRandom();

	public TokenStore(StringRedisTemplate redis) {
		this.redis = redis;
	}

	public record SessionInfo(String id, String device, String ip, Instant createdAt, boolean current) {
	}

	public String issue(long userId, String device, String ip) {
		return issue(userId, clean(device) + "|" + clean(ip) + "|" + Instant.now());
	}

	private String issue(long userId, String meta) {
		String token = randomToken();
		String h = sha256(token);
		redis.opsForValue().set("rt:" + h, String.valueOf(userId), REFRESH_TTL);
		redis.opsForValue().set("rtm:" + h, meta, REFRESH_TTL);
		redis.opsForSet().add("us:" + userId, h);
		redis.expire("us:" + userId, REFRESH_TTL);
		return token;
	}

	public record Rotated(long userId, String token) {
	}

	/** Đổi token cũ lấy token mới (giữ thông tin thiết bị); token không còn (hết hạn, đã dùng, đã đăng xuất) thì 401. */
	public Rotated rotate(String token) {
		String h = token == null ? null : sha256(token);
		String userId = h == null ? null : redis.opsForValue().getAndDelete("rt:" + h);
		if (userId == null) {
			throw ApiException.unauthorized("Phiên đăng nhập đã hết hạn, vui lòng đăng nhập lại");
		}
		String meta = redis.opsForValue().getAndDelete("rtm:" + h);
		redis.opsForSet().remove("us:" + userId, h);
		long id = Long.parseLong(userId);
		return new Rotated(id, issue(id, meta == null ? "||" + Instant.now() : meta));
	}

	public void revoke(String token) {
		if (token != null) {
			revokeHash(sha256(token));
		}
	}

	private void revokeHash(String h) {
		String userId = redis.opsForValue().getAndDelete("rt:" + h);
		redis.delete("rtm:" + h);
		if (userId != null) {
			redis.opsForSet().remove("us:" + userId, h);
		}
	}

	/** Các phiên còn hiệu lực của người dùng, mới nhất trước; current = phiên của cookie đang gửi lên. */
	public List<SessionInfo> sessions(long userId, String currentToken) {
		String cur = currentToken == null ? null : sha256(currentToken);
		var out = new ArrayList<SessionInfo>();
		for (String h : members(userId)) {
			String meta = redis.opsForValue().get("rtm:" + h);
			if (meta == null || redis.opsForValue().get("rt:" + h) == null) {
				redis.opsForSet().remove("us:" + userId, h); // đã hết hạn
				continue;
			}
			String[] p = meta.split("\\|", 3);
			Instant at = p.length > 2 && !p[2].isBlank() ? Instant.parse(p[2]) : null;
			out.add(new SessionInfo(h.substring(0, 16), p[0], p.length > 1 ? p[1] : "", at, h.equals(cur)));
		}
		out.sort(Comparator.comparing(SessionInfo::createdAt, Comparator.nullsLast(Comparator.reverseOrder())));
		return out;
	}

	/** Thu hồi một phiên theo 16 ký tự đầu của hash (id hiển thị); chỉ tìm trong các phiên của chính người đó. */
	public void revokeSession(long userId, String id) {
		if (id == null || id.length() < 16) {
			throw ApiException.badRequest("Mã phiên không hợp lệ");
		}
		members(userId).stream().filter(h -> h.startsWith(id)).forEach(this::revokeHash);
	}

	/** Đăng xuất mọi thiết bị (sau khi đổi hoặc đặt lại mật khẩu), trừ phiên giữ lại (có thể null). */
	public void revokeAll(long userId, String keepToken) {
		String keep = keepToken == null ? null : sha256(keepToken);
		members(userId).stream().filter(h -> !h.equals(keep)).forEach(this::revokeHash);
	}

	public String issueReset(long userId) {
		String token = randomToken();
		redis.opsForValue().set("pr:" + sha256(token), String.valueOf(userId), RESET_TTL);
		return token;
	}

	public long consumeReset(String token) {
		String userId = token == null ? null : redis.opsForValue().getAndDelete("pr:" + sha256(token));
		if (userId == null) {
			throw ApiException.badRequest("Link đặt lại mật khẩu không đúng hoặc đã hết hạn");
		}
		return Long.parseLong(userId);
	}

	public void checkNotLocked(String key) {
		String n = redis.opsForValue().get("rl:login:" + key);
		if (n != null && Integer.parseInt(n) >= MAX_FAILS) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Sai quá 5 lần, thử lại sau 15 phút");
		}
	}

	public void recordFail(String key) {
		hit("login", key, FAIL_WINDOW);
	}

	public void clearFails(String key) {
		redis.delete("rl:login:" + key);
	}

	/** Đếm số lần trong cửa sổ thời gian; vượt giới hạn thì 429. */
	public void limit(String kind, String key, int max, Duration window, String message) {
		if (hit(kind, key, window) > max) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, message);
		}
	}

	private long hit(String kind, String key, Duration window) {
		Long n = redis.opsForValue().increment("rl:" + kind + ":" + key);
		if (n != null && n == 1) {
			redis.expire("rl:" + kind + ":" + key, window);
		}
		return n == null ? 0 : n;
	}

	private Set<String> members(long userId) {
		Set<String> m = redis.opsForSet().members("us:" + userId);
		return m == null ? Set.of() : m;
	}

	private static String clean(String s) {
		return s == null ? "" : s.replace('|', ' ').substring(0, Math.min(s.length(), 200));
	}

	private String randomToken() {
		byte[] raw = new byte[32];
		random.nextBytes(raw);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
	}

	static String sha256(String s) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

}
