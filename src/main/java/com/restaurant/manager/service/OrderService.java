package com.restaurant.manager.service;

import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.restaurant.manager.dto.request.OrderLineRequest;
import com.restaurant.manager.dto.request.OrderQuery;
import com.restaurant.manager.dto.response.CursorPage;
import com.restaurant.manager.dto.response.KitchenLineResponse;
import com.restaurant.manager.dto.response.OrderItemResponse;
import com.restaurant.manager.dto.response.OrderResponse;
import com.restaurant.manager.entity.DiningTable;
import com.restaurant.manager.entity.Item;
import com.restaurant.manager.entity.Order;
import com.restaurant.manager.entity.OrderItem;
import com.restaurant.manager.entity.Reservation;
import com.restaurant.manager.exception.ApiException;
import com.restaurant.manager.repository.DiningTableRepository;
import com.restaurant.manager.repository.ItemRepository;
import com.restaurant.manager.repository.KeysetQuery;
import com.restaurant.manager.repository.OrderItemRepository;
import com.restaurant.manager.repository.OrderRepository;
import com.restaurant.manager.repository.ReservationRepository;
import com.restaurant.manager.repository.ServiceRequestRepository;
import com.restaurant.manager.repository.UserRepository;
import com.restaurant.manager.security.CurrentUser;
import com.restaurant.manager.websocket.RealtimePublisher;

/**
 * Phiên bàn và gọi món. Món gọi xong ở PENDING (chờ bếp), bếp nhận nấu (COOKING), nấu xong là ra món luôn (SERVED).
 * Trừ kho theo công thức ngay lúc gọi; hủy món thì hoàn kho (chưa nấu) hoặc ghi hao hụt (đã nấu).
 * Khách tại bàn chỉ gọi món vào đúng đơn đang mở của bàn mình (orderId trong token), không tin orderId client gửi.
 */
@Service
public class OrderService {

	/** Quyền xem toàn bộ đơn: vận hành, thu ngân, báo cáo. */
	static final Set<String> VIEW = Set.of("order:view", "order:create", "table:view", "bill:view", "dashboard:view", "report:view", "customer:view",
			"request:handle");

	private final OrderRepository orders;
	private final OrderItemRepository lines;
	private final DiningTableRepository tables;
	private final ItemRepository items;
	private final ServiceRequestRepository requests;
	private final ReservationRepository reservations;
	private final InventoryService inventory;
	private final UserRepository users;
	private final JdbcTemplate jdbc;

	/** Thứ tự vòng đời món; chỉ được đi tới, không lùi. */
	static final List<String> LIFECYCLE = List.of("PENDING", "COOKING", "READY", "SERVED");

	private final AuditService audit;
	private final RealtimePublisher realtime;

	public OrderService(OrderRepository orders, OrderItemRepository lines, DiningTableRepository tables, ItemRepository items,
			ServiceRequestRepository requests, ReservationRepository reservations, InventoryService inventory, UserRepository users,
			JdbcTemplate jdbc, AuditService audit, RealtimePublisher realtime) {
		this.audit = audit;
		this.realtime = realtime;
		this.users = users;
		this.jdbc = jdbc;
		this.orders = orders;
		this.lines = lines;
		this.tables = tables;
		this.items = items;
		this.requests = requests;
		this.reservations = reservations;
		this.inventory = inventory;
	}

	/** Đơn mới nhất trước, phân trang theo con trỏ. Nhân viên thấy mọi đơn; khách có tài khoản thấy đơn của mình; khách tại bàn thấy đơn của bàn mình. */
	@Transactional(readOnly = true)
	public CursorPage<OrderResponse> page(OrderQuery f, String cursor, Integer limit) {
		CurrentUser p = CurrentUser.get();
		Long customerId = f.customerId();
		Long orderId = null;
		if (!(p.isStaff() && p.canAny(VIEW))) {
			if (p.isCustomer()) {
				customerId = p.userId();
			} else if (p.isGuest()) {
				orderId = p.orderId();
			} else {
				throw ApiException.forbidden();
			}
		}
		var s = new KeysetQuery("orders o", "o.opened_at", "o.id", true).and("o.status = ?", f.status()).and("o.customer_id = ?", customerId)
				.and("o.table_id = ?", f.tableId()).and("o.id = ?", orderId).and("o.opened_at >= ?", f.from()).and("o.opened_at < ?", f.to())
				.fetch(jdbc, cursor, limit);
		return new CursorPage<>(s.inOrder(orders.findAllById(s.ids()), Order::getId).stream().map(OrderResponse::of).toList(), s.nextCursor());
	}

