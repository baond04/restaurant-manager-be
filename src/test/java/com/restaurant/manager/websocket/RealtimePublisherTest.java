package com.restaurant.manager.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.messaging.simp.SimpMessagingTemplate;

/** Kiểm tra RealtimePublisher khử trùng kênh và gửi payload hợp lệ qua STOMP. */
class RealtimePublisherTest {

	@Test
	void deduplicatesAndIgnoresBlankTopics() {
		List<Object> published = new ArrayList<>();
		ApplicationEventPublisher events = published::add;
		SimpMessagingTemplate messaging = mock(SimpMessagingTemplate.class);
		var publisher = new RealtimePublisher(events, messaging);

		publisher.publish("/topic/items", null, "  ", "/topic/items", "/topic/tables");

		assertThat(published).containsExactly(
				new RealtimePublisher.TopicEvent("/topic/items"),
				new RealtimePublisher.TopicEvent("/topic/tables"));

		ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
		publisher.onTopicEvent(new RealtimePublisher.TopicEvent("/topic/items"));
		verify(messaging, times(1)).convertAndSend(eq("/topic/items"), captor.capture());
		assertThat(captor.getValue()).isInstanceOf(RealtimePublisher.Payload.class);
		var payload = (RealtimePublisher.Payload) captor.getValue();
		assertThat(payload.topic()).isEqualTo("/topic/items");
		assertThat(payload.ts()).isPositive();
	}

}

