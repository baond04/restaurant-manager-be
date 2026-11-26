package com.restaurant.manager.controller;

import java.time.Instant;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.restaurant.manager.dto.response.CursorPage;
import com.restaurant.manager.service.AuditService;
import com.restaurant.manager.service.SettingsService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Cài đặt và nhật ký")
@RestController
@RequestMapping("/api/v1")
public class AdminController {

	private final SettingsService settings;
	private final AuditService audit;

	public AdminController(SettingsService settings, AuditService audit) {
		this.settings = settings;
		this.audit = audit;
	}

	@Operation(summary = "Thông tin nhà hàng cho trang khách (không cần đăng nhập)")
	@GetMapping("/settings/public")
	public SettingsService.PublicInfo publicSettings() {
		return settings.publicInfo();
	}

	@GetMapping("/settings")
	public SettingsService.Info get() {
		return settings.full();
	}

	@Operation(summary = "Sửa từng mục cài đặt (setting:manage)")
	@PatchMapping("/settings")
	public SettingsService.Info update(@RequestBody Map<String, String> body) {
		return settings.update(body);
	}

	@Operation(summary = "Nhật ký thao tác, mới nhất trước, phân trang theo con trỏ (audit:view)")
	@GetMapping("/audit-logs")
	public CursorPage<AuditService.Row> auditLogs(@RequestParam(required = false) String action, @RequestParam(required = false) String entity,
			@RequestParam(required = false) Long userId, @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to,
			@RequestParam(required = false) String q, @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return audit.page(new AuditService.Query(action, entity, userId, from, to, q), cursor, limit);
	}

}
