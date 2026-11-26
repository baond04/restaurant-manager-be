package com.restaurant.manager.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

import com.restaurant.manager.config.VnpayProperties;

/** Chữ ký VNPay: kết quả có chữ ký đúng thì nhận, sửa một tham số (số tiền) thì từ chối. */
class VnpayServiceTest {

	private final VnpayService svc = new VnpayService(new VnpayProperties("TESTCODE", "SECRETKEY123", "https://sandbox.vnpayment.vn/paymentv2/vpcpay.html"), null, null);

	private Map<String, String> signed() {
		Map<String, String> p = new TreeMap<>(Map.of("vnp_Amount", "15660000", "vnp_TxnRef", "42T1700000000000", "vnp_ResponseCode", "00",
				"vnp_TransactionStatus", "00", "vnp_OrderInfo", "Thanh toan don DH42", "vnp_TmnCode", "TESTCODE"));
		var out = new HashMap<>(p);
		out.put("vnp_SecureHash", svc.sign(VnpayService.encode(p)));
		out.put("vnp_SecureHashType", "HmacSHA512");
		return out;
	}

	@Test
	void acceptsGenuineSignatureAndRejectsTampering() {
		assertThat(svc.verify(signed())).isTrue();
		var tampered = signed();
		tampered.put("vnp_Amount", "100");
		assertThat(svc.verify(tampered)).isFalse();
		var missing = signed();
		missing.remove("vnp_SecureHash");
		assertThat(svc.verify(missing)).isFalse();
	}

	@Test
	void unsignedReturnIsNeverSettled() {
		var bad = signed();
		bad.put("vnp_SecureHash", "00");
		assertThat(svc.handleReturn(bad).result()).isEqualTo("INVALID");
	}

}
