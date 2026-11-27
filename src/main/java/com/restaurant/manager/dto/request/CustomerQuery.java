package com.restaurant.manager.dto.request;

import java.time.Instant;

/** Bộ lọc khách hàng; trường null là không lọc. q: tên, điện thoại, email. */
public record CustomerQuery(String q, String status, Instant from, Instant to) {
}
