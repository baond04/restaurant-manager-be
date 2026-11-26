package com.restaurant.manager.dto.request;

/** Đổi mật khẩu: cần mật khẩu cũ. */
public record ChangePasswordRequest(String oldPassword, String newPassword) {
}
