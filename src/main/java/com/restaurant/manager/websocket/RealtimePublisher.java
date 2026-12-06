package com.restaurant.manager.websocket;

import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Phát tín hiệu cập nhật dữ liệu thời gian thực qua STOMP sau khi giao dịch DB đã commit thành công.
 * Chỉ gửi tên kênh (topic) và dấu thời gian để FE làm mới đúng truy vấn qua REST; không đẩy dữ liệu nhạy cảm qua WebSocket.
 */
@Service
public class RealtimePublisher {

	private final ApplicationEventPublisher events;
	private final SimpMessagingTemplate messaging;

	public RealtimePublisher(ApplicationEventPublisher events, SimpMessagingTemplate messaging) {
		this.events = events;
		this.messaging = messaging;
	}

	/** Đăng ký phát tới một hoặc nhiều topic sau khi transaction hiện tại commit (hoặc ngay lập tức nếu ngoài transaction). */
	public void publish(String... topics) {
		if (topics == null) {
			return;
		}
		for (String topic : Arrays.stream(topics).filter(Objects::nonNull).map(String::trim).filter(s -> !s.isEmpty()).distinct().toList()) {
			events.publishEvent(new TopicEvent(topic));
		}
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	public void onTopicEvent(TopicEvent event) {
		messaging.convertAndSend(event.topic(), (Object) new Payload(event.topic(), Instant.now().toEpochMilli()));
	}

	public record TopicEvent(String topic) {
	}

	public record Payload(String topic, long ts) {
	}

}
