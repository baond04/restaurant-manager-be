package com.restaurant.manager.dto.response;

import java.time.Instant;

import com.restaurant.manager.entity.Review;

/** Một đánh giá trong danh sách, kèm tên khách (FE không phải tải danh sách khách để hiện tên). */
public record ReviewRowResponse(Long id, Long customerId, String customerName, Long itemId, Long orderId, Integer rating, String comment, Boolean hidden,
		String reply, Instant repliedAt, Instant createdAt) {

	public static ReviewRowResponse of(Review r, String customerName) {
		return new ReviewRowResponse(r.getId(), r.getCustomerId(), customerName, r.getItemId(), r.getOrderId(), r.getRating(), r.getComment(),
				r.getHidden(), r.getReply(), r.getRepliedAt(), r.getCreatedAt());
	}

}
