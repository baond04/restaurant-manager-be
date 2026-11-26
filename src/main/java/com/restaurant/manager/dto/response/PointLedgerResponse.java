package com.restaurant.manager.dto.response;

import java.time.Instant;

/** Một dòng lịch sử cộng, trừ điểm của khách. */
public record PointLedgerResponse(Long billId, String billNo, int delta, String reason, Instant createdAt) {
}
