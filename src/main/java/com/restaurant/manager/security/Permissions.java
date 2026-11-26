package com.restaurant.manager.security;

import java.util.Set;

/** Danh mục mã quyền hợp lệ (FE: constants/permissions.js). Vai trò chỉ được gán quyền trong danh sách này. */
public final class Permissions {

	public static final Set<String> ALL = Set.of(
			"dashboard:view", "report:view", "report:export",
			"table:view", "table:operate", "floor:manage",
			"reservation:view", "reservation:manage",
			"order:view", "order:create", "order:cancel_item", "request:handle",
			"kitchen:operate",
			"bill:view", "bill:pay", "bill:discount", "bill:void",
			"menu:view", "menu:write",
			"inventory:view", "inventory:write",
			"staff:view", "staff:manage", "schedule:manage", "schedule:view_own",
			"voucher:manage", "customer:view", "review:moderate",
			"ai:view", "ai:manage",
			"user:manage", "role:manage", "setting:manage", "audit:view");

	private Permissions() {
	}

}