	/**
	 * Đơn đang phục vụ, số lượng có giới hạn (không quá số bàn cộng đơn mang đi) nên trả hết, không phân trang.
	 * Nhân viên: mọi đơn OPEN; khách tại bàn: đơn của phiên bàn (kể cả đã thanh toán, để hiện hóa đơn); khách có tài khoản: đơn OPEN của mình.
	 */
	@Transactional(readOnly = true)
	public List<OrderResponse> active() {
		return activeOrders(CurrentUser.get()).stream().map(OrderResponse::of).toList();
	}

	/** Món của các đơn đang phục vụ (cùng phạm vi với active()). */
	@Transactional(readOnly = true)
	public List<OrderItemResponse> activeLines() {
		var ids = activeOrders(CurrentUser.get()).stream().map(Order::getId).toList();
		return ids.isEmpty() ? List.of() : lines.findByOrderIdIn(ids).stream().map(OrderItemResponse::of).toList();
	}

	private List<Order> activeOrders(CurrentUser p) {
		if (p.isStaff() && p.canAny(VIEW)) {
			return orders.findByStatus("OPEN");
		}
		if (p.isGuest()) {
			return orders.findById(p.orderId()).stream().toList();
		}
		if (p.isCustomer()) {
			return orders.findByCustomerIdAndStatus(p.userId(), "OPEN");
		}
		throw ApiException.forbidden();
	}

	/** Ai đang ngồi bàn: giờ mở, nhân viên mở hoặc xác nhận, khách có tài khoản, lượt đặt bàn, tên khách nhập khi vào bàn trên web. */
	public record OrderInfo(long orderId, Instant openedAt, String openedBy, String customerName, String customerPhone, String customerEmail,
			Long reservationId, String reservationName, String reservationPhone, Instant reservationTime, String webGuestName) {
	}

	@Transactional(readOnly = true)
	public OrderInfo info(long orderId) {
		CurrentUser.get().requireAny(VIEW);
		return jdbc.query("""
				select o.opened_at, ob.full_name opened_by, c.full_name customer_name, c.phone customer_phone, c.email customer_email,
				       r.id reservation_id, r.guest_name reservation_name, r.guest_phone reservation_phone, r.time reservation_time,
				       (select j.guest_name from join_requests j where j.order_id = o.id and j.status = 'APPROVED' order by j.id limit 1) web_guest_name
				from orders o
				left join users ob on ob.id = o.opened_by
				left join users c on c.id = o.customer_id
				left join reservations r on r.id = o.reservation_id
				where o.id = ?""", (rs, i) -> new OrderInfo(orderId, rs.getTimestamp("opened_at").toInstant(), rs.getString("opened_by"),
				rs.getString("customer_name"), rs.getString("customer_phone"), rs.getString("customer_email"),
				rs.getObject("reservation_id", Long.class), rs.getString("reservation_name"), rs.getString("reservation_phone"),
				rs.getTimestamp("reservation_time") == null ? null : rs.getTimestamp("reservation_time").toInstant(), rs.getString("web_guest_name")), orderId)
				.stream().findFirst().orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn"));
	}

	@Transactional
	public OrderResponse open(long tableId, int guestCount, Long reservationId, Long customerId, String customerPhone) {
		return open(tableId, guestCount, reservationId, customerId, customerPhone, null);
	}

