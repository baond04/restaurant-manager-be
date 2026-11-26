package com.restaurant.manager.dto.request;

import java.math.BigDecimal;

import com.restaurant.manager.entity.Area;

import jakarta.validation.constraints.*;

/** Dữ liệu client gửi để tạo hoặc sửa Area. Trường null khi sửa nghĩa là giữ nguyên (sửa từng phần). */
public record AreaRequest(
		@NotNull(groups = OnCreate.class) Long floorId,
		@NotBlank(groups = OnCreate.class) @Pattern(regexp = "(?s).*\\S.*", message = "không được để trống") @Size(max = 60) String name,
		@NotNull(groups = OnCreate.class) @Pattern(regexp = "HALL|OUTDOOR|VIP_ROOM|BAR") String type,
		@PositiveOrZero @DecimalMax("30") BigDecimal serviceFeePercent,
		@PositiveOrZero @Max(1_000_000_000) Long minSpend,
		Boolean isActive,
		@Positive @Max(3000) Integer planW,
		@Positive @Max(3000) Integer planH) {

	/** Chép các trường khác null vào entity. */
	public void applyTo(Area e) {
		if (floorId != null) {
			e.setFloorId(floorId);
		}
		if (name != null) {
			e.setName(name);
		}
		if (type != null) {
			e.setType(type);
		}
		if (serviceFeePercent != null) {
			e.setServiceFeePercent(serviceFeePercent);
		}
		if (minSpend != null) {
			e.setMinSpend(minSpend);
		}
		if (isActive != null) {
			e.setIsActive(isActive);
		}
		if (planW != null) {
			e.setPlanW(planW);
		}
		if (planH != null) {
			e.setPlanH(planH);
		}
	}

}
