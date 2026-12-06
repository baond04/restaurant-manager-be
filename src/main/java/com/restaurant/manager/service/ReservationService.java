package com.restaurant.manager.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.restaurant.manager.dto.request.ReservationQuery;
import com.restaurant.manager.dto.request.ReservationRequest;
import com.restaurant.manager.dto.response.CursorPage;
import com.restaurant.manager.dto.response.ReservationResponse;
import com.restaurant.manager.entity.Area;
import com.restaurant.manager.entity.DiningTable;
import com.restaurant.manager.entity.Order;
import com.restaurant.manager.entity.Reservation;
import com.restaurant.manager.exception.ApiException;
import com.restaurant.manager.repository.AreaRepository;
import com.restaurant.manager.repository.KeysetQuery;
import com.restaurant.manager.repository.OrderRepository;
import com.restaurant.manager.repository.ReservationRepository;
import com.restaurant.manager.repository.UserRepository;
import com.restaurant.manager.security.CurrentUser;
import com.restaurant.manager.websocket.RealtimePublisher;

/**
 * Đặt bàn tự xác nhận (không có người duyệt), nên máy chủ tự kiểm tra: khóa bàn theo thứ tự id rồi kiểm trùng ±75 phút (1 tiếng ăn + 15 phút dọn),
 * đủ chỗ, phòng VIP từ 10 khách, đặt trước ít nhất 30 phút và tối đa 60 ngày, giới hạn số lượt đang hiệu lực.
 */
@Service
public class ReservationService {

	/** Thời lượng giữ bàn cho mỗi lượt đặt: 60 phút ăn + 15 phút dọn bàn = 75 phút. */
	static final Duration SLOT = Duration.ofMinutes(75);
	/** Khách tự sửa lượt đặt khi còn ít nhất 2 giờ trước giờ hẹn. */
	private static final Duration EDIT_BEFORE = Duration.ofHours(2);

	private final ReservationRepository reservations;
	private final AreaRepository areas;
	private final OrderRepository orders;
	private final UserRepository users;
	private final OrderService orderService;
	private final JdbcTemplate jdbc;

	private final AuditService audit;
	private final RealtimePublisher realtime;

	public ReservationService(ReservationRepository reservations, AreaRepository areas, OrderRepository orders, UserRepository users,
			OrderService orderService, JdbcTemplate jdbc, AuditService audit, RealtimePublisher realtime) {
		this.audit = audit;
		this.realtime = realtime;
		this.jdbc = jdbc;
		this.reservations = reservations;
		this.areas = areas;
		this.orders = orders;
		this.users = users;
		this.orderService = orderService;
	}

	/** Phân trang theo con trỏ trên giờ đến. Nhân viên thấy mọi lượt; khách thấy lượt của mình. */
	@Transactional(readOnly = true)
	public CursorPage<ReservationResponse> page(ReservationQuery f, String cursor, Integer limit) {
		CurrentUser p = CurrentUser.get();
		Long customerId = f.customerId();
		if (!(p.isStaff() && p.can("reservation:view"))) {
			if (!p.isCustomer()) {
				throw ApiException.forbidden();
			}
			customerId = p.userId();
		}
		var s = new KeysetQuery("reservations r", "r.time", "r.id", !"asc".equalsIgnoreCase(f.sort())).and("r.time >= ?", f.from())
				.and("r.time < ?", f.to()).in("r.status", f.status()).and("r.customer_id = ?", customerId)
				.and("r.area_id in (select a.id from areas a where a.floor_id = ?)", f.floorId()).search(f.q(), "r.guest_name", "r.guest_phone")
				.fetch(jdbc, cursor, limit);
		return new CursorPage<>(s.inOrder(reservations.findAllById(s.ids()), Reservation::getId).stream().map(ReservationResponse::of).toList(),
				s.nextCursor());
	}

	@Transactional
	public ReservationResponse create(ReservationRequest req) {
		CurrentUser p = CurrentUser.get();
		boolean staff = p.can("reservation:manage");
		validate(req, p, staff);
		List<Long> ids = req.tableIds().stream().distinct().sorted().toList();
		Long areaId = lockFreeTables(ids, req, -1L);
		if (!staff) {
			limitActive(p, req.guestPhone());
		}
		var r = new Reservation();
		// Nhân viên đặt hộ qua điện thoại: số điện thoại trùng tài khoản khách thì gắn vào tài khoản đó (hiện trong lịch sử đặt bàn)
		r.setCustomerId(p.isCustomer() ? p.userId()
				: users.findByPhone(req.guestPhone()).filter(u -> "CUSTOMER".equals(u.getKind())).map(u -> u.getId()).orElse(null));
		r.setGuestName(p.isCustomer() && req.guestName() == null ? Repos.find(users, p.userId()).getFullName() : req.guestName().trim());
		r.setGuestPhone(req.guestPhone());
		r.setTime(req.time());
		r.setGuestCount(req.guestCount());
		r.setAreaId(areaId);
		r.setNote(req.note());
		r.setTableIds(new ArrayList<>(ids));
		ReservationResponse out = ReservationResponse.of(reservations.save(r));
		publishReservation(r, false);
		return out;
	}

