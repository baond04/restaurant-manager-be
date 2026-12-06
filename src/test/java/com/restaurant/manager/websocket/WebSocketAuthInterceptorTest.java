package com.restaurant.manager.websocket;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;

import com.restaurant.manager.security.JwtService;

/** Kiểm tra xác thực JWT trên frame CONNECT và phân quyền kênh khi SUBSCRIBE WebSocket STOMP. */
class WebSocketAuthInterceptorTest {

	private static final MessageChannel NO_OP_CHANNEL = (m, t) -> true;
	private final JwtService jwt = new JwtService("test-secret-key-must-be-at-least-32-bytes-long");
	private final WebSocketAuthInterceptor interceptor = new WebSocketAuthInterceptor(jwt.decoder());

	private static Message<byte[]> frame(StompCommand cmd, String token, String dest, Message<?> connectResult) {
		StompHeaderAccessor acc = StompHeaderAccessor.create(cmd);
		if (token != null) {
			acc.setNativeHeader("Authorization", "Bearer " + token);
		}
		if (dest != null) {
			acc.setDestination(dest);
		}
		if (connectResult != null) {
			var prev = StompHeaderAccessor.wrap(connectResult);
			acc.setUser(prev.getUser());
		}
		acc.setLeaveMutable(true);
		return MessageBuilder.createMessage(new byte[0], acc.getMessageHeaders());
	}

	@Test
	void rejectsTamperedTokenOnConnect() {
		Message<byte[]> bad = frame(StompCommand.CONNECT, "not.a.jwt", null, null);
		assertThatThrownBy(() -> interceptor.preSend(bad, NO_OP_CHANNEL)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void anonymousAllowedOnlyOnPublicTopics() {
		assertThatCode(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/items", null), NO_OP_CHANNEL)).doesNotThrowAnyException();
		assertThatCode(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/tables", null), NO_OP_CHANNEL)).doesNotThrowAnyException();
		assertThatCode(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/reservations/availability", null), NO_OP_CHANNEL)).doesNotThrowAnyException();
		assertThatCode(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/join/42", null), NO_OP_CHANNEL)).doesNotThrowAnyException();

		assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/kitchen", null), NO_OP_CHANNEL)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/orders", null), NO_OP_CHANNEL)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/order/1", null), NO_OP_CHANNEL)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/customer/1", null), NO_OP_CHANNEL)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/unknown", null), NO_OP_CHANNEL)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void guestScopedStrictlyToOwnOrder() {
		Message<?> conn = interceptor.preSend(frame(StompCommand.CONNECT, jwt.guestToken(10L, 3L), null, null), NO_OP_CHANNEL);
		assertThatCode(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/order/10", conn), NO_OP_CHANNEL)).doesNotThrowAnyException();

		assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/order/11", conn), NO_OP_CHANNEL)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/kitchen", conn), NO_OP_CHANNEL)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/customer/1", conn), NO_OP_CHANNEL)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void customerScopedStrictlyToOwnCustomerChannel() {
		Message<?> conn = interceptor.preSend(frame(StompCommand.CONNECT, jwt.accessToken(7L, "CUSTOMER", List.of()), null, null), NO_OP_CHANNEL);
		assertThatCode(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/customer/7", conn), NO_OP_CHANNEL)).doesNotThrowAnyException();

		assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/customer/8", conn), NO_OP_CHANNEL)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/orders", conn), NO_OP_CHANNEL)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void staffChannelAuthorizationFollowsPermissions() {
		Message<?> kitchenStaff = interceptor.preSend(
				frame(StompCommand.CONNECT, jwt.accessToken(2L, "STAFF", List.of("kitchen:operate")), null, null), NO_OP_CHANNEL);
		assertThatCode(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/kitchen", kitchenStaff), NO_OP_CHANNEL)).doesNotThrowAnyException();
		assertThatCode(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/nav", kitchenStaff), NO_OP_CHANNEL)).doesNotThrowAnyException();
		assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/bills", kitchenStaff), NO_OP_CHANNEL)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/schedules", kitchenStaff), NO_OP_CHANNEL)).isInstanceOf(IllegalArgumentException.class);

		Message<?> cashier = interceptor.preSend(
				frame(StompCommand.CONNECT, jwt.accessToken(3L, "STAFF", List.of("bill:pay", "request:handle")), null, null), NO_OP_CHANNEL);
		assertThatCode(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/bills", cashier), NO_OP_CHANNEL)).doesNotThrowAnyException();
		assertThatCode(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/service", cashier), NO_OP_CHANNEL)).doesNotThrowAnyException();
		assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/kitchen", cashier), NO_OP_CHANNEL)).isInstanceOf(IllegalArgumentException.class);
	}

}

