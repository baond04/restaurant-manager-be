package com.restaurant.manager.dto.response;

import java.time.Instant;

import com.restaurant.manager.entity.ChatSession;

/** Dữ liệu ChatSession trả cho client, kèm bốn trường kiểm vết. */
public record ChatSessionResponse(
		String id,
		Long customerId,
		String customerName,
		Long orderId,
		String title,
		Integer turns,
		Integer feedback,
		Boolean addedToCart,
		Integer latencyMs,
		Instant createdAt,
		Long createdBy,
		Instant updatedAt,
		Long updatedBy) {

	public static ChatSessionResponse of(ChatSession e) {
		return of(e, null);
	}

	/** Kèm tên khách cho trang quản lý trợ lý (danh sách tài khoản chỉ còn nhân viên). */
	public static ChatSessionResponse of(ChatSession e, String customerName) {
		return new ChatSessionResponse(e.getId(),
				e.getCustomerId(),
				customerName,
				e.getOrderId(),
				e.getTitle(),
				e.getTurns(),
				e.getFeedback(),
				e.getAddedToCart(),
				e.getLatencyMs(),
				e.getCreatedAt(),
				e.getCreatedBy(),
				e.getUpdatedAt(),
				e.getUpdatedBy());
	}

}
