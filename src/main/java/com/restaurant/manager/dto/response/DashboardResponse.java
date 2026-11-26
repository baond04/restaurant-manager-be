package com.restaurant.manager.dto.response;

import java.util.List;

/** Trang tổng quan: doanh thu hôm nay, hôm qua, 7 ngày gần nhất (nhãn "yyyy-MM-dd"), số phần món đã gọi hôm nay. */
public record DashboardResponse(long todayRevenue, long yesterdayRevenue, List<ReportSummaryResponse.Point> week, long itemsToday) {
}
