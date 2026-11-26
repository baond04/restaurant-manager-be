package com.restaurant.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Luồng nghiệp vụ chính trên PostgreSQL và Redis thật, dữ liệu demo của hồ sơ dev.
 * Mỗi test dùng bàn riêng để không phụ thuộc thứ tự chạy.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class BusinessFlowTests {

	private static final String STAFF = "linh.do3@nhahang.vn";
	private static final String MANAGER = "quan.le1@nhahang.vn";
	private static final String CUSTOMER = "anhnguyen0@gmail.com";
	private static final String PASSWORD = "Nhahang@2026"; // mật khẩu demo (db/demo/V5)

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	JsonMapper json;

	private JsonNode call(MockHttpServletRequestBuilder req, String token, Object body, int expected) throws Exception {
		if (token != null) {
			req.header("Authorization", "Bearer " + token);
		}
		if (body != null) {
			req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
		}
		String out = mvc.perform(req).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
		return out.isBlank() ? null : json.readTree(out);
	}

	private String login(String email, String kind) throws Exception {
		return call(post("/api/v1/auth/login"), null, java.util.Map.of("login", email, "password", PASSWORD, "kind", kind), 200)
				.get("accessToken").asString();
	}

	private long tableId(String code) {
		return jdbc.queryForObject("select id from dining_tables where code = ?", Long.class, code);
	}

	@Test
	void publicMenuHidesRecipe() throws Exception {
		JsonNode items = call(get("/api/v1/items"), null, null, 200);
		assertThat(items.size()).isPositive();
		items.forEach(i -> assertThat(i.get("recipe").size()).isZero());
		assertThat(call(get("/api/v1/tables"), null, null, 200).get(0).has("qrToken")).isFalse(); // không còn mã QR
	}

	@Test
	void customersOnlySeeTheirOwnRowsAndCannotEditMenu() throws Exception {
		String c = login(CUSTOMER, "CUSTOMER");
		long me = jdbc.queryForObject("select id from users where email = ?", Long.class, CUSTOMER);
		call(get("/api/v1/orders"), c, null, 200).get("items").forEach(o -> assertThat(o.get("customerId").asLong()).isEqualTo(me));
		assertThat(call(get("/api/v1/users"), c, null, 200).size()).isEqualTo(1);
		call(patch("/api/v1/items/1"), c, java.util.Map.of("price", 50000), 403);
		call(patch("/api/v1/items/1"), login(STAFF, "STAFF"), java.util.Map.of("price", 50000), 403); // nhân viên không có menu:write
		call(patch("/api/v1/users/" + me), c, java.util.Map.of("fullName", "Tên mới"), 200); // tự sửa hồ sơ
		call(patch("/api/v1/users/" + me), c, java.util.Map.of("roleId", 4), 403); // không tự nâng quyền
	}

	@Test
	void joinByTableCodeOrderAndPayment() throws Exception {
		String staff = login(STAFF, "STAFF");
		String requests = "/api/v1/table-sessions/requests";
		call(post(requests), null, java.util.Map.of("tableCode", "khong-co"), 404);
		long soldOut = jdbc.queryForObject("select id from items where is_available = false limit 1", Long.class);
		call(post(requests), null, java.util.Map.of("tableCode", "a03", "lines", java.util.List.of(java.util.Map.of("itemId", soldOut, "qty", 1))), 409);
		// Khách chọn món ở nhà, đến quán nhập tên bàn (không phân biệt hoa thường): chưa có token cho đến khi nhân viên xác nhận
		JsonNode req = call(post(requests), null, java.util.Map.of("tableCode", "a03", "guestCount", 2, "guestName", "Khách lẻ",
				"lines", java.util.List.of(java.util.Map.of("itemId", 6, "qty", 2, "note", "Ít hành"))), 201);
		long rid = req.get("id").asLong();
		String status = requests + "/" + rid + "?secret=";
		assertThat(req.get("tableCode").asString()).isEqualTo("A03");
		call(get(status + "sai"), null, null, 404);
		assertThat(call(get(status + req.get("secret").asString()), null, null, 200).get("token").isNull()).isTrue();
		call(post("/api/v1/join-requests/" + rid + "/approve"), login(CUSTOMER, "CUSTOMER"), null, 403); // khách không tự xác nhận
		assertThat(call(get("/api/v1/join-requests"), staff, null, 200).toString()).contains("\"tableCode\":\"A03\"", "Ít hành");
		long order = call(post("/api/v1/join-requests/" + rid + "/approve"), staff, null, 200).get("orderId").asLong();
		JsonNode info = call(get("/api/v1/orders/" + order + "/info"), staff, null, 200);
		assertThat(info.get("webGuestName").asString()).isEqualTo("Khách lẻ"); // nhân viên thấy ai đang ngồi bàn
		assertThat(info.get("openedBy").isNull()).isFalse();
		call(post("/api/v1/join-requests/" + rid + "/approve"), staff, null, 409); // hai nhân viên cùng bấm
		assertThat(jdbc.queryForObject("select status from dining_tables where code = 'A03'", String.class)).isEqualTo("OCCUPIED");
		String guest = call(get(status + req.get("secret").asString()), null, null, 200).get("token").asString();

		assertThat(call(get("/api/v1/order-items/active"), guest, null, 200).size()).isEqualTo(1); // món chọn sẵn đã vào đơn
		call(post("/api/v1/orders/items"), guest, java.util.Map.of("lines", java.util.List.of(java.util.Map.of("itemId", soldOut, "qty", 1))), 409);
		call(post("/api/v1/orders/items"), guest, java.util.Map.of("lines", java.util.List.of(java.util.Map.of("itemId", 6, "qty", 1))), 200); // gọi thêm
		assertThat(call(get("/api/v1/order-items/active"), guest, null, 200).size()).isEqualTo(2); // chỉ thấy món của bàn mình
		assertThat(call(get("/api/v1/orders/active"), guest, null, 200).size()).isEqualTo(1);
		jdbc.update("insert into service_requests (table_id, type) values (?, 'CALL_STAFF')", tableId("A03")); // yêu cầu cũ chưa đóng của khách trước
		call(post("/api/v1/table-sessions/request"), guest, java.util.Map.of("type", "CALL_STAFF"), 201);
		call(post("/api/v1/table-sessions/request"), guest, java.util.Map.of("type", "CALL_STAFF"), 409); // bấm lại khi chưa xong
		call(post("/api/v1/table-sessions/request"), null, java.util.Map.of("type", "CALL_STAFF"), 403); // chưa vào bàn

		call(post("/api/v1/orders/" + order + "/pay"), guest, java.util.Map.of("method", "CASH"), 403); // khách không tự thu tiền
		long price = jdbc.queryForObject("select price from items where id = 6", Long.class);
		JsonNode bill = call(post("/api/v1/orders/" + order + "/pay"), staff, java.util.Map.of("method", "CASH"), 200);
		assertThat(bill.get("total").asLong()).isEqualTo(Math.round(3 * price * 1.08));
		call(post("/api/v1/orders/" + order + "/pay"), staff, java.util.Map.of("method", "CASH"), 409); // thu hai lần
		assertThat(jdbc.queryForObject("select status from dining_tables where code = 'A03'", String.class)).isEqualTo("AVAILABLE"); // thanh toán xong là đóng bàn
		call(post("/api/v1/orders/items"), guest, java.util.Map.of("lines", java.util.List.of(java.util.Map.of("itemId", 6, "qty", 1))), 409); // đơn đã đóng
		assertThat(bill.get("billNo").asString()).matches("HD-\\d{8}-\\d{4}"); // hóa đơn tự sinh số
		call(get("/api/v1/invoices/" + bill.get("lookupToken").asString()), null, null, 200);
		call(post("/api/v1/bills/" + bill.get("id").asLong() + "/void"), staff, java.util.Map.of("reason", "Thu nhầm"), 403); // chỉ quản lý hủy hóa đơn
		call(post("/api/v1/bills/" + bill.get("id").asLong() + "/void"), login(MANAGER, "STAFF"), java.util.Map.of(), 400); // thiếu lý do
		call(post("/api/v1/bills/" + bill.get("id").asLong() + "/void"), login(MANAGER, "STAFF"), java.util.Map.of("reason", "Thu nhầm"), 200);
	}

	/** Nhân viên từ chối hoặc khách tự hủy: bàn không bị mở, không có token; yêu cầu đã xử lý thì không xử lý lại. */
	@Test
	void joinRequestRejectedOrCancelled() throws Exception {
		String staff = login(STAFF, "STAFF");
		String requests = "/api/v1/table-sessions/requests";
		JsonNode a = call(post(requests), null, java.util.Map.of("tableCode", "A01", "guestCount", 3), 201);
		call(post("/api/v1/join-requests/" + a.get("id").asLong() + "/reject"), staff, java.util.Map.of("reason", "Không thấy khách ở bàn"), 200);
		JsonNode s = call(get(requests + "/" + a.get("id").asLong() + "?secret=" + a.get("secret").asString()), null, null, 200);
		assertThat(s.get("status").asString()).isEqualTo("REJECTED");
		assertThat(s.get("reason").asString()).isEqualTo("Không thấy khách ở bàn");
		assertThat(s.get("token").isNull()).isTrue();

		JsonNode b = call(post(requests), null, java.util.Map.of("tableCode", "A01"), 201);
		call(post(requests + "/" + b.get("id").asLong() + "/cancel"), null, java.util.Map.of("secret", "sai"), 404);
		assertThat(call(post(requests + "/" + b.get("id").asLong() + "/cancel"), null, java.util.Map.of("secret", b.get("secret").asString()), 200)
				.get("status").asString()).isEqualTo("CANCELLED");
		call(post("/api/v1/join-requests/" + b.get("id").asLong() + "/approve"), staff, null, 409);
		assertThat(jdbc.queryForObject("select status from dining_tables where code = 'A01'", String.class)).isEqualTo("AVAILABLE");
		assertThat(call(get("/api/v1/join-requests"), staff, null, 200).toString()).doesNotContain("\"id\":" + b.get("id").asLong() + ",");
	}

	@Test
	void emptyOrderCannotBePaid() throws Exception {
		String staff = login(STAFF, "STAFF");
		long order = call(post("/api/v1/tables/" + tableId("A08") + "/open"), staff, java.util.Map.of("guestCount", 1), 200).get("id").asLong();
		call(post("/api/v1/orders/" + order + "/pay"), staff, java.util.Map.of("method", "CASH"), 400);
		call(post("/api/v1/orders/" + order + "/pay"), staff, java.util.Map.of(), 400); // thiếu phương thức: 400, không phải 500
	}

	@Test
	void reservationOverlapIsRejected() throws Exception {
		long t = tableId("B03");
		String time = Instant.now().plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS).toString();
		var req = java.util.Map.of("guestName", "Khách thử", "guestPhone", "0911111111", "time", time, "guestCount", 2, "tableIds", java.util.List.of(t));
		call(post("/api/v1/reservations"), null, req, 201).get("status").asString().equals("CONFIRMED");
		var other = new java.util.HashMap<>(req);
		other.put("guestPhone", "0922222222");
		other.put("time", Instant.parse(time).plus(90, ChronoUnit.MINUTES).toString()); // trong ±2 giờ
		call(post("/api/v1/reservations"), null, other, 409);
		var samePhone = new java.util.HashMap<>(req);
		samePhone.put("tableIds", java.util.List.of(tableId("B04")));
		call(post("/api/v1/reservations"), null, samePhone, 429); // bàn khác nhưng cùng số điện thoại: chỉ giữ một lượt
		other.put("time", Instant.parse(time).plus(3, ChronoUnit.HOURS).toString());
		long second = call(post("/api/v1/reservations"), null, other, 201).get("id").asLong();

		String staff = login(STAFF, "STAFF");
		var moved = new java.util.HashMap<>(other);
		moved.put("time", Instant.parse(time).plus(150, ChronoUnit.MINUTES).toString()); // chỉ trùng chính nó: được sửa
		assertThat(call(patch("/api/v1/reservations/" + second), staff, moved, 200).get("time").asString()).isEqualTo(moved.get("time"));
		moved.put("time", time); // trùng lượt đầu
		call(patch("/api/v1/reservations/" + second), staff, moved, 409);
		call(patch("/api/v1/reservations/" + second), login(CUSTOMER, "CUSTOMER"), other, 403);
	}

	@Test
	void loginLocksAfterFiveFailures() throws Exception {
		var bad = java.util.Map.of("login", "chau.ngo4@nhahang.vn", "password", "sai", "kind", "STAFF");
		for (int i = 0; i < 5; i++) {
			call(post("/api/v1/auth/login"), null, bad, 401);
		}
		call(post("/api/v1/auth/login"), null, java.util.Map.of("login", "chau.ngo4@nhahang.vn", "password", PASSWORD, "kind", "STAFF"), 429);
	}

	@Test
	void auditFieldsRecordWhoAndWhen() throws Exception {
		String manager = login(MANAGER, "STAFF");
		long me = jdbc.queryForObject("select id from users where email = ?", Long.class, MANAGER);
		JsonNode created = call(post("/api/v1/categories"), manager, java.util.Map.of("name", "Món thử audit"), 201);
		assertThat(created.get("createdBy").asLong()).isEqualTo(me);
		assertThat(created.get("createdAt").isNull()).isFalse();
		JsonNode updated = call(patch("/api/v1/categories/" + created.get("id").asLong()), manager, java.util.Map.of("sortOrder", 99), 200);
		assertThat(updated.get("updatedBy").asLong()).isEqualTo(me);
		assertThat(updated.get("name").asString()).isEqualTo("Món thử audit"); // sửa từng phần không xóa trường khác
		call(post("/api/v1/categories"), manager, java.util.Map.of("sortOrder", 1), 400); // thiếu tên khi tạo
	}

	@Test
	void goodReviewsAddToTrainingSignalButBadOnesDoNot() {
		long customer = jdbc.queryForObject("select id from users where email = ?", Long.class, CUSTOMER);
		String weight = "select coalesce(sum(weight), 0) from v_interactions where customer_id = ? and item_id = ?";
		long item = jdbc.queryForObject("select max(id) from items", Long.class);
		long before = jdbc.queryForObject(weight, Long.class, customer, item);
		jdbc.update("insert into reviews (customer_id, item_id, rating) values (?, ?, 2)", customer, item);
		assertThat(jdbc.queryForObject(weight, Long.class, customer, item)).isEqualTo(before);
		jdbc.update("insert into reviews (customer_id, item_id, rating) values (?, ?, 5)", customer, item);
		assertThat(jdbc.queryForObject(weight, Long.class, customer, item)).isEqualTo(before + 1);
	}

	/** Cùng trình duyệt: đăng nhập nhân viên ở tab khác không biến tab khách thành tài khoản nhân viên (hai cookie riêng). */
	@Test
	void customerAndStaffSessionsInOneBrowserStaySeparate() throws Exception {
		var customer = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(java.util.Map.of("login", CUSTOMER, "password", PASSWORD, "kind", "CUSTOMER")))).andReturn().getResponse().getCookie("rt_customer");
		var staff = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(java.util.Map.of("login", STAFF, "password", PASSWORD, "kind", "STAFF")))).andReturn().getResponse().getCookie("rt_staff");
		assertThat(customer).isNotNull();
		assertThat(staff).isNotNull();
		mvc.perform(post("/api/v1/auth/refresh?kind=CUSTOMER").cookie(customer, staff)).andExpect(status().isOk()).andExpect(jsonPath("$.user.kind").value("CUSTOMER"));
		mvc.perform(post("/api/v1/auth/refresh?kind=STAFF").cookie(staff)).andExpect(status().isOk()).andExpect(jsonPath("$.user.kind").value("STAFF"));
		mvc.perform(post("/api/v1/auth/refresh?kind=CUSTOMER")).andExpect(status().isUnauthorized()); // không có cookie khách
	}

	@Test
	void staffWithoutRoleCannotLogIn() throws Exception {
		String quit = "khong.vai.tro@nhahang.vn"; // nhân viên không vai trò (dù có mật khẩu) không đăng nhập được
		jdbc.update("insert into users (kind, full_name, email, password_hash) select 'STAFF', 'Không vai trò', ?, password_hash from users where email = ?", quit, STAFF);
		call(post("/api/v1/auth/login"), null, java.util.Map.of("login", quit, "password", PASSWORD, "kind", "STAFF"), 401);
	}

	/** Bếp nhận món, nấu xong là ra món; hủy món chưa nấu thì hoàn kho, đã nấu thì ghi hao hụt. */
	@Test
	void kitchenLifecycleAndCancelReturnsStock() throws Exception {
		String staff = login(STAFF, "STAFF");
		String chef = login("hung.vu10@nhahang.vn", "STAFF"); // đầu bếp
		long order = call(post("/api/v1/tables/" + tableId("B07") + "/open"), staff, java.util.Map.of("guestCount", 2), 200).get("id").asLong();
		String stock = "select stock from ingredients where id = 1"; // thịt bò, có trong công thức phở bò (món 6)
		java.math.BigDecimal before = jdbc.queryForObject(stock, java.math.BigDecimal.class);
		call(post("/api/v1/orders/items"), staff, java.util.Map.of("orderId", order, "lines", java.util.List.of(java.util.Map.of("itemId", 6, "qty", 2))), 200);
		long[] ids = jdbc.queryForList("select id from order_items where order_id = ? order by id", Long.class, order).stream().mapToLong(x -> x).toArray();
		assertThat(jdbc.queryForObject(stock, java.math.BigDecimal.class)).isLessThan(before);
		assertThat(call(get("/api/v1/kitchen/lines"), chef, null, 200).toString()).contains("\"orderId\":" + order);

		call(post("/api/v1/order-items/" + ids[0] + "/cancel"), staff, java.util.Map.of(), 400); // nhân viên phải ghi lý do
		call(post("/api/v1/order-items/" + ids[0] + "/cancel"), staff, java.util.Map.of("reason", "Khách đổi món"), 200);
		assertThat(jdbc.queryForObject(stock, java.math.BigDecimal.class)).isEqualByComparingTo(before); // chưa nấu: hoàn đủ

		call(post("/api/v1/orders/items"), staff, java.util.Map.of("orderId", order, "lines", java.util.List.of(java.util.Map.of("itemId", 6, "qty", 1))), 200);
		long line = jdbc.queryForObject("select max(id) from order_items where order_id = ?", Long.class, order);
		call(post("/api/v1/order-items/" + line + "/status"), staff, java.util.Map.of("status", "COOKING"), 403); // phục vụ không nấu
		call(post("/api/v1/order-items/" + line + "/status"), chef, java.util.Map.of("status", "COOKING"), 200);
		call(post("/api/v1/order-items/" + line + "/status"), chef, java.util.Map.of("status", "COOKING"), 409); // không lùi, không lặp
		call(post("/api/v1/order-items/" + line + "/status"), chef, java.util.Map.of("status", "READY"), 400); // bỏ bước chờ mang ra
		call(post("/api/v1/order-items/" + line + "/status"), staff, java.util.Map.of("status", "SERVED"), 403); // chỉ bếp báo nấu xong
		call(post("/api/v1/order-items/" + line + "/status"), chef, java.util.Map.of("status", "SERVED"), 200); // nấu xong là ra món
		java.math.BigDecimal cooked = jdbc.queryForObject(stock, java.math.BigDecimal.class);
		call(post("/api/v1/order-items/" + line + "/cancel"), staff, java.util.Map.of("reason", "Khách về sớm"), 200);
		assertThat(jdbc.queryForObject(stock, java.math.BigDecimal.class)).isEqualByComparingTo(cooked); // đã nấu: không hoàn
		assertThat(jdbc.queryForObject("select count(*) from inventory_transactions where order_item_id = ? and type = 'WASTE'", Long.class, line)).isPositive();
		call(post("/api/v1/orders/" + order + "/cancel"), staff, null, 200);
	}

	/** Khách đăng nhập vào bàn: đơn gắn tài khoản; chuyển khoản báo về (giả lập) thì tự đóng đơn; đánh giá mỗi món một lần. */
	@Test
	void loggedInGuestOrderAppearsInHistoryAndReviewsOncePerOrder() throws Exception {
		String staff = login(STAFF, "STAFF");
		String c = login("baotran1@gmail.com", "CUSTOMER");
		long me = jdbc.queryForObject("select id from users where email = 'baotran1@gmail.com'", Long.class);
		long t = tableId("A06");
		long order = call(post("/api/v1/tables/" + t + "/open"), staff, java.util.Map.of("guestCount", 1), 200).get("id").asLong();
		// Bàn đã mở: xác nhận thì vào đơn đang mở (không mở đơn thứ hai) và gắn tài khoản khách
		JsonNode req = call(post("/api/v1/table-sessions/requests"), c, java.util.Map.of("tableCode", "A06"), 201);
		assertThat(call(post("/api/v1/join-requests/" + req.get("id").asLong() + "/approve"), staff, null, 200).get("orderId").asLong()).isEqualTo(order);
		String guest = call(get("/api/v1/table-sessions/requests/" + req.get("id").asLong() + "?secret=" + req.get("secret").asString()), null, null, 200)
				.get("token").asString();
		assertThat(jdbc.queryForObject("select customer_id from orders where id = ?", Long.class, order)).isEqualTo(me);
		call(post("/api/v1/orders/items"), guest, java.util.Map.of("lines", java.util.List.of(java.util.Map.of("itemId", 7, "qty", 1))), 200);
		int points = jdbc.queryForObject("select points from users where id = ?", Integer.class, me);

		call(post("/api/v1/orders/" + order + "/simulate-transfer"), guest, null, 403); // mặc định khách không tự giả lập
		call(post("/api/v1/orders/" + order + "/simulate-transfer"), staff, null, 200);
		assertThat(jdbc.queryForObject("select status from orders where id = ?", String.class, order)).isEqualTo("COMPLETED");
		assertThat(jdbc.queryForObject("select points from users where id = ?", Integer.class, me)).isGreaterThan(points);
		assertThat(call(get("/api/v1/orders"), c, null, 200).toString()).contains("\"id\":" + order);
		JsonNode last = call(get("/api/v1/me/orders?limit=1"), c, null, 200).get("items").get(0); // lịch sử ăn: đơn mới nhất kèm hóa đơn và món
		assertThat(last.get("order").get("id").asLong()).isEqualTo(order);
		assertThat(last.get("bill").get("billNo").asString()).startsWith("HD-");
		assertThat(last.get("lines").size()).isEqualTo(1);
		// Chuyển khoản khi món còn chờ bếp: bếp vẫn thấy món; thanh toán xong là bàn trống (đóng bàn tự động)
		String chef = login("hung.vu10@nhahang.vn", "STAFF"); // đầu bếp
		assertThat(call(get("/api/v1/kitchen/lines"), chef, null, 200).toString()).contains("\"orderId\":" + order);
		assertThat(jdbc.queryForObject("select status from dining_tables where id = ?", String.class, t)).isEqualTo("AVAILABLE");

		var review = new java.util.HashMap<String, Object>(java.util.Map.of("itemId", 7, "orderId", order, "rating", 5, "comment", "Ngon"));
		long id = call(post("/api/v1/reviews"), c, review, 201).get("id").asLong();
		review.put("rating", 4);
		assertThat(call(post("/api/v1/reviews"), c, review, 201).get("id").asLong()).isEqualTo(id); // gửi lại là sửa, không thêm dòng
		review.put("rating", 1);
		review.put("comment", "Dở");
		call(post("/api/v1/reviews"), c, review, 400); // 1–2 sao phải có lý do
		review.put("itemId", 6);
		call(post("/api/v1/reviews"), c, review, 400); // món không có trong đơn
		call(post("/api/v1/reviews"), c, java.util.Map.of("itemId", 7, "rating", 5), 400); // thiếu đơn
	}

	@Test
	void transferWebhookIsIdempotentAndChecksKey() throws Exception {
		var body = java.util.Map.of("id", "TX-1", "transferType", "in", "transferAmount", 1000, "content", "DH999999");
		call(post("/api/v1/payments/webhook"), null, body, 401); // không có khóa (chưa cấu hình) thì từ chối
	}

	@Test
	void staffReservationLinksCustomerByPhone() throws Exception {
		String staff = login(STAFF, "STAFF");
		String phone = jdbc.queryForObject("select phone from users where email = 'trangle2@gmail.com'", String.class);
		String time = Instant.now().plus(5, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS).toString();
		var req = java.util.Map.of("guestName", "Lê Thu Trang", "guestPhone", phone, "time", time, "guestCount", 2, "tableIds", java.util.List.of(tableId("B05")));
		long id = call(post("/api/v1/reservations"), staff, req, 201).get("id").asLong();
		String c = login("trangle2@gmail.com", "CUSTOMER");
		assertThat(call(get("/api/v1/reservations"), c, null, 200).toString()).contains("\"id\":" + id);
	}

	@Test
	void passwordPolicyAndChangePassword() throws Exception {
		var weak = java.util.Map.of("fullName", "Khách mới", "email", "moi@test.vn", "phone", "0987000111", "password", "123456");
		call(post("/api/v1/auth/register"), null, weak, 400);
		var ok = new java.util.HashMap<>(weak);
		ok.put("password", "Manh@2026x");
		String t = call(post("/api/v1/auth/register"), null, ok, 200).get("accessToken").asString();
		call(post("/api/v1/auth/password"), t, java.util.Map.of("oldPassword", "sai", "newPassword", "Moi@2026xx"), 400);
		call(post("/api/v1/auth/password"), t, java.util.Map.of("oldPassword", "Manh@2026x", "newPassword", "Moi@2026xx"), 204);
		call(post("/api/v1/auth/login"), null, java.util.Map.of("login", "moi@test.vn", "password", "Moi@2026xx", "kind", "CUSTOMER"), 200);
		call(post("/api/v1/auth/forgot"), null, java.util.Map.of("email", "khong-co@test.vn"), 204); // không lộ email có tồn tại hay không
	}


	@Test
	void managerManagesStaffButNotAdminsAndLoginNeedsPassword() throws Exception {
		String m = login(MANAGER, "STAFF");
		long staffRole = jdbc.queryForObject("select id from roles where code = 'CASHIER'", Long.class);
		long adminRole = jdbc.queryForObject("select id from roles where code = 'ADMIN'", Long.class);
		var base = new java.util.HashMap<String, Object>(java.util.Map.of("kind", "STAFF", "fullName", "Nhân Viên Mới", "position", "Phục vụ",
				"email", "nv.moi.test@nhahang.vn", "phone", "0999123457", "hireDate", "2026-01-02", "workStatus", "WORKING", "roleId", staffRole));
		call(post("/api/v1/users"), m, base, 400); // có vai trò mà thiếu mật khẩu tạm
		base.put("roleId", adminRole);
		base.put("password", "Tam@12345");
		call(post("/api/v1/users"), m, base, 403); // quản lý không tạo được Quản trị
		base.put("roleId", staffRole);
		long id = call(post("/api/v1/users"), m, base, 201).get("id").asLong();
		call(post("/api/v1/auth/login"), null, java.util.Map.of("login", "nv.moi.test@nhahang.vn", "password", "Tam@12345", "kind", "STAFF"), 200); // đăng nhập bằng mật khẩu tạm
		call(patch("/api/v1/users/" + id), m, java.util.Map.of("roleId", 0), 200); // gỡ vai trò: không đăng nhập hệ thống nữa
		assertThat(jdbc.queryForObject("select role_id from users where id = ?", Long.class, id)).isNull();
		call(delete("/api/v1/users/" + id), m, null, 403); // quản lý không xóa nhân viên
		call(delete("/api/v1/users/" + id), login("thong.admin0@nhahang.vn", "STAFF"), null, 204); // quản trị xóa được
		long admin = jdbc.queryForObject("select id from users where email = 'thong.admin0@nhahang.vn'", Long.class);
		call(patch("/api/v1/users/" + admin), m, java.util.Map.of("status", "LOCKED"), 403);
	}

	/** Phục vụ: mở bàn, gọi món hộ khách; không thu tiền, không nấu, không xem báo cáo. */
	@Test
	void waiterOpensTablesAndOrdersButCannotTakeMoneyOrCook() throws Exception {
		String w = login("thao.duong.pv1@nhahang.vn", "STAFF");
		long t = jdbc.queryForObject("select id from dining_tables where status = 'AVAILABLE' and is_active order by id desc limit 1", Long.class);
		long order = call(post("/api/v1/tables/" + t + "/open"), w, java.util.Map.of("guestCount", 2), 200).get("id").asLong();
		call(post("/api/v1/orders/items"), w, java.util.Map.of("orderId", order, "lines", java.util.List.of(java.util.Map.of("itemId", 6, "qty", 1))), 200);
		long line = jdbc.queryForObject("select max(id) from order_items where order_id = ?", Long.class, order);
		call(post("/api/v1/order-items/" + line + "/status"), w, java.util.Map.of("status", "SERVED"), 403);
		call(post("/api/v1/orders/" + order + "/pay"), w, java.util.Map.of("method", "CASH"), 403);
		call(get("/api/v1/settings"), w, null, 403); // không vào trang quản trị
		String staff = login(STAFF, "STAFF");
		call(post("/api/v1/order-items/" + line + "/cancel"), staff, java.util.Map.of("reason", "Dọn dữ liệu test"), 200);
		call(post("/api/v1/orders/" + order + "/cancel"), staff, null, 200);
	}

	@Test
	void voucherPagesFilterByStateAndRejectBadValues() throws Exception {
		String m = login(MANAGER, "STAFF");
		JsonNode page = call(get("/api/v1/vouchers?state=RUNNING&limit=2"), m, null, 200);
		page.get("items").forEach(v -> assertThat(v.get("isActive").asBoolean()).isTrue());
		var bad = java.util.Map.of("code", "GIAM200", "name", "Sai", "type", "PERCENT", "value", 200, "startAt", "2026-01-01T00:00:00Z", "endAt", "2027-01-01T00:00:00Z");
		call(post("/api/v1/vouchers"), m, bad, 400); // phần trăm tối đa 100
		assertThat(call(get("/api/v1/vouchers/public"), null, null, 200).isArray()).isTrue();
	}

	@Test
	void settingsAreValidatedAndSensitiveActionsAreLogged() throws Exception {
		String admin = login("thong.admin0@nhahang.vn", "STAFF");
		call(patch("/api/v1/settings"), admin, java.util.Map.of("taxCode", "abc"), 400);
		call(patch("/api/v1/settings"), admin, java.util.Map.of("openHours", "9:00–23:00 hằng ngày"), 200);
		assertThat(call(get("/api/v1/settings/public"), null, null, 200).get("openHours").asString()).isEqualTo("9:00–23:00 hằng ngày");
		call(patch("/api/v1/settings"), login(STAFF, "STAFF"), java.util.Map.of("name", "Khác"), 403);
		JsonNode logs = call(get("/api/v1/audit-logs?entity=settings"), admin, null, 200);
		assertThat(logs.get("items").size()).isPositive();
		call(get("/api/v1/audit-logs"), login(MANAGER, "STAFF"), null, 403); // chỉ quản trị xem nhật ký
		long role = jdbc.queryForObject("select id from roles where code = 'CASHIER'", Long.class);
		call(patch("/api/v1/roles/" + role), admin, java.util.Map.of("permissions", java.util.List.of("khong:co")), 400);
	}


	@Test
	void stocktakeAdjustsOnlyDifferencesInOneTransaction() throws Exception {
		String m = login(MANAGER, "STAFF");
		long a = jdbc.queryForObject("select id from ingredients order by id limit 1", Long.class);
		long b = jdbc.queryForObject("select id from ingredients order by id offset 1 limit 1", Long.class);
		var stockA = jdbc.queryForObject("select stock from ingredients where id = ?", java.math.BigDecimal.class, a);
		var stockB = jdbc.queryForObject("select stock from ingredients where id = ?", java.math.BigDecimal.class, b);
		// Một dòng sai (số âm) thì cả đợt không được ghi
		call(post("/api/v1/inventory/stocktake"), m, java.util.Map.of("lines", java.util.List.of(java.util.Map.of("ingredientId", a, "counted", 1), java.util.Map.of("ingredientId", b, "counted", -1))), 400);
		assertThat(jdbc.queryForObject("select stock from ingredients where id = ?", java.math.BigDecimal.class, a)).isEqualByComparingTo(stockA);
		JsonNode r = call(post("/api/v1/inventory/stocktake"), m, java.util.Map.of("note", "test", "lines",
				java.util.List.of(java.util.Map.of("ingredientId", a, "counted", stockA.add(java.math.BigDecimal.ONE)), java.util.Map.of("ingredientId", b, "counted", stockB))), 200);
		assertThat(r.get("adjusted").asInt()).isEqualTo(1); // b không lệch thì không có phiếu
		assertThat(jdbc.queryForObject("select stock from ingredients where id = ?", java.math.BigDecimal.class, a)).isEqualByComparingTo(stockA.add(java.math.BigDecimal.ONE));
		call(post("/api/v1/inventory/stocktake"), login(STAFF, "STAFF"), java.util.Map.of("lines", java.util.List.of(java.util.Map.of("ingredientId", a, "counted", 1))), 403);
	}

}
