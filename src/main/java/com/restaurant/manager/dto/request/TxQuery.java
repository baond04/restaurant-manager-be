package com.restaurant.manager.dto.request;

import java.time.Instant;

/** Bộ lọc phiếu kho; trường null là không lọc. */
public record TxQuery(Instant from, Instant to, String type, Long ingredientId) {
}
