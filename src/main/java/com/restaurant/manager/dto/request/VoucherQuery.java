package com.restaurant.manager.dto.request;

import java.time.Instant;

/**
 * Bộ lọc voucher; trường null là không lọc. q: mã hoặc tên.
 * state: RUNNING (đang dùng được), UPCOMING, EXPIRED, OFF (đã tắt), USED_UP (hết lượt).
 * from, to: voucher có hiệu lực giao với khoảng này.
 */
public record VoucherQuery(String q, String type, String state, Instant from, Instant to) {
}
