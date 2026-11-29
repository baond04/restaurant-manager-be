package com.restaurant.manager.entity;

import java.time.Instant;
import java.time.LocalDate;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.Getter;
import lombok.Setter;

/** Yêu cầu đăng ký ca hoặc xin nghỉ của nhân viên, quản lý duyệt. */
@Getter
@Setter
@Entity
@Table(name = "schedule_requests")
public class WorkScheduleRequest extends AuditableEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	private Long employeeId;
	private String type;
	private LocalDate workDate;
	private Long shiftId;
	private Long areaId;
	private Long scheduleId;
	private String reason;
	private String status = "PENDING";
	private String rejectReason;
	private Long reviewedBy;
	private Instant reviewedAt;

}

