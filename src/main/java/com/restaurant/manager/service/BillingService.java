package com.restaurant.manager.service;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriUtils;

import com.restaurant.manager.config.RestaurantProperties;
import com.restaurant.manager.dto.request.BillQuery;
import com.restaurant.manager.dto.request.TransferRequest;
import com.restaurant.manager.dto.response.BillResponse;
import com.restaurant.manager.dto.response.BillRowResponse;
import com.restaurant.manager.dto.response.BillStatsResponse;
import com.restaurant.manager.dto.response.CursorPage;
import com.restaurant.manager.dto.response.InvoiceResponse;
import com.restaurant.manager.dto.response.PaymentQrResponse;
import com.restaurant.manager.dto.response.PointLedgerResponse;
import com.restaurant.manager.dto.response.TransferResultResponse;
import com.restaurant.manager.entity.Area;
import com.restaurant.manager.entity.Bill;
import com.restaurant.manager.entity.Item;
import com.restaurant.manager.entity.Order;
import com.restaurant.manager.entity.User;
import com.restaurant.manager.entity.Voucher;
import com.restaurant.manager.exception.ApiException;
import com.restaurant.manager.repository.AreaRepository;
import com.restaurant.manager.repository.BillRepository;
import com.restaurant.manager.repository.DiningTableRepository;
import com.restaurant.manager.repository.ItemRepository;
import com.restaurant.manager.repository.KeysetQuery;
import com.restaurant.manager.repository.OrderItemRepository;
import com.restaurant.manager.repository.OrderRepository;
import com.restaurant.manager.repository.ServiceRequestRepository;
import com.restaurant.manager.repository.UserRepository;
import com.restaurant.manager.repository.VoucherRepository;
import com.restaurant.manager.security.CurrentUser;

/**
 * Thanh toán một lần sau khi ăn. Số tiền luôn tính lại ở máy chủ bằng BillCalculator, không tin số client gửi.
 * Hai đường thu tiền: thu ngân bấm thu (tiền mặt, thẻ, chuyển khoản), hoặc webhook ngân hàng báo tiền vào với nội dung "DH{mã đơn}".
 * Thanh toán xong thì hóa đơn tự sinh: số HD-YYYYMMDD-NNNN, mã tra cứu; khách xem lại trong lịch sử đơn ở trang tài khoản.
 */
@Service
public class BillingService {

	private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
	private static final Pattern TRANSFER_CODE = Pattern.compile("DH(\\d+)", Pattern.CASE_INSENSITIVE);
	private static final SecureRandom RANDOM = new SecureRandom();

	private final BillRepository bills;
	private final OrderRepository orders;
	private final OrderItemRepository lines;
	private final DiningTableRepository tables;
	private final AreaRepository areas;
	private final VoucherRepository vouchers;
	private final UserRepository users;
	private final ItemRepository items;
	private final ServiceRequestRepository requests;
	private final OrderService orderService;
	private final JdbcTemplate jdbc;
	private final RestaurantProperties restaurant;
	private final Lookups lookups;
	private final SettingsService settings;
	private final AuditService audit;

	public BillingService(BillRepository bills, OrderRepository orders, OrderItemRepository lines, DiningTableRepository tables, AreaRepository areas,
			VoucherRepository vouchers, UserRepository users, ItemRepository items, ServiceRequestRepository requests, OrderService orderService,
			JdbcTemplate jdbc, RestaurantProperties restaurant, Lookups lookups, SettingsService settings, AuditService audit) {
		this.bills = bills;
		this.orders = orders;
		this.lines = lines;
		this.tables = tables;
		this.areas = areas;
		this.vouchers = vouchers;
		this.users = users;
		this.items = items;
		this.requests = requests;
		this.orderService = orderService;
		this.jdbc = jdbc;
		this.restaurant = restaurant;
		this.lookups = lookups;
		this.settings = settings;
		this.audit = audit;
	}

	/** Hóa đơn mới nhất trước, phân trang theo con trỏ. Nhân viên thấy mọi hóa đơn; khách có tài khoản thấy của mình; khách tại bàn thấy của bàn mình. */
	@Transactional(readOnly = true)
	public CursorPage<BillRowResponse> page(BillQuery f, String cursor, Integer limit) {
		var s = filter(f).fetch(jdbc, cursor, limit);
		return new CursorPage<>(rows(s.inOrder(bills.findAllById(s.ids()), Bill::getId)), s.nextCursor());
	}