	@Transactional
	public OrderResponse open(long tableId, int guestCount, Long reservationId, Long customerId, String customerPhone, String customerEmail) {
		CurrentUser p = CurrentUser.get();
		p.require("table:operate");
		// Khóa lượt đặt trước khi khóa bàn (cùng thứ tự với ReservationService) để tránh khóa chéo.
		Reservation reservation = null;
		if (reservationId != null) {
			reservation = reservations.lockById(reservationId).orElseThrow(() -> ApiException.notFound("Không tìm thấy lượt đặt"));
			if (Set.of("CANCELLED", "NO_SHOW", "COMPLETED").contains(reservation.getStatus())) {
				throw ApiException.conflict("Lượt đặt đã kết thúc");
			}
		}
		DiningTable t = lockTable(tableId);
		if (!Boolean.TRUE.equals(t.getIsActive())) {
			throw ApiException.conflict("Bàn " + t.getCode() + " đang ngừng dùng");
		}
		if ("OCCUPIED".equals(t.getStatus())) {
			throw ApiException.conflict("Bàn " + t.getCode() + " đang có khách");
		}
		Long cid = resolveCustomerId(customerId, customerEmail, customerPhone);
		if (reservation != null) {
			if (cid == null) {
				cid = reservation.getCustomerId();
			} else if (reservation.getCustomerId() == null) {
				reservation.setCustomerId(cid);
			}
			if ("CONFIRMED".equals(reservation.getStatus())) {
				reservation.setStatus("SEATED");
			}
		}
		var o = new Order();
		o.setTableId(tableId);
		o.setReservationId(reservationId);
		o.setCustomerId(cid);
		o.setOpenedBy(p.userId());
		o.setGuestCount(Math.max(1, guestCount));
		t.setStatus("OCCUPIED");
		requests.closeByTableAndType(tableId, "OPEN_TABLE"); // khách đã báo mở bàn thì yêu cầu đó xong
		Order saved = orders.save(o);
		publishOrderTopics(saved, false);
		realtime.publish("/topic/tables", "/topic/service", "/topic/nav",
				reservation != null ? "/topic/reservations" : null,
				reservation != null ? "/topic/reservations/availability" : null);
		return OrderResponse.of(saved);
	}

	@Transactional
	public OrderResponse move(long orderId, long toTableId) {
		CurrentUser.get().require("table:operate");
		Order o = openOrder(orderId);
		DiningTable to = lockTable(toTableId);
		if (!"AVAILABLE".equals(to.getStatus())) {
			throw ApiException.conflict("Bàn " + to.getCode() + " không trống");
		}
		lockTable(o.getTableId()).setStatus("CLEANING");
		o.setTableId(toTableId);
		to.setStatus("OCCUPIED");
		realtime.publish("/topic/tables", "/topic/orders", "/topic/kitchen", "/topic/order/" + o.getId());
		return OrderResponse.of(o);
	}

	/** Gọi món: nhân viên gọi hộ (có thể mở đơn mang đi), hoặc khách tại bàn gọi vào đơn của mình. */
	@Transactional
	public OrderResponse addItems(Long orderId, Long tableId, String type, List<OrderLineRequest> req, String source) {
		CurrentUser p = CurrentUser.get();
		if (req == null || req.isEmpty()) {
			throw ApiException.badRequest("Chưa chọn món");
		}
		Order o;
		if (p.isGuest()) {
			o = openOrder(p.orderId());
		} else {
			p.require("order:create");
			o = orderId != null ? openOrder(orderId) : tableId != null ? orders.findFirstByTableIdAndStatus(tableId, "OPEN").orElse(null) : null;
			if (o == null) {
				if (tableId != null) {
					throw ApiException.conflict("Bàn chưa mở, hãy mở bàn trước");
				}
				o = new Order(); // mang đi: không có bàn
				o.setType("TAKEAWAY".equals(type) ? "TAKEAWAY" : "DINE_IN");
				o.setOpenedBy(p.userId());
				o = orders.save(o);
			}
		}
		String fallback = source != null ? source : p.isStaff() ? "STAFF" : "MENU";
		for (OrderLineRequest l : req) {
			Item it = items.findById(l.itemId() == null ? -1 : l.itemId()).filter(i -> i.getDeletedAt() == null)
					.orElseThrow(() -> ApiException.notFound("Món không còn trong thực đơn"));
			if (!Boolean.TRUE.equals(it.getIsAvailable())) {
				throw ApiException.conflict(it.getName() + " đã hết");
			}
			int qty = l.qty() == null ? 1 : l.qty();
			if (qty < 1 || qty > 50) {
				throw ApiException.badRequest("Số lượng phải từ 1 đến 50");
			}
			var line = new OrderItem();
			line.setOrderId(o.getId());
			line.setItemId(it.getId());
			line.setQty(qty);
			line.setUnitPrice(it.getPrice()); // giá tại lúc gọi
			line.setNote(l.note());
			line.setSource(Arrays.asList("MENU", "CHATBOT", "STAFF").contains(l.source()) ? l.source() : fallback);
			inventory.consume(it, qty, lines.save(line));
		}
		publishOrderTopics(o, true);
		return OrderResponse.of(o);
	}

