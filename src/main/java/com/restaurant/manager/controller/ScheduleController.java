package com.restaurant.manager.controller;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.restaurant.manager.dto.request.OnCreate;
import com.restaurant.manager.dto.request.ReasonRequest;
import com.restaurant.manager.dto.request.ScheduleRequest;
import com.restaurant.manager.dto.request.ScheduleRequestCreate;
import com.restaurant.manager.dto.request.ShiftRequest;
import com.restaurant.manager.dto.request.StatusRequest;
import com.restaurant.manager.dto.response.ScheduleRequestResponse;
import com.restaurant.manager.dto.response.ScheduleResponse;
import com.restaurant.manager.dto.response.ScheduleSummaryResponse;
import com.restaurant.manager.dto.response.ShiftResponse;
import com.restaurant.manager.service.ScheduleService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@Tag(name = "Ca làm và lịch làm")
@RestController
@RequestMapping("/api/v1")
public class ScheduleController {

	public record CopyWeekRequest(LocalDate targetWeekStart) {
	}

	public record ApproveScheduleRequest(Long areaId) {
	}

	private final ScheduleService staff;

	public ScheduleController(ScheduleService staff) {
		this.staff = staff;
	}

	@GetMapping("/shifts")
	public List<ShiftResponse> shifts() {
		return staff.shifts();
	}

	@PostMapping("/shifts")
	@ResponseStatus(HttpStatus.CREATED)
	public ShiftResponse createShift(@Validated(OnCreate.class) @RequestBody ShiftRequest req) {
		return staff.createShift(req);
	}

	@PatchMapping("/shifts/{id}")
	public ShiftResponse updateShift(@PathVariable long id, @Valid @RequestBody ShiftRequest req) {
		return staff.updateShift(id, req);
	}

	@DeleteMapping("/shifts/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void deleteShift(@PathVariable long id) {
		staff.deleteShift(id);
	}

	@GetMapping("/schedules")
	public List<ScheduleResponse> schedules(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to) {
		return staff.schedules(from, to);
	}

	@PostMapping("/schedules")
	@ResponseStatus(HttpStatus.CREATED)
	public ScheduleResponse createSchedule(@Validated(OnCreate.class) @RequestBody ScheduleRequest req) {
		return staff.createSchedule(req);
	}

	@PatchMapping("/schedules/{id}")
	public ScheduleResponse updateSchedule(@PathVariable long id, @Valid @RequestBody ScheduleRequest req) {
		return staff.updateSchedule(id, req);
	}

	@DeleteMapping("/schedules/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void deleteSchedule(@PathVariable long id) {
		staff.deleteSchedule(id);
	}

	@Operation(summary = "Sao chép lịch từ tuần trước sang tuần đích")
	@PostMapping("/schedules/copy-week")
	public ScheduleService.CopyWeekResult copyWeek(@RequestBody CopyWeekRequest body) {
		return staff.copyWeek(body.targetWeekStart());
	}

	@Operation(summary = "Nhân viên tự check-in vào ca hôm nay")
	@PostMapping("/schedules/{id}/check-in")
	public ScheduleResponse checkIn(@PathVariable long id) {
		return staff.checkIn(id);
	}

	@Operation(summary = "Quản lý điểm danh nhanh trạng thái có mặt / vắng / đã xếp")
	@PostMapping("/schedules/{id}/attendance")
	public ScheduleResponse attendance(@PathVariable long id, @RequestBody StatusRequest body) {
		return staff.setAttendance(id, body.status());
	}

	@Operation(summary = "Bảng tổng hợp số ca và giờ công theo tháng (YYYY-MM)")
	@GetMapping("/schedules/summary")
	public List<ScheduleSummaryResponse> summary(@RequestParam(required = false) YearMonth month) {
		return staff.summary(month);
	}

	@Operation(summary = "Danh sách yêu cầu đăng ký ca / xin nghỉ")
	@GetMapping("/schedule-requests")
	public List<ScheduleRequestResponse> requests(@RequestParam(required = false) String status) {
		return staff.requests(status);
	}

	@Operation(summary = "Nhân viên gửi yêu cầu đăng ký ca hoặc xin nghỉ")
	@PostMapping("/schedule-requests")
	@ResponseStatus(HttpStatus.CREATED)
	public ScheduleRequestResponse createRequest(@Valid @RequestBody ScheduleRequestCreate req) {
		return staff.createRequest(req);
	}

	@Operation(summary = "Nhân viên hủy yêu cầu đang chờ duyệt")
	@PostMapping("/schedule-requests/{id}/cancel")
	public ScheduleRequestResponse cancelRequest(@PathVariable long id) {
		return staff.cancelRequest(id);
	}

	@Operation(summary = "Quản lý duyệt yêu cầu đăng ký ca / xin nghỉ")
	@PostMapping("/schedule-requests/{id}/approve")
	public ScheduleRequestResponse approveRequest(@PathVariable long id, @RequestBody(required = false) ApproveScheduleRequest body) {
		return staff.approveRequest(id, body == null ? null : body.areaId());
	}

	@Operation(summary = "Quản lý từ chối yêu cầu đăng ký ca / xin nghỉ")
	@PostMapping("/schedule-requests/{id}/reject")
	public ScheduleRequestResponse rejectRequest(@PathVariable long id, @RequestBody(required = false) ReasonRequest body) {
		return staff.rejectRequest(id, body == null ? null : body.reason());
	}

}
