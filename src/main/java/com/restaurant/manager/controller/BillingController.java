package com.restaurant.manager.controller;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.restaurant.manager.dto.request.BillQuery;
import com.restaurant.manager.dto.request.PayRequest;
import com.restaurant.manager.dto.request.ReasonRequest;
import com.restaurant.manager.dto.request.TransferRequest;
import com.restaurant.manager.dto.response.BillResponse;
import com.restaurant.manager.dto.response.BillRowResponse;
import com.restaurant.manager.dto.response.BillStatsResponse;
import com.restaurant.manager.dto.response.CursorPage;
import com.restaurant.manager.dto.response.InvoiceResponse;
import com.restaurant.manager.dto.response.PaymentQrResponse;
import com.restaurant.manager.dto.response.PointLedgerResponse;
import com.restaurant.manager.dto.response.TransferResultResponse;
import com.restaurant.manager.service.BillCalculator;
import com.restaurant.manager.service.BillingService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Thanh toán")
@RestController
@RequestMapping("/api/v1")
public class BillingController {

	private final BillingService billing;

	public BillingController(BillingService billing) {
		this.billing = billing;
	}

	@Operation(summary = "Hóa đơn mới nhất trước, phân trang theo con trỏ (gửi lại nextCursor để lấy trang sau)")
	@GetMapping("/bills")
	public CursorPage<BillRowResponse> bills(BillQuery query, @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return billing.page(query, cursor, limit);
	}

	@Operation(summary = "Số hóa đơn và doanh thu theo cùng bộ lọc với danh sách")
	@GetMapping("/bills/stats")
	public BillStatsResponse billStats(BillQuery query) {
		return billing.stats(query);
	}

	@Operation(summary = "Tạm tính hóa đơn (không lưu)")
	@GetMapping("/orders/{id}/bill-preview")
	public BillCalculator.Result preview(@PathVariable long id, @RequestParam(required = false) Long voucherId,
			@RequestParam(defaultValue = "0") int pointsUsed) {
		return billing.preview(id, voucherId, pointsUsed);
	}

	@Operation(summary = "Thu tiền: tính lại hóa đơn ở máy chủ, đóng đơn, cộng trừ điểm")
	@PostMapping("/orders/{id}/pay")
	public BillResponse pay(@PathVariable long id, @RequestBody PayRequest req) {
		return billing.pay(id, req.voucherId(), req.pointsUsed() == null ? 0 : req.pointsUsed(), req.method(), req.customerPhone());
	}

	@Operation(summary = "Hủy hóa đơn đã thanh toán (chỉ quản lý): hoàn điểm, trả lượt voucher, ghi lý do")
	@PostMapping("/bills/{id}/void")
	public BillResponse voidBill(@PathVariable long id, @RequestBody(required = false) ReasonRequest body) {
		return billing.voidBill(id, body == null ? null : body.reason());
	}

	@Operation(summary = "Hóa đơn chi tiết (tên món, bàn, thu ngân) để xem, in 80 mm, lưu PDF")
	@GetMapping("/bills/{id}/invoice")
	public InvoiceResponse invoice(@PathVariable long id) {
		return billing.invoice(id);
	}

	@Operation(summary = "Tra cứu hóa đơn bằng mã in trên hóa đơn (không cần đăng nhập)")
	@GetMapping("/invoices/{token}")
	public InvoiceResponse invoiceByToken(@PathVariable String token) {
		return billing.invoiceByToken(token);
	}

	@Operation(summary = "Mã VietQR theo số tiền tạm tính, nội dung DH{mã đơn}")
	@GetMapping("/orders/{id}/payment-qr")
	public PaymentQrResponse paymentQr(@PathVariable long id) {
		return billing.paymentQr(id);
	}

	@Operation(summary = "Webhook ngân hàng (định dạng SePay): tiền vào đủ thì tự đóng đơn và sinh hóa đơn")
	@PostMapping("/payments/webhook")
	public TransferResultResponse webhook(@RequestHeader(name = "Authorization", required = false) String auth, @RequestBody TransferRequest t) {
		return billing.onTransfer(auth, t);
	}

	@Operation(summary = "Demo: giả lập ngân hàng báo đã nhận đủ tiền chuyển khoản cho đơn")
	@PostMapping("/orders/{id}/simulate-transfer")
	public TransferResultResponse simulate(@PathVariable long id) {
		return billing.simulateTransfer(id);
	}

	@Operation(summary = "Lịch sử cộng, trừ điểm của khách đang đăng nhập")
	@GetMapping("/me/points")
	public List<PointLedgerResponse> myPoints() {
		return billing.myPoints();
	}

}