	@Transactional
	public OrderResponse cancel(long orderId) {
		CurrentUser.get().require("order:create");
		Order o = openOrder(orderId);
		if (lines.existsByOrderIdAndStatusNot(orderId, "CANCELLED")) {
			throw ApiException.conflict("Đơn đã có món, không hủy được");
		}
		o.setStatus("CANCELLED");
		o.setClosedAt(Instant.now());
		if (o.getTableId() != null) {
			lockTable(o.getTableId()).setStatus("AVAILABLE");
			realtime.publish("/topic/tables");
		}
		publishOrderTopics(o, false);
		return OrderResponse.of(o);
	}

	/**
	 * Hủy món. Nhân viên (order:cancel_item) hủy được mọi lúc nhưng phải ghi lý do; khách hủy được món của bàn mình khi bếp chưa nhận (PENDING).
	 * Chưa nấu thì hoàn kho, đã nấu thì ghi hao hụt.
	 */
	@Transactional
	public OrderItemResponse cancelLine(long lineId, String reason) {
		CurrentUser p = CurrentUser.get();
		OrderItem l = lines.lockById(lineId).orElseThrow(() -> ApiException.notFound("Không tìm thấy món"));
		Order o = openOrder(l.getOrderId());
		if ("CANCELLED".equals(l.getStatus())) {
			throw ApiException.conflict("Món đã hủy");
		}
		if (p.isStaff() && p.can("order:cancel_item")) {
			if (reason == null || reason.isBlank()) {
				throw ApiException.badRequest("Nhập lý do hủy món");
			}
		} else if (!p.isStaff() && visible(p, o)) {
			if (!"PENDING".equals(l.getStatus())) {
				throw ApiException.conflict("Bếp đã nhận món, vui lòng báo nhân viên để hủy");
			}
			reason = reason == null || reason.isBlank() ? "Khách tự hủy" : reason;
		} else {
			throw ApiException.forbidden();
		}
		inventory.release(l, !"PENDING".equals(l.getStatus()), p.userId());
		if (p.isStaff()) {
			audit.log("CANCEL_ITEM", "order", o.getId(), "Hủy " + l.getQty() + " × món #" + l.getItemId() + " (" + l.getStatus() + ") đơn #" + o.getId() + ": " + reason.trim());
		}
		l.setStatus("CANCELLED");
		l.setCancelReason(reason.trim());
		l.setStatusAt(Instant.now());
		publishOrderTopics(o, true);
		return OrderItemResponse.of(l);
	}

	/** Bếp nhận món (COOKING), nấu xong là ra món (SERVED): phục vụ mang ra ngay, không bấm trên hệ thống. Chỉ đi tới. */
	@Transactional
	public OrderItemResponse setLineStatus(long lineId, String status) {
		CurrentUser p = CurrentUser.get();
		ApiException.requireOneOf(status, "Trạng thái món không hợp lệ", "COOKING", "SERVED");
		p.require("kitchen:operate");
		OrderItem l = lines.lockById(lineId).orElseThrow(() -> ApiException.notFound("Không tìm thấy món"));
		// Khách có thể chuyển khoản trước khi món ra hết: đơn đã thanh toán (COMPLETED) bếp vẫn nấu tiếp và mang ra được
		if ("CANCELLED".equals(Repos.find(orders, l.getOrderId()).getStatus())) {
			throw ApiException.conflict("Đơn đã hủy");
		}
		int from = LIFECYCLE.indexOf(l.getStatus());
		if (from < 0 || LIFECYCLE.indexOf(status) <= from) {
			throw ApiException.conflict("Món đang ở trạng thái " + l.getStatus() + ", không chuyển sang " + status + " được");
		}
		l.setStatus(status);
		l.setStatusAt(Instant.now());
		realtime.publish("/topic/kitchen", "/topic/orders", "/topic/order/" + l.getOrderId(), "/topic/nav", "/topic/bills");
		return OrderItemResponse.of(l);
	}

