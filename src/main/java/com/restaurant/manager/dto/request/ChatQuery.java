package com.restaurant.manager.dto.request;

import java.time.Instant;

/** Bộ lọc hội thoại với trợ lý; trường null là không lọc. q: câu hỏi đầu hoặc tên khách. feedback: 1, -1, 0. */
public record ChatQuery(Integer feedback, Boolean addedToCart, Instant from, Instant to, String q) {
}
