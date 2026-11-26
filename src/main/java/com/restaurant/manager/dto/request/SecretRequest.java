package com.restaurant.manager.dto.request;

/** Mã bí mật của yêu cầu vào bàn, chỉ máy đã gửi yêu cầu biết. */
public record SecretRequest(String secret) {
}
