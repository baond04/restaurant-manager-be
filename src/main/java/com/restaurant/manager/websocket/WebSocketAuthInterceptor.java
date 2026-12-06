package com.restaurant.manager.websocket;

import java.security.Principal;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * Xác thực JWT khi mở kết nối STOMP và kiểm tra quyền từng kênh khi client SUBSCRIBE.
 * Khách chưa đăng nhập chỉ nghe được các kênh công khai (thực đơn, bàn, khung giờ đặt bàn, trạng thái yêu cầu vào bàn của mình).
 */
@Component
public class WebSocketAuthInterceptor implements ChannelInterceptor {

	private static final Pattern JOIN_TOPIC = Pattern.compile("^/topic/join/(\\d+)$");
	private static final Pattern ORDER_TOPIC = Pattern.compile("^/topic/order/(\\d+)$");
	private static final Pattern CUSTOMER_TOPIC = Pattern.compile("^/topic/customer/(\\d+)$");

	private final JwtDecoder jwtDecoder;

	public WebSocketAuthInterceptor(JwtDecoder jwtDecoder) {
		this.jwtDecoder = jwtDecoder;
	}

	@Override
	public Message<?> preSend(Message<?> message, MessageChannel channel) {
		StompHeaderAccessor acc = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
		if (acc == null) {
			return message;
		}
		if (StompCommand.CONNECT.equals(acc.getCommand())) {
			String header = firstHeader(acc, "Authorization");
			if (header != null && header.startsWith("Bearer ")) {
				String token = header.substring(7).trim();
				if (!token.isEmpty()) {
					try {
						Jwt jwt = jwtDecoder.decode(token);
						List<String> perms = jwt.getClaimAsStringList("perms");
						var authorities = perms == null ? List.<SimpleGrantedAuthority>of()
								: perms.stream().map(SimpleGrantedAuthority::new).toList();
						acc.setUser(new JwtAuthenticationToken(jwt, authorities, jwt.getSubject()));
					} catch (JwtException ex) {
						throw new IllegalArgumentException("Token WebSocket không hợp lệ hoặc đã hết hạn");
					}
				}
			}
		} else if (StompCommand.SUBSCRIBE.equals(acc.getCommand())) {
			String dest = acc.getDestination();
			if (!canSubscribe(dest, acc.getUser())) {
				throw new IllegalArgumentException("Không có quyền theo dõi kênh " + dest);
			}
		}
		return message;
	}

	static boolean canSubscribe(String dest, Principal principal) {
		if (dest == null || dest.isBlank()) {
			return false;
		}
		if ("/topic/items".equals(dest) || "/topic/tables".equals(dest) || "/topic/reservations/availability".equals(dest)) {
			return true;
		}
		if (JOIN_TOPIC.matcher(dest).matches()) {
			return true; // chỉ báo có thay đổi để FE gọi lại endpoint kiểm tra secret
		}
		if (!(principal instanceof JwtAuthenticationToken auth)) {
			return false;
		}
		Jwt jwt = auth.getToken();
		String kind = jwt.getClaimAsString("kind");
		List<String> rawPerms = jwt.getClaimAsStringList("perms");
		Set<String> perms = rawPerms == null ? Set.of() : Set.copyOf(rawPerms);

		Matcher om = ORDER_TOPIC.matcher(dest);
		if (om.matches()) {
			long targetOrderId = Long.parseLong(om.group(1));
			if ("GUEST".equals(kind)) {
				Long oid = longClaim(jwt, "oid");
				return oid != null && oid == targetOrderId;
			}
			return "STAFF".equals(kind) && hasAny(perms, "order:view", "order:create", "table:view", "bill:view", "kitchen:operate");
		}
		Matcher cm = CUSTOMER_TOPIC.matcher(dest);
		if (cm.matches()) {
			return "CUSTOMER".equals(kind) && cm.group(1).equals(jwt.getSubject());
		}
		if (!"STAFF".equals(kind)) {
			return false;
		}
		return switch (dest) {
			case "/topic/nav" -> true;
			case "/topic/kitchen" -> hasAny(perms, "kitchen:operate", "order:view", "order:create", "table:view", "dashboard:view");
			case "/topic/orders" -> hasAny(perms, "order:view", "order:create", "table:view", "bill:view", "dashboard:view", "report:view", "customer:view", "request:handle");
			case "/topic/service" -> hasAny(perms, "request:handle", "table:view", "report:view", "bill:view", "bill:pay");
			case "/topic/joins" -> hasAny(perms, "request:handle", "table:operate");
			case "/topic/bills" -> hasAny(perms, "bill:view", "bill:pay", "report:view", "dashboard:view");
			case "/topic/reservations" -> perms.contains("reservation:view");
			case "/topic/schedules" -> hasAny(perms, "staff:view", "schedule:manage", "schedule:view_own");
			case "/topic/inventory" -> hasAny(perms, "inventory:view", "inventory:write", "dashboard:view");
			case "/topic/dashboard" -> hasAny(perms, "dashboard:view", "report:view");
			default -> false;
		};
	}

	private static boolean hasAny(Set<String> perms, String... required) {
		for (String r : required) {
			if (perms.contains(r)) {
				return true;
			}
		}
		return false;
	}

	private static Long longClaim(Jwt jwt, String name) {
		Object v = jwt.getClaim(name);
		return v == null ? null : ((Number) v).longValue();
	}

	private static String firstHeader(StompHeaderAccessor acc, String name) {
		String exact = acc.getFirstNativeHeader(name);
		return exact != null ? exact : acc.getFirstNativeHeader(name.toLowerCase());
	}

}

