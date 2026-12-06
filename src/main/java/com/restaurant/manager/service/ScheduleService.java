package com.restaurant.manager.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.restaurant.manager.dto.request.ScheduleRequest;
import com.restaurant.manager.dto.request.ScheduleRequestCreate;
import com.restaurant.manager.dto.request.ShiftRequest;
import com.restaurant.manager.dto.response.ScheduleRequestResponse;
import com.restaurant.manager.dto.response.ScheduleResponse;
import com.restaurant.manager.dto.response.ScheduleSummaryResponse;
import com.restaurant.manager.dto.response.ShiftResponse;
import com.restaurant.manager.entity.Role;
import com.restaurant.manager.entity.Schedule;
import com.restaurant.manager.entity.Shift;
import com.restaurant.manager.entity.User;
import com.restaurant.manager.entity.WorkScheduleRequest;
import com.restaurant.manager.exception.ApiException;
import com.restaurant.manager.repository.AreaRepository;
import com.restaurant.manager.repository.RoleRepository;
import com.restaurant.manager.repository.ScheduleRepository;
import com.restaurant.manager.repository.ShiftRepository;
import com.restaurant.manager.repository.UserRepository;
import com.restaurant.manager.repository.WorkScheduleRequestRepository;
import com.restaurant.manager.security.CurrentUser;
import com.restaurant.manager.websocket.RealtimePublisher;

/**
 * Ca làm, lịch làm, chấm công và yêu cầu đăng ký/xin nghỉ.
 * Nhân viên xem được lịch của mình, tự check-in và gửi yêu cầu; quản lý xếp ca, chép tuần, điểm danh và duyệt yêu cầu.
 */
@Service
public class ScheduleService {

	private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
	private static final Set<String> VIEW = Set.of("staff:view", "schedule:manage", "schedule:view_own");
	private static final Set<String> MANAGE_VIEW = Set.of("staff:view", "schedule:manage");

	public record CopyWeekResult(int created, int skipped) {
	}

	private final ShiftRepository shifts;
	private final ScheduleRepository schedules;
	private final WorkScheduleRequestRepository requests;
	private final UserRepository users;
	private final RoleRepository roles;
	private final AreaRepository areas;
	private final Lookups lookups;
	private final AuditService audit;
	private final RealtimePublisher realtime;

	public ScheduleService(ShiftRepository shifts, ScheduleRepository schedules, WorkScheduleRequestRepository requests,
			UserRepository users, RoleRepository roles, AreaRepository areas, Lookups lookups, AuditService audit, RealtimePublisher realtime) {
		this.shifts = shifts;
		this.schedules = schedules;
		this.requests = requests;
		this.users = users;
		this.roles = roles;
		this.areas = areas;
		this.lookups = lookups;
		this.audit = audit;
		this.realtime = realtime;
	}

	@Transactional(readOnly = true)
	public List<ShiftResponse> shifts() {
		CurrentUser.get().requireAny(VIEW);
		return shifts.findAll().stream().map(ShiftResponse::of).toList();
	}

	@Transactional
	public ShiftResponse createShift(ShiftRequest req) {
		CurrentUser.get().require("schedule:manage");
		var e = new Shift();
		req.applyTo(e);
		checkShift(e);
		ShiftResponse out = ShiftResponse.of(shifts.save(e));
		realtime.publish("/topic/schedules");
		return out;
	}

	@Transactional
	public ShiftResponse updateShift(long id, ShiftRequest req) {
		CurrentUser.get().require("schedule:manage");
		Shift e = Repos.find(shifts, id);
		req.applyTo(e);
		checkShift(e);
		realtime.publish("/topic/schedules");
		return ShiftResponse.of(e);
	}

	@Transactional
	public void deleteShift(long id) {
		CurrentUser.get().require("schedule:manage");
		if (schedules.existsByShiftId(id)) {
			throw ApiException.conflict("Ca đang có lịch làm.");
		}
		shifts.delete(Repos.find(shifts, id));
		realtime.publish("/topic/schedules");
	}

