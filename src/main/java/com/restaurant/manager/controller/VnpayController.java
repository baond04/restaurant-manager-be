package com.restaurant.manager.controller;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.restaurant.manager.service.VnpayService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;

@Tag(name = "Thanh toán VNPay")
@RestController
@RequestMapping("/api/v1")
public class VnpayController {

	private final VnpayService vnpay;

	public VnpayController(VnpayService vnpay) {
		this.vnpay = vnpay;
	}

	@Operation(summary = "VNPay đã cấu hình chưa (FE ẩn nút khi chưa có mã)")
	@GetMapping("/payments/vnpay/status")
	public Map<String, Boolean> status() {
		return Map.of("enabled", vnpay.enabled());
	}

	@Operation(summary = "Tạo link sang trang thanh toán VNPay cho đơn đang mở (khách tại bàn hoặc thu ngân)")
	@PostMapping("/orders/{id}/vnpay")
	public VnpayService.PayLink create(@PathVariable long id,
			@org.springframework.web.bind.annotation.RequestParam(defaultValue = "table") String source,
			HttpServletRequest http) {
		String fwd = http.getHeader("X-Forwarded-For");
		return vnpay.createLink(id, fwd != null && !fwd.isBlank() ? fwd.split(",")[0].trim() : http.getRemoteAddr(), source);
	}

	@Operation(summary = "Trang quay về từ VNPay gửi nguyên tham số vnp_* lên để kiểm chữ ký và đóng đơn")
	@GetMapping("/payments/vnpay/return")
	public VnpayService.ReturnResult handleReturn(@RequestParam Map<String, String> params) {
		return vnpay.handleReturn(params);
	}

	@Operation(summary = "IPN: VNPay gọi thẳng máy chủ khi có địa chỉ công khai")
	@GetMapping("/payments/vnpay/ipn")
	public Map<String, String> ipn(@RequestParam Map<String, String> params) {
		return vnpay.handleIpn(params);
	}

}
