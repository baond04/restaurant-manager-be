package com.restaurant.manager.dto.request;

/** Thu ngân thu tiền. customerEmail hoặc customerPhone: gắn khách có tài khoản để lưu lịch sử ăn. */
public record PayRequest(Long voucherId, String method, String customerPhone, String customerEmail) {
}