	/** Dòng hiển thị kèm mã bàn, tên thu ngân, tên khách, mã voucher (tra theo lô). */
	List<BillRowResponse> rows(List<Bill> list) {
		var orderById = lookups.orders(list.stream().map(Bill::getOrderId).toList());
		var tableCode = lookups.tableCodes(orderById.values());
		var names = lookups.userNames(java.util.stream.Stream.concat(list.stream().map(Bill::getCashierId),
				orderById.values().stream().map(Order::getCustomerId)).toList());
		var voucherCode = lookups.voucherCodes(list.stream().map(Bill::getVoucherId).toList());
		return list.stream().map(b -> BillRowResponse.of(b, tableCode.get(b.getOrderId()), names.get(b.getCashierId()),
				names.get(orderById.get(b.getOrderId()).getCustomerId()), voucherCode.get(b.getVoucherId()))).toList();
	}

	/** Số hóa đơn và doanh thu theo cùng bộ lọc với danh sách (tính ở máy chủ, không cần tải hết hóa đơn). */
	@Transactional(readOnly = true)
	public BillStatsResponse stats(BillQuery f) {
		String paid = "coalesce(sum(b.total) filter (where b.status = 'PAID'";
		return filter(f).aggregate(jdbc, "count(*), count(*) filter (where b.status = 'PAID'), " + paid + "), 0), " + paid + " and b.method = 'CASH'), 0), "
				+ paid + " and b.method = 'BANK_TRANSFER'), 0), " + paid + " and b.method = 'CARD'), 0), " + paid + " and b.method = 'VNPAY'), 0), count(*) filter (where b.status = 'VOID'), "
				+ "coalesce(sum(b.total) filter (where b.status = 'VOID'), 0)",
				(rs, i) -> new BillStatsResponse(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getLong(6), rs.getLong(7), rs.getLong(8), rs.getLong(9)));
	}

	/** Bộ lọc kèm phạm vi theo người gọi: khách chỉ lọc được trong hóa đơn của mình, dù gửi customerId, orderId nào. */
	private KeysetQuery filter(BillQuery f) {
		CurrentUser p = CurrentUser.get();
		Long customerId = f.customerId();
		Long orderId = f.orderId();
		if (!(p.isStaff() && p.canAny(Set.of("bill:view", "report:view", "dashboard:view", "customer:view")))) {
			if (p.isCustomer()) {
				customerId = p.userId();
			} else if (p.isGuest()) {
				orderId = p.orderId();
			} else {
				throw ApiException.forbidden();
			}
		}
		return new KeysetQuery("bills b join orders o on o.id = b.order_id left join dining_tables t on t.id = o.table_id", "b.paid_at", "b.id", true)
				.and("b.paid_at >= ?", f.from()).and("b.paid_at < ?", f.to()).and("b.status = ?", f.status()).and("b.method = ?", f.method())
				.and("b.cashier_id = ?", f.cashierId()).and("o.customer_id = ?", customerId).and("b.order_id = ?", orderId)
				.search(f.q(), "b.bill_no", "t.code");
	}

	/** Tạm tính, không lưu; khách tại bàn xem được tạm tính của bàn mình. */
	@Transactional(readOnly = true)
	public BillCalculator.Result preview(long orderId, Long voucherId, int pointsUsed) {
		return compute(visibleOrder(orderId), voucherId == null ? null : Repos.find(vouchers, voucherId), pointsUsed);
	}

