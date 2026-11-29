package com.restaurant.manager.dto.request;

import java.time.LocalDate;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Yêu cầu đăng ký ca hoặc xin nghỉ của nhân viên. */
public record ScheduleRequestCreate(
		@NotNull @Pattern(regexp = "REGISTER|LEAVE", message = "loại phải là REGISTER hoặc LEAVE") String type,
		LocalDate date,
		Long shiftId,
		Long scheduleId,
		@Size(max = 255) String reason) {
}

