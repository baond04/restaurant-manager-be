package com.restaurant.manager.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.restaurant.manager.dto.response.DashboardResponse;
import com.restaurant.manager.dto.response.ItemStatsResponse;
import com.restaurant.manager.dto.response.NavCountsResponse;
import com.restaurant.manager.dto.response.ReportSummaryResponse;
import com.restaurant.manager.dto.response.ReportSummaryResponse.Point;
import com.restaurant.manager.exception.ApiException;
import com.restaurant.manager.security.CurrentUser;

/**
 * Số liệu tổng hợp tính bằng SQL ở máy chủ: FE không phải tải toàn bộ hóa đơn, đơn, món để tự cộng.
 * Mọi chỉ số doanh thu chỉ tính hóa đơn đã thanh toán (PAID); ngày, giờ tính theo giờ Việt Nam.
 */
@Service
public class ReportService {

	private static final String TZ = "Asia/Ho_Chi_Minh";
	private static final ZoneId VN = ZoneId.of(TZ);
	/** Tỉ lệ giá vốn ước tính cho món chưa có công thức. */
	private static final String COST_RATIO = "0.35";

	/** Hóa đơn đã thanh toán trong [from, to), lọc theo tầng (null là mọi tầng). */
	private static final String PAID = """
			with paid as (
			  select b.*, o.opened_at, o.closed_at, o.opened_by, o.customer_id, coalesce(a.name, 'Mang đi') as area_name
			  from bills b join orders o on o.id = b.order_id
			  left join dining_tables t on t.id = o.table_id left join areas a on a.id = t.area_id
			  where b.status = 'PAID' and b.paid_at >= :from and b.paid_at < :to and (cast(:floor as bigint) is null or a.floor_id = :floor)),
			pl as (select l.* from order_items l join paid p on p.order_id = l.order_id)
			""";

	private final NamedParameterJdbcTemplate db;

	public ReportService(NamedParameterJdbcTemplate db) {
		this.db = db;
	}

