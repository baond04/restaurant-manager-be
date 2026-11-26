package com.restaurant.manager.dto.request;

import java.time.Instant;
import java.util.List;

/** Bộ lọc danh sách đặt bàn; trường null là không lọc. q: tên hoặc số điện thoại. sort: "asc" (sắp tới trước) hoặc "desc" (mặc định). */
public record ReservationQuery(Instant from, Instant to, List<String> status, Long floorId, Long customerId, String q, String sort) {
}
