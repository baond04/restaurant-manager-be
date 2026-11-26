package com.restaurant.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Phân trang theo con trỏ: đi hết các trang không sót, không trùng, đúng thứ tự; bộ lọc và phạm vi theo người gọi; số liệu báo cáo khớp SQL. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class PaginationTests {

	private static final String STAFF = "linh.do3@nhahang.vn";
	private static final String MANAGER = "quan.le1@nhahang.vn";
	private static final String CUSTOMER = "anhnguyen0@gmail.com";
	private static final String PASSWORD = "Nhahang@2026";

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	JsonMapper json;

	private JsonNode get200(String url, String token) throws Exception {
		var req = get(url);
		if (token != null) {
			req.header("Authorization", "Bearer " + token);
		}
		return json.readTree(mvc.perform(req).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
	}

	private int statusOf(String url, String token) throws Exception {
		var req = get(url);
		if (token != null) {
			req.header("Authorization", "Bearer " + token);
		}
		return mvc.perform(req).andReturn().getResponse().getStatus();
	}

	private String login(String email, String kind) throws Exception {
		String body = json.writeValueAsString(Map.of("login", email, "password", PASSWORD, "kind", kind));
		return json.readTree(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse()
				.getContentAsString()).get("accessToken").asString();
	}

	/** Đi hết mọi trang (gửi lại nextCursor) và trả mọi dòng theo thứ tự nhận được. */
	private List<JsonNode> all(String url, String token) throws Exception {
		var out = new ArrayList<JsonNode>();
		String cursor = null;
		int pages = 0;
		do {
			JsonNode page = get200(url + (url.contains("?") ? "&" : "?") + (cursor == null ? "" : "cursor=" + cursor), token);
			page.get("items").forEach(out::add);
			cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
			assertThat(++pages).isLessThan(1000);
		} while (cursor != null);
		return out;
	}

	/** Thứ tự (thời điểm, id) giảm dần nghiêm ngặt: không trùng, không đảo. */
	private static void assertDescending(List<JsonNode> rows, String timeField) {
		for (int i = 1; i < rows.size(); i++) {
			Instant a = Instant.parse(rows.get(i - 1).get(timeField).asString());
			Instant b = Instant.parse(rows.get(i).get(timeField).asString());
			long idA = rows.get(i - 1).get("id").asLong();
			long idB = rows.get(i).get("id").asLong();
			assertThat(b.isBefore(a) || b.equals(a) && idB < idA).as("dòng %d sau dòng %d", idB, idA).isTrue();
		}
	}

	private static <T> List<T> map(List<JsonNode> rows, Function<JsonNode, T> f) {
		return rows.stream().map(f).toList();
	}

	@Test
	void billsPageThroughEveryRowOnceInOrder() throws Exception {
		String m = login(MANAGER, "STAFF");
		List<JsonNode> rows = all("/api/v1/bills?limit=100", m);
		long total = jdbc.queryForObject("select count(*) from bills", Long.class);
		assertThat(map(rows, r -> r.get("id").asLong())).doesNotHaveDuplicates().hasSize((int) total);
		assertDescending(rows, "paidAt");
		assertThat(get200("/api/v1/bills/stats", m).get("count").asLong()).isEqualTo(total);
		// Trang nhỏ cho cùng kết quả với trang lớn
		assertThat(map(all("/api/v1/bills?limit=7&status=VOID", m), r -> r.get("id").asLong()))
				.isEqualTo(map(all("/api/v1/bills?limit=100&status=VOID", m), r -> r.get("id").asLong()));
	}

	@Test
	void billFiltersAndRevenueMatchSql() throws Exception {
		String m = login(MANAGER, "STAFF");
		Instant from = Instant.now().minusSeconds(30L * 24 * 3600);
		String q = "?status=PAID&method=CASH&from=" + from;
		List<JsonNode> rows = all("/api/v1/bills" + q + "&limit=50", m);
		rows.forEach(r -> {
			assertThat(r.get("status").asString()).isEqualTo("PAID");
			assertThat(r.get("method").asString()).isEqualTo("CASH");
			assertThat(Instant.parse(r.get("paidAt").asString())).isAfterOrEqualTo(from);
		});
		long revenue = jdbc.queryForObject("select coalesce(sum(total), 0) from bills where status = 'PAID' and method = 'CASH' and paid_at >= ?", Long.class,
				java.sql.Timestamp.from(from));
		JsonNode stats = get200("/api/v1/bills/stats" + q, m);
		assertThat(stats.get("revenue").asLong()).isEqualTo(revenue);
		assertThat(stats.get("count").asLong()).isEqualTo(rows.size());
		// Tìm theo số hóa đơn
		String billNo = rows.get(0).get("billNo").asString();
		assertThat(map(all("/api/v1/bills?q=" + billNo, m), r -> r.get("billNo").asString())).containsExactly(billNo);
	}

	@Test
	void customerSeesOnlyOwnBillsAndCannotListCustomers() throws Exception {
		String c = login(CUSTOMER, "CUSTOMER");
		long me = jdbc.queryForObject("select id from users where email = ?", Long.class, CUSTOMER);
		long mine = jdbc.queryForObject("select count(*) from bills b join orders o on o.id = b.order_id where o.customer_id = ?", Long.class, me);
		// Gửi customerId của người khác cũng chỉ ra hóa đơn của mình
		assertThat(all("/api/v1/bills?customerId=1", c)).hasSize((int) mine);
		assertThat(statusOf("/api/v1/customers", c)).isEqualTo(403);
		assertThat(statusOf("/api/v1/reports/summary?from=2026-01-01T00:00:00Z&to=2026-02-01T00:00:00Z", c)).isEqualTo(403);
		assertThat(statusOf("/api/v1/bills", null)).isEqualTo(401);
	}

	@Test
	void badCursorIsRejected() throws Exception {
		assertThat(statusOf("/api/v1/bills?cursor=khong-hop-le", login(MANAGER, "STAFF"))).isEqualTo(400);
	}

	@Test
	void reservationsReviewsInventoryCustomersPage() throws Exception {
		String m = login(MANAGER, "STAFF");
		List<JsonNode> res = all("/api/v1/reservations?sort=asc&limit=5", m);
		assertThat(res).hasSize(jdbc.queryForObject("select count(*) from reservations", Integer.class));
		for (int i = 1; i < res.size(); i++) {
			assertThat(Instant.parse(res.get(i).get("time").asString())).isAfterOrEqualTo(Instant.parse(res.get(i - 1).get("time").asString()));
		}
		List<JsonNode> reviews = all("/api/v1/reviews?limit=5", m);
		assertThat(reviews).hasSize(jdbc.queryForObject("select count(*) from reviews", Integer.class));
		assertDescending(reviews, "createdAt");
		reviews.forEach(r -> assertThat(r.get("customerName").asString()).isNotBlank());
		all("/api/v1/reviews?rating=5&rating=4", m).forEach(r -> assertThat(r.get("rating").asInt()).isGreaterThanOrEqualTo(4));
		// Khách lạ chỉ thấy đánh giá đang hiện
		long visible = jdbc.queryForObject("select count(*) from reviews where not hidden", Long.class);
		assertThat(all("/api/v1/reviews?hidden=true", null)).hasSize((int) visible);

		List<JsonNode> txs = all("/api/v1/inventory-transactions?limit=10", m);
		assertThat(txs).hasSize(jdbc.queryForObject("select count(*) from inventory_transactions", Integer.class));
		assertDescending(txs, "createdAt");

		List<JsonNode> customers = all("/api/v1/customers?limit=4", m);
		assertThat(customers).hasSize(jdbc.queryForObject("select count(*) from users where kind = 'CUSTOMER'", Integer.class));
		all("/api/v1/customers?tier=GOLD", m).forEach(u -> assertThat(u.get("points").asInt()).isGreaterThanOrEqualTo(500));
		long id = customers.get(0).get("id").asLong();
		long spend = jdbc.queryForObject("select coalesce(sum(b.total), 0) from bills b join orders o on o.id = b.order_id where o.customer_id = ? and b.status = 'PAID'",
				Long.class, id);
		assertThat(get200("/api/v1/customers/" + id, m).get("spend").asLong()).isEqualTo(spend);
		// Danh sách tài khoản chỉ còn nhân viên
		get200("/api/v1/users", m).forEach(u -> assertThat(u.get("kind").asString()).isEqualTo("STAFF"));
	}

	@Test
	void reportSummaryMatchesSqlAndNeedsPermission() throws Exception {
		String m = login(MANAGER, "STAFF");
		String range = "from=2020-01-01T00:00:00Z&to=" + Instant.now().plusSeconds(3600);
		JsonNode r = get200("/api/v1/reports/summary?" + range, m);
		assertThat(r.get("revenue").asLong()).isEqualTo(jdbc.queryForObject("select coalesce(sum(total), 0) from bills where status = 'PAID'", Long.class));
		assertThat(r.get("paidCount").asLong()).isEqualTo(jdbc.queryForObject("select count(*) from bills where status = 'PAID'", Long.class));
		long sold = 0;
		for (JsonNode p : r.get("topItems")) {
			sold += p.get("value").asLong();
		}
		assertThat(sold).isEqualTo(r.get("soldQty").asLong());
		assertThat(statusOf("/api/v1/reports/summary?" + range, login(STAFF, "STAFF"))).isEqualTo(403);
		assertThat(statusOf("/api/v1/reports/summary?from=2026-02-01T00:00:00Z&to=2026-01-01T00:00:00Z", m)).isEqualTo(400);
		get200("/api/v1/reports/dashboard", m);
		assertThat(get200("/api/v1/nav-counts", m).get("kitchen").isNull()).isFalse();
		assertThat(get200("/api/v1/items/stats", null).size()).isPositive();
	}

}
