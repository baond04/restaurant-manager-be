package com.restaurant.manager.service;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.restaurant.manager.config.RestaurantProperties;
import com.restaurant.manager.exception.ApiException;
import com.restaurant.manager.security.CurrentUser;

/**
 * Cài đặt nhà hàng sửa trên giao diện (bảng settings). Khóa chưa lưu thì lấy giá trị mặc định trong application.yml.
 * Hóa đơn, mã VietQR, email đọc từ đây; trang khách đọc phần công khai (tên, địa chỉ, giờ mở cửa, quy định).
 */
@Service
public class SettingsService {

	/** Thông tin nhà hàng đang dùng. policies: quy định (đặt bàn, trẻ em, thú cưng, gửi xe...), mỗi dòng một ý. */
	public record Info(String name, String address, String phone, String taxCode, String openHours, String bankId, String bankAccount,
			String accountName, String policies) {
	}

	/** Phần khách xem được, không có tài khoản ngân hàng hay mã số thuế. */
	public record PublicInfo(String name, String address, String phone, String openHours, String policies) {
	}

	/** Khóa sửa được: kiểm tra định dạng (regex) và thông báo lỗi tiếng Việt. */
	private static final Map<String, String[]> RULES = new LinkedHashMap<>();
	static {
		RULES.put("name", new String[] { "(?s).{2,100}", "Tên nhà hàng 2–100 ký tự" });
		RULES.put("address", new String[] { "(?s).{5,255}", "Địa chỉ 5–255 ký tự" });
		RULES.put("phone", new String[] { "[0-9 .+]{8,20}", "Số điện thoại 8–20 chữ số" });
		RULES.put("taxCode", new String[] { "\\d{10}(-\\d{3})?", "Mã số thuế 10 số (hoặc 10 số-3 số cho chi nhánh)" });
		RULES.put("openHours", new String[] { "(?s).{2,100}", "Giờ mở cửa 2–100 ký tự, ví dụ 10:00–22:00 hằng ngày" });
		RULES.put("bankId", new String[] { "[A-Za-z0-9]{2,12}", "Mã ngân hàng theo VietQR, ví dụ MB, VCB, 970422" });
		RULES.put("bankAccount", new String[] { "\\d{6,20}", "Số tài khoản 6–20 chữ số" });
		RULES.put("accountName", new String[] { "[A-Z0-9 ]{2,50}", "Tên chủ tài khoản viết hoa không dấu, tối đa 50 ký tự" });
		RULES.put("policies", new String[] { "(?s).{0,3000}", "Quy định tối đa 3000 ký tự" });
	}

	private final JdbcTemplate jdbc;
	private final RestaurantProperties defaults;
	private final AuditService audit;

	public SettingsService(JdbcTemplate jdbc, RestaurantProperties defaults, AuditService audit) {
		this.jdbc = jdbc;
		this.defaults = defaults;
		this.audit = audit;
	}

	@Transactional(readOnly = true)
	public Info info() {
		Map<String, String> db = new java.util.HashMap<>();
		jdbc.query("select key, value from settings", rs -> {
			db.put(rs.getString(1), rs.getString(2));
		});
		return new Info(db.getOrDefault("name", defaults.name()), db.getOrDefault("address", defaults.address()), db.getOrDefault("phone", defaults.phone()),
				db.getOrDefault("taxCode", defaults.taxCode()), db.getOrDefault("openHours", "10:00–22:00 hằng ngày"), db.getOrDefault("bankId", defaults.bankId()),
				db.getOrDefault("bankAccount", defaults.bankAccount()), db.getOrDefault("accountName", defaults.accountName()), db.getOrDefault("policies", ""));
	}

	@Transactional(readOnly = true)
	public PublicInfo publicInfo() {
		Info i = info();
		return new PublicInfo(i.name(), i.address(), i.phone(), i.openHours(), i.policies());
	}

	@Transactional(readOnly = true)
	public Info full() {
		CurrentUser.get().require("setting:manage");
		return info();
	}

	/** Sửa từng phần: chỉ các khóa gửi lên; khóa lạ bị từ chối. */
	@Transactional
	public Info update(Map<String, String> body) {
		CurrentUser p = CurrentUser.get();
		p.require("setting:manage");
		for (var e : body.entrySet()) {
			String[] rule = RULES.get(e.getKey());
			if (rule == null) {
				throw ApiException.badRequest("Không có mục cài đặt " + e.getKey());
			}
			String v = e.getValue() == null ? "" : e.getValue().trim();
			if (!v.matches(rule[0])) {
				throw ApiException.badRequest(rule[1]);
			}
			jdbc.update("insert into settings (key, value, updated_at, updated_by) values (?, ?, now(), ?) "
					+ "on conflict (key) do update set value = excluded.value, updated_at = now(), updated_by = excluded.updated_by", e.getKey(), v, p.userId());
		}
		if (!body.isEmpty()) {
			audit.log("UPDATE", "settings", null, "Sửa cài đặt: " + String.join(", ", body.keySet()));
		}
		return info();
	}

}