	/**
	 * Lịch trong khoảng ngày [from, to] (mặc định tuần này, tối đa 62 ngày).
	 * Người chỉ có schedule:view_own thì chỉ thấy lịch của mình.
	 */
	@Transactional(readOnly = true)
	public List<ScheduleResponse> schedules(LocalDate from, LocalDate to) {
		CurrentUser p = CurrentUser.get();
		p.requireAny(VIEW);
		var start = from != null ? from : LocalDate.now(VN).with(java.time.DayOfWeek.MONDAY);
		var end = to != null ? to : start.plusDays(6);
		if (end.isBefore(start) || end.isAfter(start.plusDays(62))) {
			throw ApiException.badRequest("Khoảng ngày không hợp lệ (tối đa 62 ngày)");
		}
		boolean all = p.canAny(MANAGE_VIEW);
		var rows = all ? schedules.findByDateBetween(start, end) : schedules.findByEmployeeIdAndDateBetween(p.userId(), start, end);
		return rows.stream().map(ScheduleResponse::of).toList();
	}

	@Transactional
	public ScheduleResponse createSchedule(ScheduleRequest req) {
		CurrentUser.get().require("schedule:manage");
		var e = new Schedule();
		req.applyTo(e);
		validateAssignment(e);
		ScheduleResponse out = ScheduleResponse.of(schedules.save(e));
		realtime.publish("/topic/schedules");
		return out;
	}

	@Transactional
	public ScheduleResponse updateSchedule(long id, ScheduleRequest req) {
		CurrentUser.get().require("schedule:manage");
		Schedule e = schedules.lockById(id).orElseThrow(() -> ApiException.notFound("Không tìm thấy lịch làm"));
		String oldStatus = e.getStatus();
		req.applyTo(e);
		validateAssignment(e);
		syncCheckIn(e, oldStatus);
		realtime.publish("/topic/schedules");
		return ScheduleResponse.of(e);
	}

	@Transactional
	public void deleteSchedule(long id) {
		CurrentUser.get().require("schedule:manage");
		schedules.delete(Repos.find(schedules, id));
		realtime.publish("/topic/schedules");
	}

	/** Sao chép toàn bộ lịch từ tuần trước (targetWeekStart - 7 ngày) sang tuần đích; bỏ qua nhân viên đã nghỉ và ca bị trùng/chồng giờ. */
	@Transactional
	public CopyWeekResult copyWeek(LocalDate targetWeekStart) {
		CurrentUser.get().require("schedule:manage");
		if (targetWeekStart == null) {
			throw ApiException.badRequest("Thiếu ngày bắt đầu tuần đích");
		}
		LocalDate srcStart = targetWeekStart.minusDays(7);
		LocalDate srcEnd = srcStart.plusDays(6);
		List<Schedule> source = schedules.findByDateBetween(srcStart, srcEnd);
		if (source.isEmpty()) {
			throw ApiException.badRequest("Tuần trước chưa có lịch để sao chép");
		}
		Map<Long, User> userById = users.findAllById(source.stream().map(Schedule::getEmployeeId).distinct().toList())
				.stream().collect(Collectors.toMap(User::getId, Function.identity()));
		Map<Long, Shift> shiftById = shifts.findAll().stream().collect(Collectors.toMap(Shift::getId, Function.identity()));
		List<Schedule> targetExisting = new java.util.ArrayList<>(schedules.findByDateBetween(targetWeekStart, targetWeekStart.plusDays(6)));

		int created = 0;
		int skipped = 0;
		for (Schedule s : source) {
			User emp = userById.get(s.getEmployeeId());
			Shift shift = shiftById.get(s.getShiftId());
			if (emp == null || !"STAFF".equals(emp.getKind()) || "QUIT".equals(emp.getWorkStatus()) || shift == null) {
				skipped++;
				continue;
			}
			LocalDate targetDate = s.getDate().plusDays(7);
			if (hasConflict(targetExisting, s.getEmployeeId(), shift, targetDate, -1L, shiftById)) {
				skipped++;
				continue;
			}
			var next = new Schedule();
			next.setEmployeeId(s.getEmployeeId());
			next.setShiftId(s.getShiftId());
			next.setAreaId(s.getAreaId());
			next.setDate(targetDate);
			next.setStatus("SCHEDULED");
			targetExisting.add(schedules.save(next));
			created++;
		}
		if (created > 0) {
			realtime.publish("/topic/schedules");
		}
		return new CopyWeekResult(created, skipped);
	}

