package com.restaurant.manager.dto.response;

import java.time.Instant;

/** Một khách hàng trong danh sách, kèm số lượt ăn và tổng chi (chỉ tính hóa đơn đã thanh toán). */
public record CustomerRowResponse(Long id, String fullName, String phone, String email, Integer points, String status, Instant createdAt, long visits,
		long spend) {
}
