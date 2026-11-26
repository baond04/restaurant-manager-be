package com.restaurant.manager.dto.request;

/** Đặt lại mật khẩu bằng token trong link email. */
public record ResetPasswordRequest(String token, String newPassword) {
}
