package com.restaurant.manager.service;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.restaurant.manager.dto.request.CustomerQuery;
import com.restaurant.manager.dto.response.CursorPage;
import com.restaurant.manager.dto.response.CustomerRowResponse;
import com.restaurant.manager.entity.User;
import com.restaurant.manager.exception.ApiException;
import com.restaurant.manager.repository.KeysetQuery;
import com.restaurant.manager.repository.UserRepository;
import com.restaurant.manager.security.CurrentUser;

/** Danh sách khách hàng cho nhân viên: phân trang theo con trỏ (mới đăng ký trước); lượt ăn, tổng chi tính bằng SQL cho riêng các khách trong trang. */
@Service
public class CustomerService {

	/** Xem danh sách khách: chăm sóc khách, báo cáo, vận hành. */
	private static final Set<String> LIST = Set.of("customer:view", "user:manage", "report:view", "reservation:manage");
	/** Xem một khách: thêm phục vụ, thu ngân (hiện tên, điểm của khách gắn với đơn). */
	private static final Set<String> ONE = Set.of("customer:view", "user:manage", "report:view", "reservation:manage", "order:create", "bill:pay",
			"order:view");

	private final UserRepository users;
	private final JdbcTemplate jdbc;

	public CustomerService(UserRepository users, JdbcTemplate jdbc) {
		this.users = users;
		this.jdbc = jdbc;
	}

	@Transactional(readOnly = true)
	public CursorPage<CustomerRowResponse> page(CustomerQuery f, String cursor, Integer limit) {
		requireStaff(LIST);
		var q = new KeysetQuery("users u", "u.created_at", "u.id", true).and("u.kind = 'CUSTOMER'").and("u.status = ?", f.status())
				.and("u.created_at >= ?", f.from()).and("u.created_at < ?", f.to()).search(f.q(), "u.full_name", "u.phone", "u.email");
		if (f.tier() != null) {
			switch (f.tier()) {
			case "GOLD" -> q.and("u.points >= 500");
			case "SILVER" -> q.and("u.points >= 200 and u.points < 500");
			case "BRONZE" -> q.and("u.points < 200");
			default -> throw ApiException.badRequest("Hạng không hợp lệ");
			}
		}
		var s = q.fetch(jdbc, cursor, limit);
		return new CursorPage<>(rows(s.inOrder(users.findAllById(s.ids()), User::getId)), s.nextCursor());
	}

	@Transactional(readOnly = true)
	public CustomerRowResponse one(long id) {
		requireStaff(ONE);
		User u = users.findById(id).filter(x -> "CUSTOMER".equals(x.getKind())).orElseThrow(() -> ApiException.notFound("Không tìm thấy khách"));
		return rows(List.of(u)).get(0);
	}

	private List<CustomerRowResponse> rows(List<User> list) {
		Map<Long, long[]> stats = list.isEmpty() ? Map.of() : jdbc.query("select o.customer_id, count(*), coalesce(sum(b.total), 0) from orders o "
				+ "join bills b on b.order_id = o.id and b.status = 'PAID' where o.customer_id in (" + String.join(", ", list.stream().map(u -> "?").toList())
				+ ") group by o.customer_id", (rs, i) -> new long[] { rs.getLong(1), rs.getLong(2), rs.getLong(3) }, list.stream().map(User::getId).toArray())
				.stream().collect(Collectors.toMap(r -> r[0], r -> r));
		return list.stream().map(u -> {
			long[] st = stats.getOrDefault(u.getId(), new long[3]);
			return new CustomerRowResponse(u.getId(), u.getFullName(), u.getPhone(), u.getEmail(), u.getPoints(), u.getStatus(), u.getCreatedAt(), st[1],
					st[2]);
		}).toList();
	}

	private static void requireStaff(Set<String> perms) {
		CurrentUser p = CurrentUser.get();
		if (!p.isStaff()) {
			throw ApiException.forbidden();
		}
		p.requireAny(perms);
	}

}