	/** Thu ngân thu tiền. customerPhone: gắn khách có tài khoản vào đơn ngay lúc thanh toán để tích điểm. */
	@Transactional
	public BillResponse pay(long orderId, Long voucherId, int pointsUsed, String method, String customerPhone) {
		CurrentUser p = CurrentUser.get();
		p.require("bill:pay");
		if ((voucherId != null || pointsUsed > 0) && !p.can("bill:discount")) {
			throw ApiException.forbidden();
		}
		ApiException.requireOneOf(method, "Phương thức thanh toán không hợp lệ", "CASH", "BANK_TRANSFER", "CARD");
		Order o = orderService.openOrder(orderId);
		if (o.getCustomerId() == null && customerPhone != null && !customerPhone.isBlank()) {
			o.setCustomerId(orderService.customerIdByPhone(customerPhone));
		}
		Voucher v = voucherId == null ? null : vouchers.lockById(voucherId).orElseThrow(() -> ApiException.notFound("Không tìm thấy voucher"));
		return BillResponse.of(settle(o, v, pointsUsed, method, p.userId()));
	}

	/** Đóng đơn và sinh hóa đơn; dùng chung cho thu ngân và webhook chuyển khoản. Đơn đã khóa dòng trước khi gọi. */
	private Bill settle(Order o, Voucher v, int pointsUsed, String method, Long cashierId) {
		User customer = o.getCustomerId() == null ? null : users.lockById(o.getCustomerId()).orElseThrow();
		if (pointsUsed < 0 || pointsUsed > (customer == null ? 0 : customer.getPoints())) {
			throw ApiException.badRequest("Khách không đủ điểm");
		}
		var r = compute(o, v, pointsUsed);
		if (r.subtotal() == 0) {
			throw ApiException.badRequest("Đơn chưa có món, hãy hủy đơn thay vì thanh toán");
		}
		if (v != null && r.discount() == 0) {
			throw ApiException.badRequest("Voucher không áp dụng được cho hóa đơn này");
		}
		var b = new Bill();
		b.setOrderId(o.getId());
		b.setVoucherId(v == null ? null : v.getId());
		b.setSubtotal(r.subtotal());
		b.setServiceFee(r.serviceFee());
		b.setMinSpendTopUp(r.minSpendTopUp());
		b.setDiscount(r.discount());
		b.setPointsAmount(r.pointsAmount());
		b.setTax(r.tax());
		b.setTotal(r.total());
		b.setPointsUsed(pointsUsed);
		b.setPointsEarned(customer == null ? 0 : r.pointsEarned());
		b.setMethod(method);
		b.setCashierId(cashierId);
		b.setPaidAt(Instant.now());
		b.setBillNo(nextBillNo(b.getPaidAt()));
		b.setLookupToken(randomHex(16));
		if (v != null) {
			v.setUsedCount(v.getUsedCount() + 1);
		}
		o.setStatus("COMPLETED"); // đơn đóng: token khách tại bàn không gọi thêm món được nữa
		o.setClosedAt(Instant.now());
		// Thanh toán xong (thu ngân thu, VNPay hoặc ngân hàng báo) là đóng bàn: bàn trống ngay, phiên của khách tại bàn hết hiệu lực theo đơn
		if (o.getTableId() != null) {
			orderService.lockTable(o.getTableId()).setStatus("AVAILABLE");
		}
		requests.closeByOrder(o.getId());
		b = bills.save(b);
		if (customer != null) {
			customer.setPoints(customer.getPoints() - pointsUsed + b.getPointsEarned());
			ledger(customer.getId(), b.getId(), -pointsUsed, "REDEEM");
			ledger(customer.getId(), b.getId(), b.getPointsEarned(), "EARN");
		}
		return b;
	}

	/** Hủy hóa đơn: hoàn điểm khách đã dùng, thu lại điểm đã cộng (không để âm), trả lượt voucher, ghi lý do. */
	@Transactional
	public BillResponse voidBill(long billId, String reason) {
		CurrentUser.get().require("bill:void"); // chỉ quản lý: chống thất thoát
		if (reason == null || reason.isBlank()) {
			throw ApiException.badRequest("Nhập lý do hủy hóa đơn");
		}
		Bill b = bills.lockById(billId).orElseThrow(() -> ApiException.notFound("Không tìm thấy hóa đơn"));
		if (!"PAID".equals(b.getStatus())) {
			throw ApiException.conflict("Chỉ hủy được hóa đơn đã thanh toán");
		}
		Order o = Repos.find(orders, b.getOrderId());
		if (o.getCustomerId() != null) {
			User c = users.lockById(o.getCustomerId()).orElseThrow();
			int takeBack = Math.min(b.getPointsEarned(), c.getPoints() + b.getPointsUsed());
			c.setPoints(c.getPoints() + b.getPointsUsed() - takeBack);
			ledger(c.getId(), b.getId(), b.getPointsUsed(), "VOID_REDEEM");
			ledger(c.getId(), b.getId(), -takeBack, "VOID_EARN");
		}
		if (b.getVoucherId() != null) {
			vouchers.lockById(b.getVoucherId()).ifPresent(v -> v.setUsedCount(Math.max(0, v.getUsedCount() - 1)));
		}
		b.setStatus("VOID");
		b.setVoidReason(reason.trim());
		b.setVoidedAt(Instant.now());
		audit.log("VOID", "bill", b.getBillNo(), "Hủy hóa đơn " + b.getBillNo() + " (" + b.getTotal() + "đ): " + reason.trim());
		return BillResponse.of(b);
	}

