package com.restaurant.manager.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.restaurant.manager.dto.request.JoinRequestCreate;
import com.restaurant.manager.dto.request.OrderLineRequest;
import com.restaurant.manager.dto.response.JoinRequestRow;
import com.restaurant.manager.dto.response.JoinStatusResponse;
import com.restaurant.manager.entity.DiningTable;
import com.restaurant.manager.entity.Item;
import com.restaurant.manager.entity.JoinRequest;
import com.restaurant.manager.entity.Order;
import com.restaurant.manager.exception.ApiException;
import com.restaurant.manager.repository.DiningTableRepository;
import com.restaurant.manager.repository.ItemRepository;
import com.restaurant.manager.repository.JoinRequestRepository;
import com.restaurant.manager.repository.OrderRepository;
import com.restaurant.manager.security.CurrentUser;
import com.restaurant.manager.security.JwtService;
import com.restaurant.manager.websocket.RealtimePublisher;

/**
 * Vào bàn không cần QR: khách nhập tên bàn (kèm món chọn sẵn ở nhà), nhân viên thấy khách tại bàn thì xác nhận.
 * Xác nhận: mở bàn nếu chưa mở, gắn tài khoản khách vào đơn, đưa món vào đơn; máy của khách nhận token phiên bàn để gọi thêm món,
 * gọi nhân viên, thanh toán. Máy khách chứng minh là chủ yêu cầu bằng secret (không đoán được), không cần đăng nhập.
 */
@Service
public class JoinRequestService {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final Set<String> HANDLE = Set.of("request:handle", "table:operate");
	private static final int MAX_LINES = 30;
	private static final int MAX_PENDING_PER_TABLE = 5;

	private final JoinRequestRepository requests;
	private final DiningTableRepository tables;
	private final ItemRepository items;
	private final OrderRepository orders;
	private final OrderService orderService;
	private final Lookups lookups;
	private final JwtService jwt;
	private final RealtimePublisher realtime;

	public JoinRequestService(JoinRequestRepository requests, DiningTableRepository tables, ItemRepository items, OrderRepository orders,
			OrderService orderService, Lookups lookups, JwtService jwt, RealtimePublisher realtime) {
		this.requests = requests;
		this.tables = tables;
		this.items = items;
		this.orders = orders;
		this.orderService = orderService;
		this.lookups = lookups;
		this.jwt = jwt;
		this.realtime = realtime;
	}

	@Transactional
	public JoinStatusResponse create(JoinRequestCreate req) {
		String code = req.tableCode() == null ? "" : req.tableCode().trim();
		if (code.isEmpty()) {
			throw ApiException.badRequest("Nhập tên bàn (in trên bàn, ví dụ A3)");
		}
		DiningTable t = tables.findByCodeIgnoreCase(code).filter(x -> Boolean.TRUE.equals(x.getIsActive()))
				.orElseThrow(() -> ApiException.notFound("Không có bàn " + code + ". Tên bàn in trên bàn, ví dụ A3"));
		int guests = req.guestCount() == null ? 1 : req.guestCount();
		if (guests < 1 || guests > 50) {
			throw ApiException.badRequest("Số khách từ 1 đến 50");
		}
		List<OrderLineRequest> lines = req.lines() == null ? List.of() : req.lines();
		if (lines.size() > MAX_LINES) {
			throw ApiException.badRequest("Tối đa " + MAX_LINES + " món mỗi lần gửi");
		}
		Map<Long, Item> menu = itemsOf(lines.stream().map(OrderLineRequest::itemId).toList());
		var r = new JoinRequest();
		for (OrderLineRequest l : lines) {
			Item it = menu.get(l.itemId());
			if (it == null || it.getDeletedAt() != null) {
				throw ApiException.notFound("Món không còn trong thực đơn");
			}
			if (!Boolean.TRUE.equals(it.getIsAvailable())) {
				throw ApiException.conflict(it.getName() + " đã hết, bỏ khỏi giỏ rồi gửi lại");
			}
			int qty = l.qty() == null ? 1 : l.qty();
			if (qty < 1 || qty > 50) {
				throw ApiException.badRequest("Số lượng phải từ 1 đến 50");
			}
			var line = new JoinRequest.Line();
			line.setItemId(it.getId());
			line.setQty(qty);
			line.setNote(trim(l.note(), 100));
			r.getLines().add(line);
		}
		if (requests.countByTableIdAndStatus(t.getId(), "PENDING") >= MAX_PENDING_PER_TABLE) {
			throw ApiException.conflict("Bàn " + t.getCode() + " đang có nhiều yêu cầu chờ, vui lòng gọi nhân viên");
		}
		CurrentUser p = CurrentUser.get();
		r.setTableId(t.getId());
		r.setCustomerId(p.isCustomer() ? p.userId() : null);
		r.setGuestName(trim(req.guestName(), 100));
		r.setGuestCount(guests);
		r.setSecret(HexFormat.of().formatHex(bytes(24)));
		requests.save(r);
		realtime.publish("/topic/joins", "/topic/nav", "/topic/join/" + r.getId());
		return new JoinStatusResponse(r.getId(), r.getSecret(), r.getStatus(), t.getId(), t.getCode(), null, null, null);
	}

