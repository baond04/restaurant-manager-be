package com.restaurant.manager.dto.request;


import com.restaurant.manager.entity.Shift;

import jakarta.validation.constraints.*;

/** Dữ liệu client gửi để tạo hoặc sửa Shift. Trường null khi sửa nghĩa là giữ nguyên (sửa từng phần). */
public record ShiftRequest(
		@NotBlank(groups = OnCreate.class) @Pattern(regexp = "(?s).*\\S.*", message = "không được để trống") @Size(max = 40) String name,
		@NotNull(groups = OnCreate.class) @Pattern(regexp = "([01]\\d|2[0-3]):[0-5]\\d", message = "giờ dạng HH:mm") String start,
		@NotNull(groups = OnCreate.class) @Pattern(regexp = "([01]\\d|2[0-3]):[0-5]\\d", message = "giờ dạng HH:mm") String end) {

	/** Chép các trường khác null vào entity. */
	public void applyTo(Shift e) {
		if (name != null) {
			e.setName(name);
		}
		if (start != null) {
			e.setStart(start);
		}
		if (end != null) {
			e.setEnd(end);
		}
	}

}
