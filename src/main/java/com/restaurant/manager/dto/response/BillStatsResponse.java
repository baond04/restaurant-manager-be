package com.restaurant.manager.dto.response;

/**
 * Tổng hợp hóa đơn theo bộ lọc: số hóa đơn, số đã thanh toán, doanh thu (hóa đơn đã hủy không tính),
 * doanh thu theo phương thức và số hóa đơn đã hủy (thu ngân chốt ca, đối chiếu tiền mặt trong két).
 */
public record BillStatsResponse(long count, long paidCount, long revenue, long cash, long transfer, long card, long vnpay, long voidCount, long voidTotal) {
}