	/** Máy khách hỏi trạng thái; đã xác nhận và đơn còn mở thì nhận token phiên bàn. */
	@Transactional(readOnly = true)
	public JoinStatusResponse status(long id, String secret) {
		JoinRequest r = owned(id, secret);
		boolean open = r.getOrderId() != null && orders.findById(r.getOrderId()).map(o -> "OPEN".equals(o.getStatus())).orElse(false);
		String token = "APPROVED".equals(r.getStatus()) && open ? jwt.guestToken(r.getOrderId(), r.getTableId()) : null;
		return new JoinStatusResponse(r.getId(), null, r.getStatus(), r.getTableId(), code(r.getTableId()), r.getReason(), token, r.getOrderId());
	}

	@Transactional
	public JoinStatusResponse cancel(long id, String secret) {
		JoinRequest r = owned(id, secret);
		if (!"PENDING".equals(r.getStatus())) {
			throw ApiException.conflict("Yêu cầu đã được xử lý");
		}
		r.setStatus("CANCELLED");
		r.setHandledAt(Instant.now());
		realtime.publish("/topic/joins", "/topic/nav", "/topic/join/" + r.getId());
		return new JoinStatusResponse(r.getId(), null, r.getStatus(), r.getTableId(), code(r.getTableId()), null, null, null);
	}

	@Transactional(readOnly = true)
	public List<JoinRequestRow> pending() {
		CurrentUser.get().requireAny(HANDLE);
		return toRows(requests.findByStatusOrderByCreatedAtAsc("PENDING"));
	}

	@Transactional(readOnly = true)
	public List<JoinRequestRow> history() {
		CurrentUser.get().requireAny(HANDLE);
		return toRows(requests.findTop50ByStatusNotOrderByHandledAtDescCreatedAtDesc("PENDING"));
	}

	private List<JoinRequestRow> toRows(List<JoinRequest> list) {
		Map<Long, String> names = lookups.userNames(list.stream().map(JoinRequest::getCustomerId).toList());
		Map<Long, String> codes = tables.findAllById(list.stream().map(JoinRequest::getTableId).distinct().toList()).stream()
				.collect(Collectors.toMap(DiningTable::getId, DiningTable::getCode));
		Map<Long, Item> menu = itemsOf(list.stream().flatMap(r -> r.getLines().stream()).map(JoinRequest.Line::getItemId).toList());
		return list.stream().map(r -> {
			List<JoinRequestRow.Line> lines = r.getLines().stream().map(l -> {
				Item it = menu.get(l.getItemId());
				return new JoinRequestRow.Line(l.getItemId(), it == null ? "?" : it.getName(), l.getQty(), l.getNote(), it == null ? 0 : it.getPrice());
			}).toList();
			long total = lines.stream().mapToLong(l -> l.qty() * l.price()).sum();
			boolean open = orders.findFirstByTableIdAndStatus(r.getTableId(), "OPEN").isPresent();
			return new JoinRequestRow(r.getId(), r.getTableId(), codes.get(r.getTableId()), open, r.getCustomerId(), names.get(r.getCustomerId()),
					r.getGuestName(), r.getGuestCount(), lines, total, r.getCreatedAt(),
					r.getStatus(), r.getHandledBy(), r.getHandledAt(), r.getReason());
		}).toList();
	}

