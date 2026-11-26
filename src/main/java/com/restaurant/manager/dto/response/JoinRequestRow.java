package com.restaurant.manager.dto.response;

import java.time.Instant;
import java.util.List;

/** Yêu cầu vào bàn đang chờ, cho màn nhân viên: bàn, khách, món chọn sẵn và tạm tính. */
public record JoinRequestRow(Long id, Long tableId, String tableCode, boolean tableOpen, Long customerId, String customerName,
		String guestName, Integer guestCount, List<Line> lines, long total, Instant createdAt) {

	public record Line(Long itemId, String name, Integer qty, String note, long price) {
	}

}