	/** Nhân viên tự điểm danh vào ca hôm nay (từ 30 phút trước giờ bắt đầu đến hết giờ ca). */
	@Transactional
	public ScheduleResponse checkIn(long id) {
		CurrentUser p = CurrentUser.get();
		if (!p.isStaff()) {
			throw ApiException.forbidden();
		}
		Schedule s = schedules.lockById(id).orElseThrow(() -> ApiException.notFound("Không tìm thấy ca làm"));
		if (!p.userId().equals(s.getEmployeeId())) {
			throw ApiException.forbidden();
		}
		LocalDate today = LocalDate.now(VN);
		if (!today.equals(s.getDate())) {
			throw ApiException.conflict("Chỉ check-in được cho ca làm trong ngày hôm nay");
		}
		if ("PRESENT".equals(s.getStatus())) {
			throw ApiException.conflict("Bạn đã check-in ca này rồi");
		}
		if ("ABSENT".equals(s.getStatus())) {
			throw ApiException.conflict("Ca này đã bị đánh dấu vắng, hãy báo quản lý nếu có nhầm lẫn");
		}
		Shift sh = Repos.find(shifts, s.getShiftId());
		LocalDateTime nowDt = LocalDateTime.now(VN);
		LocalDateTime openAt = s.getDate().atTime(LocalTime.parse(sh.getStart())).minusMinutes(30);
		LocalDateTime closeAt = s.getDate().atTime(LocalTime.parse(sh.getEnd()));
		if (nowDt.isBefore(openAt) || nowDt.isAfter(closeAt)) {
			throw ApiException.conflict("Chỉ check-in được từ " + openAt.toLocalTime() + " đến " + closeAt.toLocalTime());
		}
		s.setStatus("PRESENT");
		s.setCheckInAt(Instant.now());
		realtime.publish("/topic/schedules");
		return ScheduleResponse.of(s);
	}

	/** Quản lý điểm danh nhanh trạng thái có mặt / vắng / đã xếp. */
	@Transactional
	public ScheduleResponse setAttendance(long id, String status) {
		CurrentUser.get().require("schedule:manage");
		ApiException.requireOneOf(status, "Trạng thái phải là SCHEDULED, PRESENT hoặc ABSENT", "SCHEDULED", "PRESENT", "ABSENT");
		Schedule s = schedules.lockById(id).orElseThrow(() -> ApiException.notFound("Không tìm thấy lịch làm"));
		String old = s.getStatus();
		s.setStatus(status);
		syncCheckIn(s, old);
		realtime.publish("/topic/schedules");
		return ScheduleResponse.of(s);
	}

	/** Bảng tổng hợp công theo tháng (YYYY-MM). Quản lý xem mọi nhân viên; nhân viên thường chỉ xem dòng của mình. */
	@Transactional(readOnly = true)
	public List<ScheduleSummaryResponse> summary(YearMonth month) {
		CurrentUser p = CurrentUser.get();
		p.requireAny(VIEW);
		YearMonth target = month != null ? month : YearMonth.now(VN);
		LocalDate start = target.atDay(1);
		LocalDate end = target.atEndOfMonth();
		boolean all = p.canAny(MANAGE_VIEW);

		List<Schedule> rows = all ? schedules.findByDateBetween(start, end)
				: schedules.findByEmployeeIdAndDateBetween(p.userId(), start, end);
		Map<Long, Shift> shiftById = shifts.findAll().stream().collect(Collectors.toMap(Shift::getId, Function.identity()));
		Map<Long, Role> roleById = roles.findAll().stream().collect(Collectors.toMap(Role::getId, Function.identity()));

		List<User> staffList;
		if (all) {
			Set<Long> scheduledIds = rows.stream().map(Schedule::getEmployeeId).collect(Collectors.toSet());
			staffList = users.findByKind("STAFF").stream()
					.filter(u -> (!"QUIT".equals(u.getWorkStatus()) && !"ADMIN".equals(roleCode(roleById, u.getRoleId())))
							|| scheduledIds.contains(u.getId()))
					.sorted(Comparator.comparing(User::getFullName))
					.toList();
		} else {
			staffList = users.findById(p.userId()).stream().toList();
		}

		Map<Long, List<Schedule>> byEmp = rows.stream().collect(Collectors.groupingBy(Schedule::getEmployeeId));
		return staffList.stream().map(u -> {
			List<Schedule> list = byEmp.getOrDefault(u.getId(), List.of());
			int scheduled = 0;
			int present = 0;
			int absent = 0;
			long workedMin = 0;
			long plannedMin = 0;
			for (Schedule s : list) {
				long mins = shiftMinutes(shiftById.get(s.getShiftId()));
				plannedMin += mins;
				switch (s.getStatus()) {
					case "PRESENT" -> {
						present++;
						workedMin += mins;
					}
					case "ABSENT" -> absent++;
					default -> scheduled++;
				}
			}
			Role r = u.getRoleId() == null ? null : roleById.get(u.getRoleId());
			return new ScheduleSummaryResponse(u.getId(), u.getFullName(), u.getPosition(),
					r == null ? "Không đăng nhập" : r.getName(), list.size(), scheduled, present, absent, workedMin, plannedMin);
		}).toList();
	}

