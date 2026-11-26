package com.restaurant.manager.dto.response;

import java.util.List;

/**
 * Báo cáo theo khoảng ngày (và tầng), tính bằng SQL ở máy chủ. Chỉ tính hóa đơn đã thanh toán.
 * Chuỗi theo ngày có nhãn "yyyy-MM-dd" (giờ Việt Nam); ngày không có số liệu không có trong chuỗi, FE tự điền 0.
 */
public record ReportSummaryResponse(
		// Doanh thu
		long revenue, long paidCount, long prevRevenue, long prevPaidCount, long discount, long surcharge, List<Point> revenueByDay,
		List<Point> revenueByHour, List<Point> byMethod, List<Point> revenueByArea,
		// Món
		long soldQty, long lineCount, long cancelledLines, long soldLineCount, long aiLines, long itemRevenue, long aiRevenue, long cogs,
		List<Point> topItems, List<Point> byCategory,
		// Bàn và đặt bàn
		double turnover, long avgSeatMinutes, long reservationCount, long noShowCount, List<Point> ordersByArea, List<Point> ordersByHour,
		// Nhân viên, kho
		List<Point> byCashier, List<Point> byWaiter, List<Point> consumption,
		// Khách hàng
		long newCustomers, long returningCustomers, long pointsEarned, long pointsUsed, List<Point> byTier, List<Point> newByDay,
		// Trợ lý AI
		long chatCount, long chatRated, long chatHelpful, long chatAddedToCart, long latencyMedianMs, long latencyP95Ms, List<Point> chatByDay) {

	/** Một điểm của biểu đồ. */
	public record Point(String label, long value) {
	}

}
