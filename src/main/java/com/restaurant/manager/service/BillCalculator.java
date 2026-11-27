package com.restaurant.manager.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;

import com.restaurant.manager.entity.OrderItem;
import com.restaurant.manager.entity.Voucher;

/**
 * Tính hóa đơn, cùng công thức với restaurant-manager-fe/src/utils/billing.js (FE chỉ hiển thị tạm tính).
 * Thứ tự: tạm tính → phụ thu khu vực → bù mức chi tối thiểu → voucher (không cộng thêm VAT).
 */
public final class BillCalculator {

	private BillCalculator() {
	}

	public record Result(long subtotal, long serviceFee, long minSpendTopUp, long discount, long tax, long total) {
	}

	/** Giảm giá của voucher trên tạm tính; 0 nếu không đủ điều kiện (hết hạn, hết lượt, chưa đủ mức tối thiểu). */
	public static long voucherDiscount(Voucher v, long subtotal, Instant now) {
		if (v == null || !Boolean.TRUE.equals(v.getIsActive()) || now.isBefore(v.getStartAt()) || now.isAfter(v.getEndAt())) {
			return 0;
		}
		if (v.getUsageLimit() > 0 && v.getUsedCount() >= v.getUsageLimit() || subtotal < v.getMinOrderAmount()) {
			return 0;
		}
		long raw = "PERCENT".equals(v.getType()) ? Math.round(subtotal * v.getValue() / 100.0) : v.getValue();
		long cap = v.getMaxDiscount() > 0 ? v.getMaxDiscount() : raw;
		return Math.min(Math.min(raw, cap), subtotal);
	}

	public static Result calc(List<OrderItem> lines, BigDecimal serviceFeePercent, long minSpend, Voucher voucher, Instant now) {
		long subtotal = lines.stream().filter(l -> !"CANCELLED".equals(l.getStatus())).mapToLong(l -> l.getQty() * l.getUnitPrice()).sum();
		long serviceFee = BigDecimal.valueOf(subtotal).multiply(serviceFeePercent).divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP).longValue();
		long topUp = Math.max(0, minSpend - subtotal);
		long discount = voucherDiscount(voucher, subtotal, now);
		long total = subtotal + serviceFee + topUp - discount;
		return new Result(subtotal, serviceFee, topUp, discount, 0L, total);
	}

}
