package com.restaurant.manager.dto.response;

import java.time.Instant;

import com.restaurant.manager.entity.Bill;

/** Một dòng trong danh sách hóa đơn, kèm sẵn tên để hiển thị (FE không phải tải toàn bộ đơn, khách để tra tên). */
public record BillRowResponse(Long id, Long orderId, String billNo, String lookupToken, Instant paidAt, String method, String status, Long total,
		Long discount, Long pointsAmount, Integer pointsEarned, Integer pointsUsed, String voidReason, String tableCode, String cashierName,
		String customerName, String voucherCode) {

	public static BillRowResponse of(Bill b, String tableCode, String cashierName, String customerName, String voucherCode) {
		return new BillRowResponse(b.getId(), b.getOrderId(), b.getBillNo(), b.getLookupToken(), b.getPaidAt(), b.getMethod(), b.getStatus(), b.getTotal(),
				b.getDiscount(), b.getPointsAmount(), b.getPointsEarned(), b.getPointsUsed(), b.getVoidReason(), tableCode, cashierName, customerName,
				voucherCode);
	}

}
