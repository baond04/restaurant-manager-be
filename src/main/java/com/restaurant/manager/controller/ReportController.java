package com.restaurant.manager.controller;

import java.time.Instant;
import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.restaurant.manager.dto.response.DashboardResponse;
import com.restaurant.manager.dto.response.ItemStatsResponse;
import com.restaurant.manager.dto.response.NavCountsResponse;
import com.restaurant.manager.dto.response.ReportSummaryResponse;
import com.restaurant.manager.service.ReportService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Báo cáo và số liệu tổng hợp")
@RestController
@RequestMapping("/api/v1")
public class ReportController {

	private final ReportService reports;

	public ReportController(ReportService reports) {
		this.reports = reports;
	}

	@Operation(summary = "Báo cáo theo khoảng [from, to) và tầng: doanh thu, món, bàn, nhân viên, kho, khách, trợ lý AI")
	@GetMapping("/reports/summary")
	public ReportSummaryResponse summary(@RequestParam Instant from, @RequestParam Instant to, @RequestParam(required = false) Long floorId) {
		return reports.summary(from, to, floorId);
	}

	@Operation(summary = "Trang tổng quan: doanh thu hôm nay, hôm qua, 7 ngày, số phần món hôm nay")
	@GetMapping("/reports/dashboard")
	public DashboardResponse dashboard() {
		return reports.dashboard();
	}

	@Operation(summary = "Số đếm trên menu nhân viên: yêu cầu phục vụ, món chờ bếp, đặt bàn chờ xác nhận")
	@GetMapping("/nav-counts")
	public NavCountsResponse navCounts() {
		return reports.navCounts();
	}

	@Operation(summary = "Số phần đã bán và điểm đánh giá của mọi món (công khai)")
	@GetMapping("/items/stats")
	public List<ItemStatsResponse> itemStats() {
		return reports.itemStats();
	}

}