	// ---------- Giai đoạn 3: Yêu cầu đăng ký ca / xin nghỉ ----------

	@Transactional(readOnly = true)
	public List<ScheduleRequestResponse> requests(String status) {
		CurrentUser p = CurrentUser.get();
		p.requireAny(VIEW);
		List<WorkScheduleRequest> list;
		if (p.canAny(MANAGE_VIEW)) {
			if ("PENDING".equals(status)) {
				list = requests.findByStatusOrderByWorkDateAscIdAsc("PENDING");
			} else if (status == null || status.isBlank()) {
				list = Stream.concat(
						requests.findByStatusOrderByWorkDateAscIdAsc("PENDING").stream(),
						requests.findTop50ByStatusNotOrderByReviewedAtDescIdDesc("PENDING").stream()).toList();
			} else {
				list = requests.findTop50ByStatusNotOrderByReviewedAtDescIdDesc("PENDING").stream()
						.filter(r -> status.equals(r.getStatus())).toList();
			}
		} else {
			list = requests.findByEmployeeIdOrderByWorkDateDescIdDesc(p.userId());
			if (status != null && !status.isBlank()) {
				list = list.stream().filter(r -> status.equals(r.getStatus())).toList();
			}
		}
		return toRequestResponses(list);
	}

	@Transactional
	public ScheduleRequestResponse createRequest(ScheduleRequestCreate req) {
		CurrentUser p = CurrentUser.get();
		if (!p.isStaff()) {
			throw ApiException.forbidden();
		}
		User emp = Repos.find(users, p.userId());
		if ("QUIT".equals(emp.getWorkStatus())) {
			throw ApiException.forbidden();
		}
		LocalDate today = LocalDate.now(VN);
		var e = new WorkScheduleRequest();
		e.setEmployeeId(p.userId());
		e.setType(req.type());
		e.setReason(trim(req.reason(), 255));

		if ("LEAVE".equals(req.type())) {
			if (req.scheduleId() == null) {
				throw ApiException.badRequest("Chọn ca muốn xin nghỉ");
			}
			Schedule s = Repos.find(schedules, req.scheduleId());
			if (!p.userId().equals(s.getEmployeeId())) {
				throw ApiException.forbidden();
			}
			if (s.getDate().isBefore(today)) {
				throw ApiException.conflict("Không xin nghỉ cho ca đã qua");
			}
			if (!"SCHEDULED".equals(s.getStatus())) {
				throw ApiException.conflict("Chỉ xin nghỉ được ca đang ở trạng thái Đã xếp");
			}
			if (requests.existsByEmployeeIdAndShiftIdAndWorkDateAndTypeAndStatus(p.userId(), s.getShiftId(), s.getDate(), "LEAVE", "PENDING")) {
				throw ApiException.conflict("Bạn đã gửi yêu cầu xin nghỉ cho ca này rồi");
			}
			e.setScheduleId(s.getId());
			e.setWorkDate(s.getDate());
			e.setShiftId(s.getShiftId());
			e.setAreaId(s.getAreaId());
		} else {
			if (req.date() == null || req.shiftId() == null) {
				throw ApiException.badRequest("Chọn ngày và ca muốn đăng ký");
			}
			if (req.date().isBefore(today)) {
				throw ApiException.badRequest("Chỉ đăng ký ca từ hôm nay trở đi");
			}
			Shift sh = Repos.find(shifts, req.shiftId());
			if (requests.existsByEmployeeIdAndShiftIdAndWorkDateAndTypeAndStatus(p.userId(), sh.getId(), req.date(), "REGISTER", "PENDING")) {
				throw ApiException.conflict("Bạn đã gửi đăng ký ca này rồi");
			}
			Map<Long, Shift> shiftById = shifts.findAll().stream().collect(Collectors.toMap(Shift::getId, Function.identity()));
			List<Schedule> sameDay = schedules.findByEmployeeIdAndDate(p.userId(), req.date());
			if (hasConflict(sameDay, p.userId(), sh, req.date(), -1L, shiftById)) {
				throw ApiException.conflict("Bạn đã có ca trùng hoặc chồng giờ trong ngày này");
			}
			e.setWorkDate(req.date());
			e.setShiftId(sh.getId());
		}
		ScheduleRequestResponse out = toRequestResponses(List.of(requests.save(e))).get(0);
		realtime.publish("/topic/schedules");
		return out;
	}

