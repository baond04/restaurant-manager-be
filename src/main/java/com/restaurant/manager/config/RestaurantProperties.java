package com.restaurant.manager.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Thông tin nhà hàng in trên hóa đơn (app.restaurant.* trong application.yml, đè bằng biến môi trường).
 * shortcut: cấu hình tĩnh thay cho bảng settings sửa trên giao diện; cần quản lý tự sửa thì chuyển vào DB.
 */
@ConfigurationProperties("app.restaurant")
public record RestaurantProperties(
		String name,
		String address,
		String phone,
		String taxCode,
		String publicUrl) { // địa chỉ web của khách, để tạo link trong email

}
