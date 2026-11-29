package com.restaurant.manager.dto.response;

import java.time.Instant;
import java.time.LocalDate;

import com.restaurant.manager.entity.WorkScheduleRequest;

/** Yêu cầu đăng ký ca / xin nghỉ kèm tên nhân viên, ca làm, người duyệt để hiển thị. */
public record ScheduleRequestResponse(
		Long id,
		Long employeeId,
		String employeeName,
		String type,
		LocalDate date,
		Long shiftId,
		String shiftName,
		String shiftTime,
		Long areaId,
		Long scheduleId,
		String reason,
		String status,
		String rejectReason,
		Long reviewedBy,
		String reviewedByName,
		Instant reviewedAt,
		Instant createdAt) {

	public static ScheduleRequestResponse of(WorkScheduleRequest e, String employeeName, String shiftName, String shiftTime, String reviewedByName) {
		return new ScheduleRequestResponse(e.getId(), e.getEmployeeId(), employeeName, e.getType(), e.getWorkDate(),
				e.getShiftId(), shiftName, shiftTime, e.getAreaId(), e.getScheduleId(), e.getReason(), e.getStatus(),
				e.getRejectReason(), e.getReviewedBy(), reviewedByName, e.getReviewedAt(), e.getCreatedAt());
	}

}

