package com.restaurant.manager.service;

import java.time.Instant;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.restaurant.manager.dto.response.CursorPage;
import com.restaurant.manager.entity.AuditLog;
import com.restaurant.manager.repository.AuditLogRepository;
import com.restaurant.manager.repository.KeysetQuery;
import com.restaurant.manager.security.CurrentUser;

/**
 * Nhật ký thao tác nhạy cảm: hủy hóa đơn, hủy món, đổi giá, điều chỉnh kho, khóa tài khoản, đổi quyền, sửa cài đặt.
 * Ghi trong cùng giao dịch với thao tác: thao tác lỗi thì không có dòng nhật ký.
 */
@Service
public class AuditService {

	public record Row(Long id, String action, String entity, String entityId, String detail, Instant createdAt, Long userId, String userName) {
	}

	public record Query(String action, String entity, Long userId, Instant from, Instant to, String q) {
	}

	private final AuditLogRepository logs;
	private final JdbcTemplate jdbc;
	private final Lookups lookups;

	public AuditService(AuditLogRepository logs, JdbcTemplate jdbc, Lookups lookups) {
		this.logs = logs;
		this.jdbc = jdbc;
		this.lookups = lookups;
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void log(String action, String entity, Object entityId, String detail) {
		var e = new AuditLog();
		e.setAction(action);
		e.setEntity(entity);
		e.setEntityId(entityId == null ? null : String.valueOf(entityId));
		e.setDetail(detail == null ? null : detail.length() > 500 ? detail.substring(0, 500) : detail);
		logs.save(e);
	}

	/** Mới nhất trước, lọc ở máy chủ, phân trang theo con trỏ. */
	@Transactional(readOnly = true)
	public CursorPage<Row> page(Query f, String cursor, Integer limit) {
		CurrentUser.get().require("audit:view");
		var s = new KeysetQuery("audit_log l left join users u on u.id = l.created_by", "l.created_at", "l.id", true).and("l.action = ?", f.action())
				.and("l.entity = ?", f.entity()).and("l.created_by = ?", f.userId()).and("l.created_at >= ?", f.from()).and("l.created_at < ?", f.to())
				.search(f.q(), "l.detail", "u.full_name").fetch(jdbc, cursor, limit);
		List<AuditLog> rows = s.inOrder(logs.findAllById(s.ids()), AuditLog::getId);
		var names = lookups.userNames(rows.stream().map(AuditLog::getCreatedBy).toList());
		return new CursorPage<>(rows.stream().map(l -> new Row(l.getId(), l.getAction(), l.getEntity(), l.getEntityId(), l.getDetail(), l.getCreatedAt(),
				l.getCreatedBy(), names.get(l.getCreatedBy()))).toList(), s.nextCursor());
	}

}
