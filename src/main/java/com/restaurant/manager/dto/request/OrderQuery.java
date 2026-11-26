package com.restaurant.manager.dto.request;

import java.time.Instant;

/** Bộ lọc danh sách đơn; trường null là không lọc. from, to: theo giờ mở đơn. */
public record OrderQuery(String status, Long customerId, Long tableId, Instant from, Instant to) {
}