	/** Phục vụ xác nhận đã nhận/giao món đã ra từ bếp (ẩn khỏi danh sách theo dõi gọi món, vẫn tính tiền). */
	@Transactional
	public OrderItemResponse confirmLine(long lineId) {
		CurrentUser.get().requireAny(Set.of("order:create", "table:operate"));
		OrderItem l = lines.lockById(lineId).orElseThrow(() -> ApiException.notFound("Không tìm thấy món"));
		if (!Set.of("READY", "SERVED").contains(l.getStatus())) {
			throw ApiException.conflict("Món chưa ở trạng thái đã ra món");
		}
		if (l.getConfirmedAt() == null) {
			l.setConfirmedAt(Instant.now());
		}
		realtime.publish("/topic/orders", "/topic/order/" + l.getOrderId());
		return OrderItemResponse.of(l);
	}

	/** Phục vụ xác nhận toàn bộ món đã ra của một đơn. */
	@Transactional
	public List<OrderItemResponse> confirmOrderServed(long orderId) {
		CurrentUser.get().requireAny(Set.of("order:create", "table:operate"));
		orders.lockById(orderId).orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn"));
		Instant now = Instant.now();
		List<OrderItem> list = lines.findByOrderId(orderId);
		for (OrderItem l : list) {
			if (Set.of("READY", "SERVED").contains(l.getStatus()) && l.getConfirmedAt() == null) {
				l.setConfirmedAt(now);
			}
		}
		realtime.publish("/topic/orders", "/topic/order/" + orderId);
		return list.stream().map(OrderItemResponse::of).toList();
	}

	/** Màn hình bếp: món chưa mang ra (kể cả của đơn đã chuyển khoản trước), cũ nhất trước. */
	@Transactional(readOnly = true)
	public List<KitchenLineResponse> kitchen() {
		CurrentUser.get().requireAny(Set.of("kitchen:operate", "order:view", "order:create"));
		List<OrderItem> active = lines.findByStatusIn(List.of("PENDING", "COOKING"));
		List<Order> live = orders.findAllById(active.stream().map(OrderItem::getOrderId).distinct().toList()).stream()
				.filter(o -> !"CANCELLED".equals(o.getStatus())).toList();
		Map<Long, String> tableCode = tables.findAllById(live.stream().map(Order::getTableId).filter(Objects::nonNull).toList()).stream()
				.collect(Collectors.toMap(DiningTable::getId, DiningTable::getCode));
		Map<Long, String> orderTable = live.stream()
				.collect(Collectors.toMap(Order::getId, o -> o.getTableId() == null ? "Mang đi" : tableCode.getOrDefault(o.getTableId(), "")));
		active = active.stream().filter(l -> orderTable.containsKey(l.getOrderId())).toList();
		Map<Long, Item> itemById = items.findAllById(active.stream().map(OrderItem::getItemId).distinct().toList()).stream()
				.collect(Collectors.toMap(Item::getId, Function.identity()));
		return active.stream().sorted(Comparator.comparing(OrderItem::getCreatedAt))
				.map(l -> KitchenLineResponse.of(l, orderTable.get(l.getOrderId()), itemById.get(l.getItemId()))).toList();
	}

	/** Gắn khách có tài khoản (theo email hoặc số điện thoại) vào đơn đang mở: lưu lịch sử bàn, đặt bàn (nếu có), gọi món và hóa đơn. */
	@Transactional
	public OrderResponse attachCustomer(long orderId, String phone) {
		return attachCustomer(orderId, phone, null);
	}