	@Transactional
	public ScheduleRequestResponse cancelRequest(long id) {
		CurrentUser p = CurrentUser.get();
		WorkScheduleRequest r = requests.lockById(id).orElseThrow(() -> ApiException.notFound("Không tìm thấy yêu cầu"));
		if (!p.userId().equals(r.getEmployeeId())) {
			throw ApiException.forbidden();
		}
		if (!"PENDING".equals(r.getStatus())) {
			throw ApiException.conflict("Yêu cầu đã được xử lý");
		}
		r.setStatus("CANCELLED");
		r.setReviewedAt(Instant.now());
		realtime.publish("/topic/schedules");
		return toRequestResponses(List.of(r)).get(0);
	}

	@Transactional
	public ScheduleRequestResponse approveRequest(long id, Long areaId) {
		CurrentUser p = CurrentUser.get();
		p.require("schedule:manage");
		WorkScheduleRequest r = requests.lockById(id).orElseThrow(() -> ApiException.notFound("Không tìm thấy yêu cầu"));
		if (!"PENDING".equals(r.getStatus())) {
			throw ApiException.conflict("Yêu cầu đã được xử lý");
		}
		if ("REGISTER".equals(r.getType())) {
			var s = new Schedule();
			s.setEmployeeId(r.getEmployeeId());
			s.setShiftId(r.getShiftId());
			s.setAreaId(areaId);
			s.setDate(r.getWorkDate());
			s.setStatus("SCHEDULED");
			validateAssignment(s);
			Schedule saved = schedules.save(s);
			r.setAreaId(areaId);
			r.setScheduleId(saved.getId());
			audit.log("APPROVE_REGISTER_SHIFT", "schedule", saved.getId(),
					"Duyệt đăng ký ca #" + r.getId() + " ngày " + r.getWorkDate() + " cho nhân viên #" + r.getEmployeeId());
		} else {
			if (r.getScheduleId() != null) {
				schedules.findById(r.getScheduleId()).ifPresent(s -> {
					if ("SCHEDULED".equals(s.getStatus())) {
						schedules.delete(s);
					}
				});
			}
			audit.log("APPROVE_LEAVE_SHIFT", "schedule", r.getScheduleId(),
					"Duyệt xin nghỉ #" + r.getId() + " ngày " + r.getWorkDate() + " của nhân viên #" + r.getEmployeeId());
		}
		r.setStatus("APPROVED");
		r.setReviewedBy(p.userId());
		r.setReviewedAt(Instant.now());
		realtime.publish("/topic/schedules");
		return toRequestResponses(List.of(r)).get(0);
	}

	@Transactional
	public ScheduleRequestResponse rejectRequest(long id, String reason) {
		CurrentUser p = CurrentUser.get();
		p.require("schedule:manage");
		WorkScheduleRequest r = requests.lockById(id).orElseThrow(() -> ApiException.notFound("Không tìm thấy yêu cầu"));
		if (!"PENDING".equals(r.getStatus())) {
			throw ApiException.conflict("Yêu cầu đã được xử lý");
		}
		r.setStatus("REJECTED");
		r.setRejectReason(trim(reason, 255));
		r.setReviewedBy(p.userId());
		r.setReviewedAt(Instant.now());
		realtime.publish("/topic/schedules");
		return toRequestResponses(List.of(r)).get(0);
	}

	// ---------- Helpers ----------

	private static void checkShift(Shift e) {
		e.setName(e.getName().trim());
		if (e.getEnd().compareTo(e.getStart()) <= 0) {
			throw ApiException.badRequest("Giờ kết thúc ca phải sau giờ bắt đầu");
		}
	}

