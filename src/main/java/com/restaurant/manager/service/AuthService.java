package com.restaurant.manager.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.restaurant.manager.config.RestaurantProperties;
import com.restaurant.manager.dto.request.LoginRequest;
import com.restaurant.manager.dto.request.PasswordPolicy;
import com.restaurant.manager.dto.request.RegisterRequest;
import com.restaurant.manager.dto.response.AuthResponse;
import com.restaurant.manager.dto.response.UserResponse;
import com.restaurant.manager.entity.User;
import com.restaurant.manager.exception.ApiException;
import com.restaurant.manager.repository.RoleRepository;
import com.restaurant.manager.repository.UserRepository;
import com.restaurant.manager.security.JwtService;
import com.restaurant.manager.security.TokenStore;

/**
 * Đăng nhập, đăng ký, làm mới và hủy phiên, đổi và đặt lại mật khẩu, liệt kê thiết bị đăng nhập.
 * Sai 5 lần trong 15 phút thì khóa tạm. Nhân viên không có vai trò không đăng nhập được.
 */
@Service
public class AuthService {

	private final UserRepository users;
	private final RoleRepository roles;
	private final PasswordEncoder encoder;
	private final JwtService jwt;
	private final TokenStore tokens;
	private final MailService mail;
	private final RestaurantProperties restaurant;
	private final JdbcTemplate jdbc;

	public AuthService(UserRepository users, RoleRepository roles, PasswordEncoder encoder, JwtService jwt, TokenStore tokens, MailService mail,
			RestaurantProperties restaurant, JdbcTemplate jdbc) {
		this.users = users;
		this.roles = roles;
		this.encoder = encoder;
		this.jwt = jwt;
		this.tokens = tokens;
		this.mail = mail;
		this.restaurant = restaurant;
		this.jdbc = jdbc;
	}

	/** Kết quả gồm refresh token để controller đặt vào cookie. */
	public record Session(AuthResponse body, String refreshToken) {
	}

	/** Thiết bị và IP lưu kèm phiên để khách xem "Thiết bị đăng nhập". */
	public record Client(String device, String ip) {
	}

	@Transactional
	public Session login(LoginRequest req, Client client) {
		String key = req.login().trim().toLowerCase();
		tokens.checkNotLocked(key);
		User u = (key.contains("@") ? users.findByEmailIgnoreCase(key) : users.findByPhone(key)).orElse(null);
		boolean ok = u != null && u.getPasswordHash() != null && u.getKind().equals(req.kind()) && encoder.matches(req.password(), u.getPasswordHash())
				&& ("CUSTOMER".equals(u.getKind()) || u.getRoleId() != null);
		if (!ok) {
			tokens.recordFail(key);
			throw ApiException.unauthorized("Sai tài khoản hoặc mật khẩu");
		}
		if ("LOCKED".equals(u.getStatus())) {
			throw ApiException.forbidden();
		}
		tokens.clearFails(key);
		u.setLastLoginAt(Instant.now());
		return session(u, tokens.issue(u.getId(), client.device(), client.ip()));
	}

	@Transactional
	public Session register(RegisterRequest req, Client client) {
		if (users.existsByEmailIgnoreCase(req.email())) {
			throw ApiException.conflict("Email đã được dùng");
		}
		if (users.existsByPhone(req.phone())) {
			throw ApiException.conflict("Số điện thoại đã được dùng");
		}
		if (req.password().toLowerCase().contains(req.email().split("@")[0].toLowerCase())) {
			throw ApiException.badRequest("Mật khẩu không được chứa tên email");
		}
		var u = new User();
		u.setKind("CUSTOMER");
		u.setRoleId(roles.findByCode("CUSTOMER").map(r -> r.getId()).orElse(null));
		u.setFullName(req.fullName().trim());
		u.setEmail(req.email().trim().toLowerCase());
		u.setPhone(req.phone());
		u.setPasswordHash(encoder.encode(req.password()));
		u = users.save(u);
		// Lượt đặt bàn trước đây bằng số điện thoại này (khách gọi điện, nhân viên đặt hộ) về tài khoản mới
		jdbc.update("update reservations set customer_id = ? where guest_phone = ? and customer_id is null", u.getId(), u.getPhone());
		return session(u, tokens.issue(u.getId(), client.device(), client.ip()));
	}

	/** Đổi refresh token cũ lấy cặp token mới (token cũ bị hủy). */
	@Transactional(readOnly = true)
	public Session refresh(String refreshToken) {
		var r = tokens.rotate(refreshToken);
		User u = users.findById(r.userId()).orElseThrow(() -> ApiException.unauthorized("Tài khoản không còn"));
		if ("LOCKED".equals(u.getStatus())) {
			tokens.revoke(r.token());
			throw ApiException.forbidden();
		}
		return session(u, r.token());
	}