	@Transactional(readOnly = true)
	public ReportSummaryResponse summary(Instant from, Instant to, Long floorId) {
		CurrentUser.get().require("report:view");
		if (from == null || to == null || !from.isBefore(to)) {
			throw ApiException.badRequest("Khoảng ngày không hợp lệ");
		}
		var p = params(from, to).addValue("floor", floorId);
		var prev = params(from.minus(Duration.between(from, to)), from).addValue("floor", floorId);
		long days = Math.max(1, Math.round(Duration.between(from, to).toHours() / 24.0));

		long[] money = row(PAID + """
				select count(*), coalesce(sum(total), 0), coalesce(sum(discount + points_amount), 0), coalesce(sum(service_fee + min_spend_top_up), 0),
				       coalesce(sum(points_earned), 0), coalesce(sum(points_used), 0) from paid""", p, 6);
		long[] before = row(PAID + "select count(*), coalesce(sum(total), 0) from paid", prev, 2);
		long[] lines = row(PAID + """
				select coalesce(sum(qty) filter (where status <> 'CANCELLED'), 0), count(*), count(*) filter (where status = 'CANCELLED'),
				       count(*) filter (where status <> 'CANCELLED'), count(*) filter (where status <> 'CANCELLED' and source = 'CHATBOT'),
				       coalesce(sum(qty * unit_price) filter (where status <> 'CANCELLED'), 0),
				       coalesce(sum(qty * unit_price) filter (where status <> 'CANCELLED' and source = 'CHATBOT'), 0) from pl""", p, 7);
		long cogs = num(PAID + """
				select coalesce(round(sum(case when rc.cost is not null then rc.cost * l.qty else l.qty * l.unit_price * %s end)), 0) from pl l
				left join (select r.item_id, sum(r.qty * g.cost) as cost from item_recipe r join ingredients g on g.id = r.ingredient_id group by r.item_id) rc
				  on rc.item_id = l.item_id
				where l.status <> 'CANCELLED'""".formatted(COST_RATIO), p);
		long activeTables = num("""
				select count(*) from dining_tables t join areas a on a.id = t.area_id
				where t.is_active and (cast(:floor as bigint) is null or a.floor_id = :floor)""", p);
		long[] res = row("""
				select count(*), count(*) filter (where r.status = 'NO_SHOW') from reservations r left join areas a on a.id = r.area_id
				where r.time >= :from and r.time < least(cast(:to as timestamptz), now()) and (cast(:floor as bigint) is null or a.floor_id = :floor)""", p, 2);
		long[] customers = row("""
				select count(*) filter (where created_at >= :from and created_at < :to) from users where kind = 'CUSTOMER'""", p, 1);
		long returning = num(PAID + "select count(*) from (select customer_id from paid where customer_id is not null group by customer_id having count(*) >= 2) x", p);
		long[] chats = row("""
				select count(*), count(*) filter (where feedback <> 0), count(*) filter (where feedback = 1), count(*) filter (where added_to_cart),
				       coalesce(percentile_disc(0.5) within group (order by latency_ms), 0), coalesce(percentile_disc(0.95) within group (order by latency_ms), 0)
				from chat_sessions where created_at >= :from and created_at < :to""", p, 6);

		return new ReportSummaryResponse(money[1], money[0], before[1], before[0], money[2], money[3],
				points(PAID + "select " + day("paid_at") + ", sum(total) from paid group by 1 order by 1", p),
				points(PAID + "select h || 'h', v from (select extract(hour from paid_at at time zone '" + TZ + "')::int as h, sum(total) as v from paid group by 1) x order by h", p),
				points(PAID + "select method, sum(total) from paid group by method order by 2 desc", p),
				points(PAID + "select area_name, sum(total) from paid group by area_name order by 2 desc", p),
				lines[0], lines[1], lines[2], lines[3], lines[4], lines[5], lines[6], cogs,
				points(PAID + "select i.name, sum(l.qty) from pl l join items i on i.id = l.item_id where l.status <> 'CANCELLED' group by i.name order by 2 desc, 1", p),
				points(PAID + """
						select c.name, sum(l.qty * l.unit_price) from pl l join items i on i.id = l.item_id join categories c on c.id = i.category_id
						where l.status <> 'CANCELLED' group by c.name order by 2 desc""", p),
				money[0] / (double) Math.max(1, activeTables) / days,
				num(PAID + "select coalesce(round(avg(extract(epoch from closed_at - opened_at) / 60)), 0) from paid where closed_at is not null", p),
				res[0], res[1],
				points(PAID + "select area_name, count(*) from paid group by area_name order by 2 desc", p),
				points(PAID + "select h || 'h', v from (select extract(hour from opened_at at time zone '" + TZ + "')::int as h, count(*) as v from paid group by 1) x order by h", p),
				points(PAID + "select u.full_name, sum(p.total) from paid p join users u on u.id = p.cashier_id group by u.full_name order by 2 desc", p),
				points(PAID + "select u.full_name, count(*) from paid p join users u on u.id = p.opened_by group by u.full_name order by 2 desc", p),
				points("""
						select g.name, round(sum(x.qty * x.unit_cost)) from inventory_transactions x join ingredients g on g.id = x.ingredient_id
						where x.type in ('CONSUME', 'EXPORT') and x.created_at >= :from and x.created_at < :to group by g.name order by 2 desc""", p),
				customers[0], returning, money[4], money[5],
				points("""
						select case when points >= 500 then 'Vàng' when points >= 200 then 'Bạc' else 'Đồng' end, count(*) from users
						where kind = 'CUSTOMER' group by 1 order by 2 desc""", p),
				points("select " + day("created_at") + ", count(*) from users where kind = 'CUSTOMER' and created_at >= :from and created_at < :to group by 1 order by 1", p),
				chats[0], chats[1], chats[2], chats[3], chats[4], chats[5],
				points("select " + day("created_at") + ", count(*) from chat_sessions where created_at >= :from and created_at < :to group by 1 order by 1", p));
	}

