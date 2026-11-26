package com.restaurant.manager.dto.response;

import java.time.Instant;
import java.util.List;

/** Hóa đơn chi tiết để xem, in 80 mm, lưu PDF: thông tin nhà hàng, bàn, món, các khoản tiền. */
public record InvoiceResponse(Long billId, String billNo, String lookupToken, String status, String voidReason, String restaurantName,
		String address, String phone, String taxCode, String tableCode, String areaName, Integer guestCount, Instant openedAt, Instant paidAt,
		String cashierName, String customerName, List<Line> lines, long subtotal, long serviceFee, long minSpendTopUp, long discount,
		long pointsAmount, int pointsUsed, int pointsEarned, long tax, long total, String method) {

	public record Line(String name, int qty, long unitPrice, long amount) {
	}

}