	public void logout(String refreshToken) {
		tokens.revoke(refreshToken);
	}

	@Transactional(readOnly = true)
	public AuthResponse me(long userId) {
		User u = users.findById(userId).orElseThrow(() -> ApiException.unauthorized("Tài khoản không còn"));
		return new AuthResponse(null, UserResponse.of(u), permissions(u));
	}

	/** Đổi mật khẩu: bắt buộc mật khẩu cũ; xong thì đăng xuất mọi thiết bị khác. */
	@Transactional
	public void changePassword(long userId, String oldPassword, String newPassword, String currentRefresh) {
		User u = users.findById(userId).orElseThrow(() -> ApiException.unauthorized("Tài khoản không còn"));
		tokens.limit("pwd", String.valueOf(userId), 5, Duration.ofMinutes(15), "Thử quá nhiều lần, đợi 15 phút");
		if (oldPassword == null || u.getPasswordHash() == null || !encoder.matches(oldPassword, u.getPasswordHash())) {
			throw ApiException.badRequest("Mật khẩu hiện tại không đúng");
		}
		checkPolicy(newPassword);
		if (encoder.matches(newPassword, u.getPasswordHash())) {
			throw ApiException.badRequest("Mật khẩu mới phải khác mật khẩu cũ");
		}
		u.setPasswordHash(encoder.encode(newPassword));
		tokens.revokeAll(userId, currentRefresh);
	}

	/**
	 * Quên mật khẩu: gửi link đặt lại (30 phút, dùng một lần) tới email. Luôn trả thành công dù email không tồn tại,
	 * để không ai dò được email nào đã đăng ký. Mỗi email tối đa 3 lần trong 15 phút.
	 */
	@Transactional(readOnly = true)
	public void forgot(String email) {
		if (email == null || email.isBlank()) {
			throw ApiException.badRequest("Nhập email");
		}
		String key = email.trim().toLowerCase();
		tokens.limit("forgot", key, 3, Duration.ofMinutes(15), "Đã gửi quá 3 lần, thử lại sau 15 phút");
		users.findByEmailIgnoreCase(key).filter(u -> !"LOCKED".equals(u.getStatus())).ifPresent(u -> {
			String link = restaurant.publicUrl() + ("STAFF".equals(u.getKind()) ? "/staff" : "") + "/reset-password?token=" + tokens.issueReset(u.getId());
			mail.send(u.getEmail(), "Đặt lại mật khẩu - " + restaurant.name(), "<p>Chào " + org.springframework.web.util.HtmlUtils.htmlEscape(u.getFullName())
					+ ",</p><p>Bấm vào link dưới đây để đặt mật khẩu mới (hết hạn sau 30 phút):</p><p><a href=\"" + link + "\">" + link
					+ "</a></p><p>Nếu bạn không yêu cầu, hãy bỏ qua email này.</p>");
		});
	}

	/** Đặt lại mật khẩu bằng link trong email; xong thì thu hồi mọi phiên (kẻ đang giữ phiên cũ bị đăng xuất). */
	@Transactional
	public void reset(String token, String newPassword) {
		checkPolicy(newPassword);
		long userId = tokens.consumeReset(token);
		User u = users.findById(userId).orElseThrow(() -> ApiException.badRequest("Tài khoản không còn"));
		u.setPasswordHash(encoder.encode(newPassword));
		tokens.revokeAll(userId, null);
		tokens.clearFails(u.getEmail() == null ? "" : u.getEmail().toLowerCase());
	}

	public List<TokenStore.SessionInfo> sessions(long userId, String currentRefresh) {
		return tokens.sessions(userId, currentRefresh);
	}

	public void revokeSession(long userId, String id) {
		tokens.revokeSession(userId, id);
	}

	private static void checkPolicy(String password) {
		if (password == null || !password.matches(PasswordPolicy.REGEX)) {
			throw ApiException.badRequest("Mật khẩu " + PasswordPolicy.MESSAGE);
		}
	}

	private Session session(User u, String refreshToken) {
		Set<String> perms = permissions(u);
		return new Session(new AuthResponse(jwt.accessToken(u.getId(), u.getKind(), perms), UserResponse.of(u), perms), refreshToken);
	}

	private Set<String> permissions(User u) {
		if (u.getRoleId() == null || "CUSTOMER".equals(u.getKind())) {
			return Set.of();
		}
		return roles.findById(u.getRoleId()).map(r -> Set.copyOf(r.getPermissions())).orElse(Set.of());
	}

}
