package com.restaurant.manager.dto.request;

/** Chính sách mật khẩu dùng chung cho đăng ký, đổi, đặt lại mật khẩu (FE kiểm cùng luật trong utils/password.js). */
public final class PasswordPolicy {

	/** 8–72 ký tự (giới hạn của bcrypt), có chữ thường, chữ hoa, số và ký tự đặc biệt. */
	public static final String REGEX = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9]).{8,72}$";
	public static final String MESSAGE = "cần 8–72 ký tự, có chữ hoa, chữ thường, số và ký tự đặc biệt";

	private PasswordPolicy() {
	}

}
