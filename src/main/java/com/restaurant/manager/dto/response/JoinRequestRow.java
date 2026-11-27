package com.restaurant.manager.dto.response;

import java.time.Instant;
import java.util.List;

/** Yêu cầu vào bàn cho màn nhân viên: bàn, khách, món chọn sẵn, tạm tính và trạng thái xử lý. */
public record JoinRequestRow(Long id, Long tableId, String tableCode, boolean tableOpen, Long customerId, String customerName,
		String guestName, Integer guestCount, List<Line> lines, long total, Instant createdAt,
		String status, Long handledBy, Instant handledAt, String reason) {

	public record Line(Long itemId, String name, Integer qty, String note, long price) {
	}

}
