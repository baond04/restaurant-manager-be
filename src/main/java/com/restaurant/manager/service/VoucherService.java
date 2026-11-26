package com.restaurant.manager.service;

import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.restaurant.manager.dto.request.VoucherRequest;
import com.restaurant.manager.dto.response.VoucherResponse;
import com.restaurant.manager.entity.Voucher;
import com.restaurant.manager.exception.ApiException;
import com.restaurant.manager.repository.VoucherRepository;
import com.restaurant.manager.security.CurrentUser;

/** Voucher. Thu ngân xem để áp khi thanh toán; tạo, sửa cần voucher:manage. Voucher đã dùng chỉ tắt được, không xóa. */
@Service
public class VoucherService {

	private final VoucherRepository vouchers;
	private final org.springframework.jdbc.core.JdbcTemplate jdbc;

	private final AuditService audit;

	public VoucherService(VoucherRepository vouchers, org.springframework.jdbc.core.JdbcTemplate jdbc, AuditService audit) {
		this.audit = audit;
		this.vouchers = vouchers;
		this.jdbc = jdbc;
	}

	/** Phần khách xem được của một voucher đang chạy (trang Ưu đãi). remaining null là không giới hạn lượt. */
	public record PublicVoucher(String code, String name, String type, Long value, Long maxDiscount, Long minOrderAmount, java.time.Instant endAt, Integer remaining) {
	}

	/** Voucher đang dùng được, sắp hết hạn trước; không cần đăng nhập. */
	@Transactional(readOnly = true)
	public List<PublicVoucher> running() {
		return jdbc.query("select code, name, type, value, max_discount, min_order_amount, end_at, usage_limit, used_count from vouchers v "
				+ "where v.is_active and now() between v.start_at and v.end_at and (v.usage_limit = 0 or v.used_count < v.usage_limit) order by v.end_at limit 50",
				(rs, i) -> new PublicVoucher(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getLong(5), rs.getLong(6),
						rs.getObject(7, java.time.OffsetDateTime.class).toInstant(), rs.getInt(8) == 0 ? null : rs.getInt(8) - rs.getInt(9)));
	}

	/** Mới tạo trước, lọc ở máy chủ, phân trang theo con trỏ. Thu ngân lấy voucher đang chạy bằng state=RUNNING. */
	@Transactional(readOnly = true)
	public com.restaurant.manager.dto.response.CursorPage<VoucherResponse> page(com.restaurant.manager.dto.request.VoucherQuery f, String cursor, Integer limit) {
		CurrentUser.get().requireAny(Set.of("voucher:manage", "bill:discount", "report:view"));
		var q = new com.restaurant.manager.repository.KeysetQuery("vouchers v", "v.created_at", "v.id", true).and("v.type = ?", f.type())
				.and("v.end_at >= ?", f.from()).and("v.start_at <= ?", f.to()).search(f.q(), "v.code", "v.name");
		if (f.state() != null) {
			q.and(switch (f.state()) {
				case "RUNNING" -> "v.is_active and now() between v.start_at and v.end_at and (v.usage_limit = 0 or v.used_count < v.usage_limit)";
				case "UPCOMING" -> "v.is_active and now() < v.start_at";
				case "EXPIRED" -> "v.is_active and now() > v.end_at";
				case "OFF" -> "not v.is_active";
				case "USED_UP" -> "v.is_active and now() between v.start_at and v.end_at and v.usage_limit > 0 and v.used_count >= v.usage_limit";
				default -> throw ApiException.badRequest("Trạng thái voucher không hợp lệ");
			});
		}
		var s = q.fetch(jdbc, cursor, limit);
		return new com.restaurant.manager.dto.response.CursorPage<>(s.inOrder(vouchers.findAllById(s.ids()), Voucher::getId).stream().map(VoucherResponse::of).toList(),
				s.nextCursor());
	}

	@Transactional
	public VoucherResponse create(VoucherRequest req) {
		CurrentUser.get().require("voucher:manage");
		var e = new Voucher();
		req.applyTo(e);
		validate(e);
		var saved = vouchers.save(e);
		audit.log("CREATE", "voucher", saved.getCode(), "Tạo voucher " + saved.getCode() + ": giảm " + saved.getValue() + ("PERCENT".equals(saved.getType()) ? "%" : "đ"));
		return VoucherResponse.of(saved);
	}

	@Transactional
	public VoucherResponse update(long id, VoucherRequest req) {
		CurrentUser.get().require("voucher:manage");
		Voucher e = Repos.find(vouchers, id);
		if (e.getUsedCount() > 0 && (req.type() != null && !req.type().equals(e.getType()) || req.value() != null && !req.value().equals(e.getValue()))) {
			throw ApiException.conflict("Voucher đã được dùng: không đổi loại và mức giảm, hãy tạo voucher mới");
		}
		req.applyTo(e);
		validate(e);
		audit.log("UPDATE", "voucher", e.getCode(), "Sửa voucher " + e.getCode() + (req.isActive() != null ? (req.isActive() ? " (bật)" : " (tắt)") : ""));
		return VoucherResponse.of(e);
	}

	@Transactional
	public void delete(long id) {
		CurrentUser.get().require("voucher:manage");
		Voucher v = Repos.find(vouchers, id);
		if (v.getUsedCount() > 0) {
			throw ApiException.conflict("Voucher đã được dùng. Chỉ tắt được.");
		}
		vouchers.delete(v);
		audit.log("DELETE", "voucher", v.getCode(), "Xóa voucher " + v.getCode());
	}

	private static void validate(Voucher v) {
		v.setCode(v.getCode().trim().toUpperCase());
		v.setName(v.getName().trim());
		if (!v.getCode().matches("[A-Z0-9]{3,20}")) {
			throw ApiException.badRequest("Mã voucher 3–20 chữ cái không dấu hoặc số");
		}
		if (v.getName().isEmpty()) {
			throw ApiException.badRequest("Nhập tên voucher");
		}
		if (!v.getEndAt().isAfter(v.getStartAt())) {
			throw ApiException.badRequest("Ngày kết thúc phải sau ngày bắt đầu");
		}
		if ("PERCENT".equals(v.getType()) && v.getValue() > 100) {
			throw ApiException.badRequest("Giảm theo phần trăm tối đa 100%");
		}
		if (v.getUsageLimit() > 0 && v.getUsedCount() > v.getUsageLimit()) {
			throw ApiException.badRequest("Số lượt không được nhỏ hơn số lượt đã dùng (" + v.getUsedCount() + ")");
		}
	}

}
