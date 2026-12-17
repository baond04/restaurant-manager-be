package com.restaurant.manager.service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Service;

import com.restaurant.manager.config.RestaurantProperties;
import com.restaurant.manager.config.VnpayProperties;
import com.restaurant.manager.exception.ApiException;

/**
 * Thanh toán qua cổng VNPay (phiên bản 2.1.0, sandbox khi demo).
 * 1. Khách bấm "Thanh toán VNPay": BE tạo link có chữ ký HMAC-SHA512, số tiền đúng bằng số máy chủ tính.
 * 2. Khách trả trên trang VNPay, VNPay chuyển về {publicUrl}/ban/vnpay kèm kết quả có chữ ký; FE gửi nguyên chuỗi đó lên BE.
 * 3. BE kiểm chữ ký và số tiền, đóng đơn (ghi một lần theo mã giao dịch). IPN (VNPay gọi thẳng máy chủ) dùng cùng logic khi có địa chỉ công khai.
 */
@Service
public class VnpayService {

	public record PayLink(String payUrl, long amount) {
	}

	/** Kết quả trả cho trang quay về. result: PAID, FAILED (khách hủy hoặc thẻ lỗi), NOT_ENOUGH, ALREADY_CLOSED, INVALID. */
	public record ReturnResult(String result, Long orderId, Long amount, String message, String lookupToken) {
	}

	private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

	private final VnpayProperties vnpay;
	private final RestaurantProperties restaurant;
	private final BillingService billing;

	public VnpayService(VnpayProperties vnpay, RestaurantProperties restaurant, BillingService billing) {
		this.vnpay = vnpay;
		this.restaurant = restaurant;
		this.billing = billing;
	}

	public boolean enabled() {
		return vnpay.enabled();
	}

	/** Link sang trang thanh toán VNPay cho đơn đang mở; hết hạn sau 15 phút. Mỗi lần bấm là một mã giao dịch mới. */
	public PayLink createLink(long orderId, String clientIp) {
		return createLink(orderId, clientIp, "table");
	}

	/** Link sang trang thanh toán VNPay; {@code source="staff"} quay về trang nhân viên thay vì trang bàn khách. */
	public PayLink createLink(long orderId, String clientIp, String source) {
		if (!vnpay.enabled()) {
			throw ApiException.badRequest("Chưa cấu hình VNPay (VNPAY_TMN_CODE, VNPAY_HASH_SECRET)");
		}
		long amount = billing.amountDue(orderId); // kiểm quyền xem đơn và đơn còn mở
		ZonedDateTime now = ZonedDateTime.now(VN);
		String returnPath = "staff".equalsIgnoreCase(source) ? "/staff/vnpay" : "/ban/vnpay";
		Map<String, String> p = new TreeMap<>();
		p.put("vnp_Version", "2.1.0");
		p.put("vnp_Command", "pay");
		p.put("vnp_TmnCode", vnpay.tmnCode());
		p.put("vnp_Amount", String.valueOf(amount * 100)); // VNPay tính theo đơn vị 1/100 đồng
		p.put("vnp_CurrCode", "VND");
		p.put("vnp_TxnRef", orderId + "T" + System.currentTimeMillis());
		p.put("vnp_OrderInfo", "Thanh toan don DH" + orderId);
		p.put("vnp_OrderType", "other");
		p.put("vnp_Locale", "vn");
		p.put("vnp_ReturnUrl", restaurant.publicUrl() + returnPath);
		p.put("vnp_IpAddr", clientIp == null || clientIp.isBlank() ? "127.0.0.1" : clientIp);
		p.put("vnp_CreateDate", now.format(TIME));
		p.put("vnp_ExpireDate", now.plusMinutes(15).format(TIME));
		String query = encode(p);
		return new PayLink(vnpay.payUrl() + "?" + query + "&vnp_SecureHash=" + sign(query), amount);
	}

