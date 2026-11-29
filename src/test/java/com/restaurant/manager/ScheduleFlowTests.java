package com.restaurant.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Map;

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

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class ScheduleFlowTests {

	private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
	private static final String MANAGER = "quan.le1@nhahang.vn";
	private static final String CASHIER = "linh.do3@nhahang.vn";
	private static final String PASSWORD = "Nhahang@2026";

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

	private String login(String email) throws Exception {
		return call(post("/api/v1/auth/login"), null, Map.of("login", email, "password", PASSWORD, "kind", "STAFF"), 200)
				.get("accessToken").asString();
	}

	@Test
	void scheduleValidationClearAreaCopyWeekAndAttendance() throws Exception {
		String mgr = login(MANAGER);
		String cashier = login(CASHIER);
		long cashierId = jdbc.queryForObject("select id from users where email = ?", Long.class, CASHIER);
		long areaId = jdbc.queryForObject("select id from areas order by id limit 1", Long.class);
		long shiftId = jdbc.queryForObject("select id from shifts order by id limit 1", Long.class);

		// Tạo ca chồng giờ để kiểm tra chặn trùng giờ
		JsonNode overlapShift = call(post("/api/v1/shifts"), mgr, Map.of("name", "Ca test chồng", "start", "09:00", "end", "12:00"), 201);
		long overlapShiftId = overlapShift.get("id").asLong();

		LocalDate srcMonday = LocalDate.of(2027, 1, 4);
		LocalDate dstMonday = srcMonday.plusDays(7);

		// Tạo lịch có areaId, sau đó xóa areaId bằng clearArea=true
		JsonNode created = call(post("/api/v1/schedules"), mgr, Map.of(
				"employeeId", cashierId, "shiftId", shiftId, "areaId", areaId, "date", srcMonday.toString()), 201);
		long schedId = created.get("id").asLong();
		assertThat(created.get("areaId").asLong()).isEqualTo(areaId);

		JsonNode cleared = call(patch("/api/v1/schedules/" + schedId), mgr, Map.of(
				"shiftId", shiftId, "clearArea", true, "status", "SCHEDULED"), 200);
		assertThat(cleared.get("areaId").isNull()).isTrue();

		// Ca trùng khung giờ trong cùng ngày bị từ chối 409
		call(post("/api/v1/schedules"), mgr, Map.of(
				"employeeId", cashierId, "shiftId", overlapShiftId, "date", srcMonday.toString()), 409);

		// Thu ngân không có quyền xếp lịch hoặc chép tuần
		call(post("/api/v1/schedules/copy-week"), cashier, Map.of("targetWeekStart", dstMonday.toString()), 403);

		// Sao chép tuần sang tuần kế tiếp
		JsonNode copied = call(post("/api/v1/schedules/copy-week"), mgr, Map.of("targetWeekStart", dstMonday.toString()), 200);
		assertThat(copied.get("created").asInt()).isPositive();

		// Điểm danh nhanh & tổng hợp công tháng
		JsonNode att = call(post("/api/v1/schedules/" + schedId + "/attendance"), mgr, Map.of("status", "PRESENT"), 200);
		assertThat(att.get("status").asString()).isEqualTo("PRESENT");
		assertThat(att.get("checkInAt").isNull()).isFalse();

		String ym = YearMonth.from(srcMonday).toString();
		JsonNode summary = call(get("/api/v1/schedules/summary?month=" + ym), mgr, null, 200);
		assertThat(summary.isArray()).isTrue();
		boolean found = false;
		for (JsonNode row : summary) {
			if (row.get("employeeId").asLong() == cashierId) {
				found = true;
				assertThat(row.get("presentCount").asInt()).isGreaterThanOrEqualTo(1);
				assertThat(row.get("workedMinutes").asLong()).isPositive();
			}
		}
		assertThat(found).isTrue();

		// Dọn lịch vừa tạo để không ảnh hưởng test khác
		call(delete("/api/v1/schedules/" + schedId), mgr, null, 204);
		jdbc.update("delete from schedules where work_date between ? and ?", dstMonday, dstMonday.plusDays(6));
		call(delete("/api/v1/shifts/" + overlapShiftId), mgr, null, 204);
	}

	@Test
	void staffRequestRegisterLeaveAndApproveRejectFlow() throws Exception {
		String mgr = login(MANAGER);
		String cashier = login(CASHIER);
		long cashierId = jdbc.queryForObject("select id from users where email = ?", Long.class, CASHIER);
		long shiftId = jdbc.queryForObject("select id from shifts order by id limit 1", Long.class);
		long areaId = jdbc.queryForObject("select id from areas order by id limit 1", Long.class);
		LocalDate futureDay = LocalDate.now(VN).with(DayOfWeek.MONDAY).plusWeeks(3);

		// Nhân viên gửi yêu cầu đăng ký ca -> tự hủy
		JsonNode reg1 = call(post("/api/v1/schedule-requests"), cashier, Map.of(
				"type", "REGISTER", "date", futureDay.toString(), "shiftId", shiftId, "reason", "Muốn tăng ca"), 201);
		long reg1Id = reg1.get("id").asLong();
		assertThat(reg1.get("status").asString()).isEqualTo("PENDING");
		JsonNode cancelled = call(post("/api/v1/schedule-requests/" + reg1Id + "/cancel"), cashier, null, 200);
		assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");

		// Gửi lại và quản lý duyệt -> tự tạo lịch mới
		JsonNode reg2 = call(post("/api/v1/schedule-requests"), cashier, Map.of(
				"type", "REGISTER", "date", futureDay.toString(), "shiftId", shiftId, "reason", "Đăng ký ca sáng"), 201);
		long reg2Id = reg2.get("id").asLong();
		call(post("/api/v1/schedule-requests/" + reg2Id + "/approve"), cashier, Map.of("areaId", areaId), 403);
		JsonNode approvedReg = call(post("/api/v1/schedule-requests/" + reg2Id + "/approve"), mgr, Map.of("areaId", areaId), 200);
		assertThat(approvedReg.get("status").asString()).isEqualTo("APPROVED");
		long createdScheduleId = approvedReg.get("scheduleId").asLong();

		// Nhân viên xin nghỉ chính ca đó -> quản lý duyệt -> ca bị xóa khỏi lịch
		JsonNode leave = call(post("/api/v1/schedule-requests"), cashier, Map.of(
				"type", "LEAVE", "scheduleId", createdScheduleId, "reason", "Có việc gia đình"), 201);
		long leaveId = leave.get("id").asLong();
		JsonNode approvedLeave = call(post("/api/v1/schedule-requests/" + leaveId + "/approve"), mgr, null, 200);
		assertThat(approvedLeave.get("status").asString()).isEqualTo("APPROVED");
		Integer count = jdbc.queryForObject("select count(*) from schedules where id = ?", Integer.class, createdScheduleId);
		assertThat(count).isZero();

		// Từ chối yêu cầu đăng ký
		JsonNode reg3 = call(post("/api/v1/schedule-requests"), cashier, Map.of(
				"type", "REGISTER", "date", futureDay.plusDays(1).toString(), "shiftId", shiftId, "reason", "Đăng ký thêm"), 201);
		JsonNode rejected = call(post("/api/v1/schedule-requests/" + reg3.get("id").asLong() + "/reject"), mgr,
				Map.of("reason", "Đã đủ người"), 200);
		assertThat(rejected.get("status").asString()).isEqualTo("REJECTED");
		assertThat(rejected.get("rejectReason").asString()).isEqualTo("Đã đủ người");

		// Kiểm tra nhân viên chỉ thấy yêu cầu của mình
		JsonNode myReqs = call(get("/api/v1/schedule-requests"), cashier, null, 200);
		myReqs.forEach(r -> assertThat(r.get("employeeId").asLong()).isEqualTo(cashierId));
	}

}

