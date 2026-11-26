package com.restaurant.manager.dto.request;

import java.time.Instant;

/** Bộ lọc danh sách hóa đơn; trường null là không lọc. q: số hóa đơn hoặc mã bàn. */
public record BillQuery(Instant from, Instant to, String status, String method, Long cashierId, Long customerId, Long orderId, String q) {
}