	@Transactional(readOnly = true)
	public DashboardResponse dashboard() {
		CurrentUser.get().require("dashboard:view");
		LocalDate today = LocalDate.now(VN);
		Instant start = today.atStartOfDay(VN).toInstant();
		Instant yesterday = today.minusDays(1).atStartOfDay(VN).toInstant();
		Instant weekStart = today.minusDays(6).atStartOfDay(VN).toInstant();
		var p = params(weekStart, Instant.now()).addValue("today", at(start)).addValue("yesterday", at(yesterday));
		String revenue = "select coalesce(sum(total), 0) from bills where status = 'PAID' and paid_at >= ";
		return new DashboardResponse(num(revenue + ":today", p), num(revenue + ":yesterday and paid_at < :today", p),
				points("select " + day("paid_at") + ", sum(total) from bills where status = 'PAID' and paid_at >= :from group by 1 order by 1", p),
				num("select coalesce(sum(qty), 0) from order_items where status <> 'CANCELLED' and created_at >= :today", p));
	}

	/** Số đếm trên menu nhân viên, mỗi số chỉ tính khi vai trò được xem mục đó. */
	@Transactional(readOnly = true)
	public NavCountsResponse navCounts() {
		CurrentUser p = CurrentUser.get();
		if (!p.isStaff()) {
			throw ApiException.forbidden();
		}
		var none = new MapSqlParameterSource();
		String activeLines = "select count(*) from order_items l join orders o on o.id = l.order_id where o.status <> 'CANCELLED' and l.status ";
		Long ready = p.can("request:handle")
				? num("select count(*) from service_requests where status <> 'DONE'", none) + num(activeLines + "= 'READY'", none)
						+ num("select count(*) from join_requests where status = 'PENDING'", none) // khách chờ xác nhận vào bàn
				: null;
		Long kitchen = p.canAny(Set.of("kitchen:operate", "order:view", "order:create")) ? num(activeLines + "in ('PENDING', 'COOKING')", none) : null;
		Long pending = p.can("reservation:view") ? num("select count(*) from reservations where status = 'PENDING'", none) : null;
		return new NavCountsResponse(ready, kitchen, pending);
	}

	/**
	 * Số phần đã bán và điểm đánh giá của mọi món (công khai): sắp xếp "bán chạy", hiện sao trên thực đơn.
	 * shortcut: cộng trên toàn bộ order_items mỗi lần gọi; khi bảng lớn thì lưu sẵn vào cột của items hoặc materialized view.
	 */
	@Transactional(readOnly = true)
	public List<ItemStatsResponse> itemStats() {
		return db.query("""
				select i.id, coalesce(s.sold, 0), coalesce(r.avg, 0), coalesce(r.cnt, 0) from items i
				left join (select item_id, sum(qty) as sold from order_items where status <> 'CANCELLED' group by item_id) s on s.item_id = i.id
				left join (select item_id, avg(rating) as avg, count(*) as cnt from reviews where not hidden group by item_id) r on r.item_id = i.id
				where i.deleted_at is null""", (rs, i) -> new ItemStatsResponse(rs.getLong(1), rs.getLong(2), rs.getDouble(3), rs.getLong(4)));
	}

	private static String day(String column) {
		return "to_char(" + column + " at time zone '" + TZ + "', 'YYYY-MM-DD')";
	}

	private static MapSqlParameterSource params(Instant from, Instant to) {
		return new MapSqlParameterSource("from", at(from)).addValue("to", at(to));
	}

	private static OffsetDateTime at(Instant i) {
		return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
	}

	private List<Point> points(String sql, MapSqlParameterSource p) {
		return db.query(sql, p, (rs, i) -> new Point(rs.getString(1), rs.getLong(2)));
	}

	private long num(String sql, MapSqlParameterSource p) {
		Long v = db.queryForObject(sql, p, Long.class);
		return v == null ? 0 : v;
	}

	private long[] row(String sql, MapSqlParameterSource p, int n) {
		return db.queryForObject(sql, p, (rs, i) -> {
			long[] out = new long[n];
			for (int k = 0; k < n; k++) {
				out[k] = rs.getLong(k + 1);
			}
			return out;
		});
	}

}
