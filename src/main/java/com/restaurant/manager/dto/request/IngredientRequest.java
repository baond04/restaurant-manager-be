package com.restaurant.manager.dto.request;

import java.math.BigDecimal;

import com.restaurant.manager.entity.Ingredient;

import jakarta.validation.constraints.*;

/** Dữ liệu client gửi để tạo hoặc sửa Ingredient. Trường null khi sửa nghĩa là giữ nguyên (sửa từng phần). */
public record IngredientRequest(
		@NotBlank(groups = OnCreate.class) @Pattern(regexp = "(?s).*\\S.*", message = "không được để trống") @Size(max = 80) String name,
		@NotBlank(groups = OnCreate.class) @Pattern(regexp = "(?s).*\\S.*", message = "không được để trống") @Size(max = 20) String unit,
		@PositiveOrZero @DecimalMax("1000000") BigDecimal minStock,
		@PositiveOrZero @Max(100_000_000) Long cost,
		@PositiveOrZero @DecimalMax("1000000") BigDecimal stock) { // chỉ dùng khi tạo: ghi phiếu nhập tồn đầu kỳ

	/** Chép các trường khác null vào entity. */
	public void applyTo(Ingredient e) {
		if (name != null) {
			e.setName(name);
		}
		if (unit != null) {
			e.setUnit(unit);
		}
		if (minStock != null) {
			e.setMinStock(minStock);
		}
		if (cost != null) {
			e.setCost(cost);
		}
	}

}
