package com.restaurant.manager.dto.request;

/** Webhook ngân hàng theo định dạng SePay: id giao dịch, chiều tiền (in/out), số tiền, nội dung chuyển khoản. */
public record TransferRequest(String id, String transferType, Long transferAmount, String content) {
}
