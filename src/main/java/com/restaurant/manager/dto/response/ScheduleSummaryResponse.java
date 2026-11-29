package com.restaurant.manager.dto.response;

/** Tổng hợp công theo tháng của một nhân viên. */
public record ScheduleSummaryResponse(
		Long employeeId,
		String fullName,
		String position,
		String roleName,
		int totalShifts,
		int scheduledCount,
		int presentCount,
		int absentCount,
		long workedMinutes,
		long plannedMinutes) {
}