	private void validateAssignment(Schedule e) {
		User emp = users.findById(e.getEmployeeId()).orElseThrow(() -> ApiException.notFound("Không tìm thấy nhân viên"));
		if (!"STAFF".equals(emp.getKind())) {
			throw ApiException.badRequest("Tài khoản không phải nhân viên");
		}
		if ("QUIT".equals(emp.getWorkStatus())) {
			throw ApiException.conflict("Nhân viên " + emp.getFullName() + " đã nghỉ việc");
		}
		Shift sh = shifts.findById(e.getShiftId()).orElseThrow(() -> ApiException.notFound("Không tìm thấy ca làm"));
		if (e.getAreaId() != null && !areas.existsById(e.getAreaId())) {
			throw ApiException.notFound("Không tìm thấy khu vực");
		}
		long ignoreId = e.getId() == null ? -1L : e.getId();
		if (schedules.existsByEmployeeIdAndShiftIdAndDateAndIdNot(e.getEmployeeId(), e.getShiftId(), e.getDate(), ignoreId)) {
			throw ApiException.conflict("Nhân viên đã có ca này trong ngày");
		}
		Map<Long, Shift> shiftById = shifts.findAll().stream().collect(Collectors.toMap(Shift::getId, Function.identity()));
		List<Schedule> sameDay = schedules.findByEmployeeIdAndDate(e.getEmployeeId(), e.getDate());
		if (hasConflict(sameDay, e.getEmployeeId(), sh, e.getDate(), ignoreId, shiftById)) {
			throw ApiException.conflict("Ca làm bị trùng khung giờ với ca khác trong ngày");
		}
	}

	private static boolean hasConflict(List<Schedule> existing, Long empId, Shift targetShift, LocalDate date, long ignoreId, Map<Long, Shift> shiftById) {
		LocalTime tStart = LocalTime.parse(targetShift.getStart());
		LocalTime tEnd = LocalTime.parse(targetShift.getEnd());
		for (Schedule s : existing) {
			if (s.getId() != null && s.getId() == ignoreId) {
				continue;
			}
			if (!empId.equals(s.getEmployeeId()) || !date.equals(s.getDate())) {
				continue;
			}
			if (targetShift.getId().equals(s.getShiftId())) {
				return true;
			}
			Shift other = shiftById.get(s.getShiftId());
			if (other == null) {
				continue;
			}
			LocalTime oStart = LocalTime.parse(other.getStart());
			LocalTime oEnd = LocalTime.parse(other.getEnd());
			if (tStart.isBefore(oEnd) && oStart.isBefore(tEnd)) {
				return true;
			}
		}
		return false;
	}

	private static void syncCheckIn(Schedule s, String oldStatus) {
		if ("PRESENT".equals(s.getStatus())) {
			if (!"PRESENT".equals(oldStatus) || s.getCheckInAt() == null) {
				s.setCheckInAt(Instant.now());
			}
		} else {
			s.setCheckInAt(null);
		}
	}

	private static long shiftMinutes(Shift sh) {
		if (sh == null) {
			return 0;
		}
		return Math.max(0, Duration.between(LocalTime.parse(sh.getStart()), LocalTime.parse(sh.getEnd())).toMinutes());
	}

	private static String roleCode(Map<Long, Role> roleById, Long roleId) {
		Role r = roleId == null ? null : roleById.get(roleId);
		return r == null ? null : r.getCode();
	}

	private List<ScheduleRequestResponse> toRequestResponses(List<WorkScheduleRequest> list) {
		if (list.isEmpty()) {
			return List.of();
		}
		Map<Long, String> names = lookups.userNames(Stream.concat(
				list.stream().map(WorkScheduleRequest::getEmployeeId),
				list.stream().map(WorkScheduleRequest::getReviewedBy)).toList());
		Map<Long, Shift> shiftById = shifts.findAllById(list.stream().map(WorkScheduleRequest::getShiftId).distinct().toList())
				.stream().collect(Collectors.toMap(Shift::getId, Function.identity()));
		return list.stream().map(r -> {
			Shift sh = shiftById.get(r.getShiftId());
			return ScheduleRequestResponse.of(r, names.get(r.getEmployeeId()),
					sh == null ? null : sh.getName(),
					sh == null ? null : sh.getStart() + "–" + sh.getEnd(),
					names.get(r.getReviewedBy()));
		}).toList();
	}

	private static String trim(String s, int max) {
		if (s == null || s.isBlank()) {
			return null;
		}
		String t = s.strip();
		return t.length() > max ? t.substring(0, max) : t;
	}

}
