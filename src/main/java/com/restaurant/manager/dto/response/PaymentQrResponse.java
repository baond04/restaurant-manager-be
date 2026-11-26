package com.restaurant.manager.dto.response;

/** Mã VietQR theo số tiền máy chủ tính, nội dung DH{mã đơn}. */
public record PaymentQrResponse(long orderId, long amount, String content, String bankId, String bankAccount, String accountName, String qrUrl, boolean simulate) {
}