	@Transactional
	public OrderResponse attachCustomer(long orderId, String phone, String email) {
		CurrentUser.get().require("order:create");
		Order o = openOrder(orderId);
		Long cid = resolveCustomerId(null, email, phone);
		if (cid == null) {
			throw ApiException.badRequest("Nhập email hoặc số điện thoại khách");
		}
		o.setCustomerId(cid);
		boolean reservationUpdated = syncReservation(o.getReservationId(), cid, false);
		publishOrderTopics(o, false);
		if (reservationUpdated) {
			realtime.publish("/topic/reservations", "/topic/reservations/availability");
		}
		return OrderResponse.of(o);
	}

	boolean syncReservation(Long reservationId, Long customerId, boolean complete) {
		if (reservationId == null) {
			return false;
		}
		Reservation r = reservations.findById(reservationId).orElse(null);
		if (r == null) {
			return false;
		}
		boolean changed = false;
		if (customerId != null && r.getCustomerId() == null) {
			r.setCustomerId(customerId);
			changed = true;
		}
		if (complete && Set.of("CONFIRMED", "SEATED").contains(r.getStatus())) {
			r.setStatus("COMPLETED");
			changed = true;
		}
		return changed;
	}

	private void publishOrderTopics(Order o, boolean kitchenChanged) {
		realtime.publish("/topic/orders", "/topic/order/" + o.getId(), "/topic/nav", "/topic/dashboard",
				kitchenChanged ? "/topic/kitchen" : null,
				kitchenChanged ? "/topic/bills" : null,
				o.getCustomerId() != null ? "/topic/customer/" + o.getCustomerId() : null);
	}

	Long resolveCustomerId(Long customerId, String customerEmail, String customerPhone) {
		if (customerId != null) {
			return customerId;
		}
		if (customerEmail != null && !customerEmail.isBlank()) {
			return customerIdByEmail(customerEmail);
		}
		return customerIdByPhone(customerPhone);
	}

	Long customerIdByEmail(String email) {
		if (email == null || email.isBlank()) {
			return null;
		}
		String e = email.trim().toLowerCase(java.util.Locale.ROOT);
		return requireCustomer(users.findByEmailIgnoreCase(e), "Không có khách hàng nào dùng email " + e);
	}

	/** Số điện thoại trống thì null; có số mà không phải khách có tài khoản thì 404 để nhân viên biết gõ sai. */
	Long customerIdByPhone(String phone) {
		if (phone == null || phone.isBlank()) {
			return null;
		}
		String p = phone.trim();
		return requireCustomer(users.findByPhone(p), "Không có khách nào dùng số " + p);
	}

	private static Long requireCustomer(java.util.Optional<com.restaurant.manager.entity.User> user, String notFoundMessage) {
		return user.filter(u -> "CUSTOMER".equals(u.getKind())).map(u -> u.getId())
				.orElseThrow(() -> ApiException.notFound(notFoundMessage));
	}

	/**
	 * Khách quét QR: bàn đang mở thì trả đơn, chưa mở thì 409 để giao diện hiện "Báo nhân viên mở bàn".
	 * Khách đã đăng nhập mà đơn chưa có chủ thì gắn tài khoản vào đơn: đơn hiện trong lịch sử ăn và được tích điểm.
	 */
	@Transactional
	/** Đơn đang mở, đã khóa dòng: hai người thao tác cùng lúc thì một người nhận 409. */
	Order openOrder(long orderId) {
		Order o = orders.lockById(orderId).orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn"));
		if (!"OPEN".equals(o.getStatus())) {
			throw ApiException.conflict("Đơn đã đóng");
		}
		return o;
	}

	DiningTable lockTable(long id) {
		return tables.lockById(id).orElseThrow(() -> ApiException.notFound("Không tìm thấy bàn"));
	}

	static boolean visible(CurrentUser p, Order o) {
		if (p.isStaff() && p.canAny(VIEW)) {
			return true;
		}
		return p.isCustomer() ? p.userId().equals(o.getCustomerId()) : o.getId().equals(p.orderId());
	}

}