	/** Mở bàn nếu chưa mở (bàn đang có khách thì vào đơn hiện có), gắn tài khoản khách, đưa món chọn sẵn vào đơn. */
	@Transactional
	public JoinStatusResponse approve(long id, Integer guestCount) {
		CurrentUser p = CurrentUser.get();
		p.require("table:operate");
		if (guestCount != null && (guestCount < 1 || guestCount > 60)) {
			throw ApiException.badRequest("Số khách từ 1 đến 60");
		}
		JoinRequest r = lockPending(id);
		if (guestCount != null) {
			r.setGuestCount(guestCount); // khách không nhập số khách; nhân viên đếm khi đến bàn xác nhận
		}
		long orderId = orders.findFirstByTableIdAndStatus(r.getTableId(), "OPEN").map(Order::getId)
				.orElseGet(() -> orderService.open(r.getTableId(), r.getGuestCount(), null, r.getCustomerId(), null).id());
		if (r.getCustomerId() != null) {
			orders.findById(orderId).filter(o -> o.getCustomerId() == null).ifPresent(o -> o.setCustomerId(r.getCustomerId()));
		}
		if (!r.getLines().isEmpty()) {
			orderService.addItems(orderId, null, null,
					r.getLines().stream().map(l -> new OrderLineRequest(l.getItemId(), l.getQty(), l.getNote(), "MENU")).toList(), "MENU");
		}
		r.setStatus("APPROVED");
		r.setOrderId(orderId);
		handled(r, p);
		realtime.publish("/topic/joins", "/topic/nav", "/topic/join/" + r.getId(), "/topic/tables", "/topic/orders", "/topic/kitchen",
				"/topic/order/" + orderId, r.getCustomerId() != null ? "/topic/customer/" + r.getCustomerId() : null);
		return new JoinStatusResponse(r.getId(), null, r.getStatus(), r.getTableId(), code(r.getTableId()), null, null, orderId);
	}

	@Transactional
	public JoinStatusResponse reject(long id, String reason) {
		CurrentUser p = CurrentUser.get();
		p.requireAny(HANDLE);
		JoinRequest r = lockPending(id);
		r.setStatus("REJECTED");
		r.setReason(reason == null || reason.isBlank() ? "Nhân viên chưa xác nhận được khách tại bàn này" : trim(reason, 255));
		handled(r, p);
		realtime.publish("/topic/joins", "/topic/nav", "/topic/join/" + r.getId());
		return new JoinStatusResponse(r.getId(), null, r.getStatus(), r.getTableId(), code(r.getTableId()), r.getReason(), null, null);
	}

	private JoinRequest lockPending(long id) {
		JoinRequest r = requests.lockById(id).orElseThrow(() -> ApiException.notFound("Không tìm thấy yêu cầu"));
		if (!"PENDING".equals(r.getStatus())) {
			throw ApiException.conflict("Yêu cầu đã được xử lý");
		}
		return r;
	}

	/** Sai secret trả 404 như không tồn tại: không lộ có yêu cầu số id hay không. */
	private JoinRequest owned(long id, String secret) {
		JoinRequest r = requests.findById(id).orElseThrow(() -> ApiException.notFound("Không tìm thấy yêu cầu"));
		if (secret == null || !MessageDigest.isEqual(secret.getBytes(StandardCharsets.UTF_8), r.getSecret().getBytes(StandardCharsets.UTF_8))) {
			throw ApiException.notFound("Không tìm thấy yêu cầu");
		}
		return r;
	}

	private void handled(JoinRequest r, CurrentUser p) {
		r.setHandledBy(p.userId());
		r.setHandledAt(Instant.now());
	}

	private String code(Long tableId) {
		return tables.findById(tableId).map(DiningTable::getCode).orElse(null);
	}

	private Map<Long, Item> itemsOf(List<Long> ids) {
		return items.findAllById(ids.stream().filter(x -> x != null).distinct().toList()).stream()
				.collect(Collectors.toMap(Item::getId, Function.identity()));
	}

	private static String trim(String s, int max) {
		if (s == null || s.isBlank()) {
			return null;
		}
		String t = s.strip();
		return t.length() > max ? t.substring(0, max) : t;
	}

	private static byte[] bytes(int n) {
		byte[] b = new byte[n];
		RANDOM.nextBytes(b);
		return b;
	}

}