	// ---------- Chuyển khoản VietQR ----------

	/** Mã VietQR theo số tiền tạm tính và nội dung DH{mã đơn}; khách tại bàn và thu ngân đều xem được. */
	@Transactional(readOnly = true)
	public PaymentQrResponse paymentQr(long orderId) {
		Order o = visibleOrder(orderId);
		if (!"OPEN".equals(o.getStatus())) {
			throw ApiException.conflict("Đơn đã thanh toán");
		}
		long amount = compute(o, null, 0).total();
		String content = "DH" + orderId;
		var info = settings.info();
		String url = "https://img.vietqr.io/image/" + info.bankId() + "-" + info.bankAccount() + "-compact2.png?amount=" + amount
				+ "&addInfo=" + content + "&accountName=" + UriUtils.encodeQueryParam(info.accountName(), "UTF-8");
		return new PaymentQrResponse(orderId, amount, content, info.bankId(), info.bankAccount(), info.accountName(), url,
				restaurant.simulatePayment());
	}

	/**
	 * Ngân hàng báo có tiền vào. Gọi lại nhiều lần chỉ ghi nhận một lần (provider_tx_id unique). Tiền đủ thì đóng đơn bằng chuyển khoản;
	 * thiếu hoặc không tìm thấy đơn thì chỉ ghi lại để thu ngân đối soát. Luôn trả 200 để bên gửi không gửi lại mãi.
	 */
	@Transactional
	public TransferResultResponse onTransfer(String apiKey, TransferRequest t) {
		if (restaurant.webhookKey() == null || restaurant.webhookKey().isBlank() || !("Apikey " + restaurant.webhookKey()).equals(apiKey)) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "Sai khóa webhook");
		}
		return record(t);
	}

	/** Demo: thu ngân (hoặc khách khi bật app.restaurant.simulate-payment) giả lập ngân hàng báo đã nhận đủ tiền. */
	@Transactional
	public TransferResultResponse simulateTransfer(long orderId) {
		CurrentUser p = CurrentUser.get();
		Order o = Repos.find(orders, orderId);
		boolean allowed = p.can("bill:pay") || restaurant.simulatePayment() && OrderService.visible(p, o);
		if (!allowed) {
			throw ApiException.forbidden();
		}
		long amount = compute(o, null, 0).total();
		return record(new TransferRequest("SIM-" + orderId + "-" + System.currentTimeMillis(), "in", amount, "DH" + orderId + " chuyen tien an uong"));
	}

	/** Số tiền khách phải trả cho đơn đang mở (đã gồm phụ thu, VAT; không voucher, điểm). Khách tại bàn chỉ hỏi được đơn của mình. */
	@Transactional(readOnly = true)
	public long amountDue(long orderId) {
		Order o = visibleOrder(orderId);
		if (!"OPEN".equals(o.getStatus())) {
			throw ApiException.conflict("Đơn đã thanh toán");
		}
		return compute(o, null, 0).total();
	}

	/**
	 * Cổng thanh toán (VNPay) báo đã thu tiền. Ghi một lần theo mã giao dịch (trang quay về và IPN cùng gọi được);
	 * gọi lại thì trả kết quả đã ghi. Đủ tiền thì đóng đơn, sinh hóa đơn với phương thức method.
	 */
	@Transactional
	public String settleGateway(String txId, long orderId, long amount, String method, String content) {
		int fresh = jdbc.update("insert into payment_events (provider_tx_id, amount, content, result) values (?, ?, ?, 'NO_ORDER') on conflict do nothing",
				txId, amount, content);
		if (fresh == 0) {
			return jdbc.queryForObject("select result from payment_events where provider_tx_id = ?", String.class, txId);
		}
		Order o = orders.lockById(orderId).orElse(null);
		String result = "NO_ORDER";
		Long billId = null;
		if (o != null) {
			if (!"OPEN".equals(o.getStatus())) {
				result = "ALREADY_CLOSED";
			} else if (amount < compute(o, null, 0).total()) {
				result = "NOT_ENOUGH"; // khách gọi thêm món sau khi tạo link: số tiền cũ không đủ, thu ngân đối soát
			} else {
				billId = settle(o, null, 0, method, null).getId();
				result = "PAID";
			}
		}
		jdbc.update("update payment_events set order_id = ?, bill_id = ?, result = ? where provider_tx_id = ?", o == null ? null : orderId, billId, result, txId);
		return result;
	}

	/** Mã tra cứu hóa đơn của đơn (để trang quay về từ VNPay mở hóa đơn); null nếu chưa có. */
	@Transactional(readOnly = true)
	public String lookupToken(long orderId) {
		return jdbc.query("select lookup_token from bills where order_id = ? and status = 'PAID' order by id desc limit 1", (rs, i) -> rs.getString(1), orderId)
				.stream().findFirst().orElse(null);
	}

	private TransferResultResponse record(TransferRequest t) {
		if (t.id() == null || t.transferAmount() == null || !"in".equalsIgnoreCase(t.transferType())) {
			return TransferResultResponse.of("IGNORED");
		}
		int fresh = jdbc.update("insert into payment_events (provider_tx_id, amount, content, result) values (?, ?, ?, 'NO_ORDER') on conflict do nothing",
				t.id(), t.transferAmount(), t.content());
		if (fresh == 0) {
			return TransferResultResponse.of("DUPLICATE");
		}
		var m = TRANSFER_CODE.matcher(t.content() == null ? "" : t.content());
		String result = "NO_ORDER";
		Long orderId = null;
		Long billId = null;
		if (m.find()) {
			Order o = orders.lockById(Long.valueOf(m.group(1))).orElse(null);
			if (o != null) {
				orderId = o.getId();
				if (!"OPEN".equals(o.getStatus())) {
					result = "ALREADY_CLOSED";
				} else if (t.transferAmount() < compute(o, null, 0).total()) {
					result = "NOT_ENOUGH";
				} else {
					billId = settle(o, null, 0, "BANK_TRANSFER", null).getId();
					result = "PAID";
				}
			}
		}
		jdbc.update("update payment_events set order_id = ?, bill_id = ?, result = ? where provider_tx_id = ?", orderId, billId, result, t.id());
		return TransferResultResponse.of(result);
	}

	// ---------- Hóa đơn ----------

	/** Hóa đơn chi tiết: nhân viên có quyền xem hóa đơn, hoặc chủ đơn (khách có tài khoản, khách tại bàn). */
	@Transactional(readOnly = true)
	public InvoiceResponse invoice(long billId) {
		Bill b = Repos.find(bills, billId);
		CurrentUser p = CurrentUser.get();
		boolean staff = p.isStaff() && p.canAny(Set.of("bill:view", "report:view"));
		if (!staff && !OrderService.visible(p, Repos.find(orders, b.getOrderId()))) {
			throw ApiException.forbidden();
		}
		return build(b);
	}

	/** Tra cứu bằng mã in trên hóa đơn (mã ngẫu nhiên 128 bit), không cần đăng nhập. */
	@Transactional(readOnly = true)
	public InvoiceResponse invoiceByToken(String token) {
		return build(bills.findByLookupToken(token == null ? "" : token).orElseThrow(() -> ApiException.notFound("Không tìm thấy hóa đơn")));
	}

	private InvoiceResponse build(Bill b) {
		Order o = Repos.find(orders, b.getOrderId());
		var table = o.getTableId() == null ? null : tables.findById(o.getTableId()).orElse(null);
		Area area = table == null ? null : areas.findById(table.getAreaId()).orElse(null);
		var rows = lines.findByOrderId(o.getId()).stream().filter(l -> !"CANCELLED".equals(l.getStatus())).toList();
		Map<Long, String> itemNames = items.findAllById(rows.stream().map(l -> l.getItemId()).distinct().toList()).stream()
				.collect(Collectors.toMap(Item::getId, Item::getName));
		var out = rows.stream()
				.map(l -> new InvoiceResponse.Line(itemNames.get(l.getItemId()), l.getQty(), l.getUnitPrice(), l.getQty() * l.getUnitPrice())).toList();
		String cashier = b.getCashierId() == null ? "Chuyển khoản tự động" : users.findById(b.getCashierId()).map(User::getFullName).orElse("");
		String customer = o.getCustomerId() == null ? null : users.findById(o.getCustomerId()).map(User::getFullName).orElse(null);
		var info = settings.info();
		return new InvoiceResponse(b.getId(), b.getBillNo(), b.getLookupToken(), b.getStatus(), b.getVoidReason(), info.name(), info.address(),
				info.phone(), info.taxCode(), table == null ? "Mang đi" : table.getCode(), area == null ? null : area.getName(),
				o.getGuestCount(), o.getOpenedAt(), b.getPaidAt(), cashier, customer, out, b.getSubtotal(), b.getServiceFee(), b.getMinSpendTopUp(),
				b.getDiscount(), b.getPointsAmount(), b.getPointsUsed(), b.getPointsEarned(), b.getTax(), b.getTotal(), b.getMethod());
	}

	// ---------- Phụ trợ ----------

	/** Số hóa đơn đánh lại theo ngày (giờ Việt Nam); upsert một dòng đếm nên hai thu ngân cùng lúc không trùng số. */
	private String nextBillNo(Instant paidAt) {
		LocalDate day = paidAt.atZone(VN).toLocalDate();
		Integer n = jdbc.queryForObject("insert into bill_counters (day, n) values (?, 1) on conflict (day) do update set n = bill_counters.n + 1 returning n",
				Integer.class, day);
		return "HD-" + day.format(DateTimeFormatter.BASIC_ISO_DATE) + "-" + String.format("%04d", n);
	}

	private void ledger(long customerId, long billId, int delta, String reason) {
		if (delta != 0) {
			jdbc.update("insert into point_ledger (customer_id, bill_id, delta, reason) values (?, ?, ?, ?)", customerId, billId, delta, reason);
		}
	}

	/** Lịch sử điểm của khách đang đăng nhập. */
	@Transactional(readOnly = true)
	public List<PointLedgerResponse> myPoints() {
		CurrentUser p = CurrentUser.get();
		if (!p.isCustomer()) {
			throw ApiException.forbidden();
		}
		return jdbc.query("""
				select l.bill_id, b.bill_no, l.delta, l.reason, l.created_at from point_ledger l left join bills b on b.id = l.bill_id
				where l.customer_id = ? order by l.created_at desc, l.id desc""",
				(rs, i) -> new PointLedgerResponse(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getTimestamp(5).toInstant()), p.userId());
	}

	private BillCalculator.Result compute(Order o, Voucher v, int pointsUsed) {
		Area area = o.getTableId() == null ? null : tables.findById(o.getTableId()).flatMap(t -> areas.findById(t.getAreaId())).orElse(null);
		BigDecimal fee = area == null ? BigDecimal.ZERO : area.getServiceFeePercent();
		long minSpend = area == null ? 0 : area.getMinSpend();
		return BillCalculator.calc(lines.findByOrderId(o.getId()), fee, minSpend, v, pointsUsed, Instant.now());
	}

	/** Đơn mà người đang gọi được xem (nhân viên, khách chủ đơn, khách tại bàn); không thì 403. */
	private Order visibleOrder(long orderId) {
		Order o = Repos.find(orders, orderId);
		if (!OrderService.visible(CurrentUser.get(), o)) {
			throw ApiException.forbidden();
		}
		return o;
	}

	private static String randomHex(int bytes) {
		byte[] b = new byte[bytes];
		RANDOM.nextBytes(b);
		return HexFormat.of().formatHex(b);
	}

}