	/**
	 * Đổi giờ, số khách, bàn, thông tin liên hệ của lượt còn hiệu lực; kiểm tra lại như khi tạo, bỏ qua chính lượt này.
	 * Nhân viên sửa mọi lượt; khách tự sửa lượt của mình khi còn hơn 2 giờ trước giờ hẹn.
	 */
	@Transactional
	public ReservationResponse update(long id, ReservationRequest req) {
		CurrentUser p = CurrentUser.get();
		Reservation r = reservations.lockById(id).orElseThrow(() -> ApiException.notFound("Không tìm thấy lượt đặt"));
		boolean staff = p.can("reservation:manage");
		boolean owner = p.isCustomer() && p.userId().equals(r.getCustomerId());
		if (!staff && !owner) {
			throw ApiException.forbidden();
		}
		if (!"CONFIRMED".equals(r.getStatus())) {
			throw ApiException.conflict("Chỉ sửa được lượt đặt đang chờ khách đến");
		}
		if (!staff && r.getTime().isBefore(Instant.now().plus(EDIT_BEFORE))) {
			throw ApiException.conflict("Chỉ tự sửa được trước giờ hẹn hơn 2 giờ. Hãy gọi nhà hàng để đổi.");
		}
		validate(req, p, staff);
		List<Long> ids = req.tableIds().stream().distinct().sorted().toList();
		r.setAreaId(lockFreeTables(ids, req, r.getId()));
		r.setGuestName(req.guestName() == null || req.guestName().isBlank() ? r.getGuestName() : req.guestName().trim());
		r.setGuestPhone(req.guestPhone());
		if (r.getCustomerId() == null) {
			users.findByPhone(req.guestPhone()).filter(u -> "CUSTOMER".equals(u.getKind())).ifPresent(u -> r.setCustomerId(u.getId()));
		}
		r.setTime(req.time());
		r.setGuestCount(req.guestCount());
		r.setNote(req.note());
		r.setTableIds(new ArrayList<>(ids));
		publishReservation(r, false);
		return ReservationResponse.of(r);
	}

	/** Khóa bàn theo thứ tự id (hai người đặt cùng lúc không khóa chéo), kiểm trùng ±75 phút, phòng VIP, đủ chỗ. Trả khu vực. */
	private Long lockFreeTables(List<Long> ids, ReservationRequest req, Long exceptReservationId) {
		int seats = 0;
		Long areaId = null;
		for (Long id : ids) {
			DiningTable t = orderService.lockTable(id);
			if (!Boolean.TRUE.equals(t.getIsActive())) {
				throw ApiException.badRequest("Bàn " + t.getCode() + " không còn sử dụng");
			}
			if (reservations.tableBusy(t.getId(), req.time().minus(SLOT), req.time().plus(SLOT), exceptReservationId)) {
				throw ApiException.conflict("Bàn " + t.getCode() + " vừa có người đặt");
			}
			Area a = Repos.find(areas, t.getAreaId());
			if ("VIP_ROOM".equals(a.getType()) && req.guestCount() < 10) {
				throw ApiException.badRequest("Phòng VIP nhận từ 10 khách");
			}
			seats += t.getSeats();
			areaId = t.getAreaId();
		}
		if (seats < req.guestCount()) {
			throw ApiException.badRequest("Các bàn đã chọn chỉ có " + seats + " chỗ");
		}
		return areaId;
	}

	/** Nhân viên nhận bàn, đánh dấu không đến, hủy; khách chỉ hủy lượt của mình. */
	@Transactional
	public ReservationResponse setStatus(long id, String status) {
		CurrentUser p = CurrentUser.get();
		Reservation r = reservations.lockById(id).orElseThrow(() -> ApiException.notFound("Không tìm thấy lượt đặt"));
		boolean owner = p.isCustomer() && p.userId().equals(r.getCustomerId());
		if (!(p.can("reservation:manage") || owner && "CANCELLED".equals(status))) {
			throw ApiException.forbidden();
		}
		if (!"CONFIRMED".equals(r.getStatus()) && !"SEATED".equals(r.getStatus())) {
			throw ApiException.conflict("Lượt đặt đã kết thúc");
		}
		ApiException.requireOneOf(status, "Trạng thái không hợp lệ: " + status, "SEATED", "CANCELLED", "NO_SHOW", "COMPLETED");
		if ("SEATED".equals(status)) {
			seat(r, p);
		}
		if (p.isStaff() && ("CANCELLED".equals(status) || "NO_SHOW".equals(status))) {
			audit.log("CANCELLED".equals(status) ? "CANCEL" : "NO_SHOW", "reservation", r.getId(), r.getGuestName() + " " + r.getGuestPhone() + ", " + r.getTime());
		}
		r.setStatus(status);
		publishReservation(r, "SEATED".equals(status));
		return ReservationResponse.of(r);
	}

