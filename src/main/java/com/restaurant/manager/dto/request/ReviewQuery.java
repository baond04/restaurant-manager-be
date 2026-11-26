package com.restaurant.manager.dto.request;

import java.time.Instant;
import java.util.List;

/** Bộ lọc danh sách đánh giá; trường null là không lọc. q: nội dung hoặc tên khách. */
public record ReviewQuery(Long itemId, List<Integer> rating, Boolean hidden, Instant from, Instant to, String q) {
}