	/** Trang quay về: kiểm chữ ký, thành công thì đóng đơn. Không cần đăng nhập (chữ ký là bằng chứng). */
	public ReturnResult handleReturn(Map<String, String> params) {
		if (!vnpay.enabled() || !verify(params)) {
			return new ReturnResult("INVALID", null, null, "Chữ ký không hợp lệ, không ghi nhận thanh toán", null);
		}
		Long orderId = orderId(params.get("vnp_TxnRef"));
		if (orderId == null) {
			return new ReturnResult("INVALID", null, null, "Mã giao dịch không hợp lệ", null);
		}
		long amount = Long.parseLong(params.getOrDefault("vnp_Amount", "0")) / 100;
		if (!"00".equals(params.get("vnp_ResponseCode")) || !"00".equals(params.get("vnp_TransactionStatus"))) {
			String msg = "24".equals(params.get("vnp_ResponseCode")) ? "Bạn đã hủy thanh toán" : "Thanh toán chưa thành công (mã " + params.get("vnp_ResponseCode") + ")";
			return new ReturnResult("FAILED", orderId, amount, msg, null);
		}
		String result = billing.settleGateway("VNPAY-" + params.get("vnp_TxnRef"), orderId, amount, "VNPAY",
				"VNPay " + params.get("vnp_TransactionNo") + " " + params.get("vnp_BankCode"));
		String msg = switch (result) {
			case "PAID" -> "Đã thanh toán";
			case "ALREADY_CLOSED" -> "Đơn đã được thanh toán trước đó";
			case "NOT_ENOUGH" -> "Số tiền đã trả không đủ (bàn đã gọi thêm món). Vui lòng báo thu ngân.";
			default -> "Không tìm thấy đơn";
		};
		return new ReturnResult(result, orderId, amount, msg, "PAID".equals(result) || "ALREADY_CLOSED".equals(result) ? billing.lookupToken(orderId) : null);
	}

	/** IPN: VNPay gọi thẳng máy chủ (cần địa chỉ công khai). Trả đúng định dạng VNPay yêu cầu để họ không gọi lại. */
	public Map<String, String> handleIpn(Map<String, String> params) {
		if (!vnpay.enabled() || !verify(params)) {
			return Map.of("RspCode", "97", "Message", "Invalid signature");
		}
		if (!"00".equals(params.get("vnp_ResponseCode"))) {
			return Map.of("RspCode", "00", "Message", "Confirm Success");
		}
		String result = handleReturn(params).result();
		return switch (result) {
			case "PAID" -> Map.of("RspCode", "00", "Message", "Confirm Success");
			case "ALREADY_CLOSED" -> Map.of("RspCode", "02", "Message", "Order already confirmed");
			case "NOT_ENOUGH" -> Map.of("RspCode", "04", "Message", "Invalid amount");
			default -> Map.of("RspCode", "01", "Message", "Order not found");
		};
	}

	/** Chữ ký VNPay: bỏ vnp_SecureHash, vnp_SecureHashType; xếp khóa theo bảng chữ cái; HMAC-SHA512 trên chuỗi đã mã hóa URL. */
	boolean verify(Map<String, String> params) {
		String got = params.get("vnp_SecureHash");
		if (got == null) {
			return false;
		}
		Map<String, String> fields = new TreeMap<>(params);
		fields.remove("vnp_SecureHash");
		fields.remove("vnp_SecureHashType");
		fields.values().removeIf(v -> v == null || v.isEmpty());
		return MessageDigest.isEqual(sign(encode(fields)).getBytes(StandardCharsets.US_ASCII), got.toLowerCase().getBytes(StandardCharsets.US_ASCII));
	}

	static String encode(Map<String, String> sorted) {
		return sorted.entrySet().stream()
				.map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.US_ASCII) + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.US_ASCII))
				.collect(Collectors.joining("&"));
	}

	String sign(String data) {
		try {
			Mac mac = Mac.getInstance("HmacSHA512");
			mac.init(new SecretKeySpec(vnpay.hashSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
			return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
		} catch (java.security.GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	private static Long orderId(String txnRef) {
		try {
			return Long.valueOf(txnRef.substring(0, txnRef.indexOf('T')));
		} catch (RuntimeException e) {
			return null;
		}
	}

}