	/** Giữ bàn 15 phút sau giờ hẹn; quá thì tự đánh dấu không đến (chạy mỗi 5 phút). */
	@org.springframework.scheduling.annotation.Scheduled(fixedDelay = 300_000, initialDelay = 60_000)
	@Transactional
	public void markNoShows() {
		List<Reservation> expired = reservations.findByStatusInAndTimeBetween(List.of("CONFIRMED"), Instant.EPOCH, Instant.now().minus(Duration.ofMinutes(15))); // mọi lượt quá giờ, kể cả khi máy chủ tắt nhiều ngày
		if (!expired.isEmpty()) {
			expired.forEach(r -> {
				r.setStatus("NO_SHOW");
				publishReservation(r, false);
			});
		}
	}

	private void publishReservation(Reservation r, boolean seated) {
		realtime.publish("/topic/reservations", "/topic/reservations/availability", "/topic/nav", "/topic/dashboard",
				seated ? "/topic/tables" : null,
				seated ? "/topic/orders" : null,
				r.getCustomerId() != null ? "/topic/customer/" + r.getCustomerId() : null);
	}

	/** Bàn nào đã có lượt đặt quanh khoảng giờ; không kèm thông tin khách nên trang đặt bàn công khai dùng được. */
	@Transactional(readOnly = true)
	public List<Map<String, Object>> busySlots(Instant from, Instant to) {
		return reservations.findByStatusInAndTimeBetween(List.of("CONFIRMED", "SEATED"), from.minus(SLOT), to.plus(SLOT)).stream()
				.flatMap(r -> r.getTableIds().stream().map(t -> Map.<String, Object>of("tableId", t, "time", r.getTime()))).toList();
	}

	private void seat(Reservation r, CurrentUser p) {
		if (r.getTableIds().isEmpty()) {
			throw ApiException.badRequest("Chưa gán bàn cho lượt đặt này");
		}
		var tables = r.getTableIds().stream().sorted().map(orderService::lockTable).toList();
		tables.stream().filter(t -> "OCCUPIED".equals(t.getStatus())).findFirst().ifPresent(t -> {
			throw ApiException.conflict("Bàn " + t.getCode() + " đang có khách");
		});
		tables.forEach(t -> t.setStatus("OCCUPIED"));
		var o = new Order(); // một đơn cho cả lượt đặt, gắn với bàn có id nhỏ nhất
		o.setTableId(tables.stream().min(Comparator.comparing(DiningTable::getId)).orElseThrow().getId());
		o.setReservationId(r.getId());
		o.setCustomerId(r.getCustomerId());
		o.setOpenedBy(p.userId());
		o.setGuestCount(r.getGuestCount());
		orders.save(o);
	}

	private static void validate(ReservationRequest req, CurrentUser p, boolean staff) {
		if (req.time() == null || req.guestCount() == null || req.tableIds() == null || req.tableIds().isEmpty()) {
			throw ApiException.badRequest("Thiếu giờ đến, số khách hoặc bàn");
		}
		if (req.guestPhone() == null || !req.guestPhone().matches("0\\d{9}")) {
			throw ApiException.badRequest("Số điện thoại phải là 10 số, bắt đầu bằng 0");
		}
		if (!p.isCustomer() && (req.guestName() == null || req.guestName().isBlank())) {
			throw ApiException.badRequest("Thiếu họ tên");
		}
		Instant now = Instant.now();
		if (req.guestCount() < 2 || req.guestCount() > 12) {
			throw ApiException.badRequest("Số khách đặt bàn từ 2 đến 12 khách");
		}
		if (staff && req.time().isBefore(now.minus(Duration.ofMinutes(15)))) {
			throw ApiException.badRequest("Giờ đến đã qua");
		}
		if (!staff && req.time().isBefore(now.plus(Duration.ofMinutes(30)))) {
			throw ApiException.badRequest("Cần đặt trước ít nhất 30 phút");
		}
		if (req.time().isAfter(now.plus(Duration.ofDays(60)))) {
			throw ApiException.badRequest("Chỉ đặt trước tối đa 60 ngày");
		}
	}

	/** Tài khoản tối đa 2 lượt sắp tới; khách không đăng nhập tối đa 1 lượt theo số điện thoại. */
	private void limitActive(CurrentUser p, String phone) {
		long n = p.isCustomer() ? reservations.countByCustomerIdAndStatusAndTimeAfter(p.userId(), "CONFIRMED", Instant.now())
				: reservations.countByGuestPhoneAndStatusAndTimeAfter(phone, "CONFIRMED", Instant.now());
		if (n >= (p.isCustomer() ? 2 : 1)) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
					p.isCustomer() ? "Mỗi tài khoản giữ tối đa 2 lượt đặt sắp tới" : "Số điện thoại này đã có lượt đặt sắp tới");
		}
	}

}
