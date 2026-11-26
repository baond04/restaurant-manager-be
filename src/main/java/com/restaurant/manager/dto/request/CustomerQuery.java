package com.restaurant.manager.dto.request;

import java.time.Instant;

/** Bộ lọc khách hàng; trường null là không lọc. q: tên, điện thoại, email. tier: GOLD (≥ 500 điểm), SILVER (200–499), BRONZE (dưới 200). */
public record CustomerQuery(String q, String tier, String status, Instant from, Instant to) {
}
