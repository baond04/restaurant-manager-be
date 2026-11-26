package com.restaurant.manager.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Cổng VNPay (app.vnpay.*). tmnCode, hashSecret lấy trong email VNPay gửi khi đăng ký sandbox; để trống thì tắt nút VNPay.
 * payUrl: sandbox https://sandbox.vnpayment.vn/paymentv2/vpcpay.html, chạy thật đổi sang địa chỉ VNPay cấp.
 */
@ConfigurationProperties("app.vnpay")
public record VnpayProperties(String tmnCode, String hashSecret, String payUrl) {

	public boolean enabled() {
		return tmnCode != null && !tmnCode.isBlank() && hashSecret != null && !hashSecret.isBlank();
	}

}
