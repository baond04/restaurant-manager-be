package com.restaurant.manager.controller;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.restaurant.manager.dto.request.JoinRequestCreate;
import com.restaurant.manager.dto.request.ReasonRequest;
import com.restaurant.manager.dto.request.SecretRequest;
import com.restaurant.manager.dto.response.JoinRequestRow;
import com.restaurant.manager.dto.response.JoinStatusResponse;
import com.restaurant.manager.service.JoinRequestService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Vào bàn bằng tên bàn")
@RestController
@RequestMapping("/api/v1")
public class JoinRequestController {

	private final JoinRequestService joins;

	public JoinRequestController(JoinRequestService joins) {
		this.joins = joins;
	}

	@Operation(summary = "Khách xin vào bàn (kèm món chọn sẵn), chờ nhân viên xác nhận; trả secret để hỏi trạng thái")
	@PostMapping("/table-sessions/requests")
	@ResponseStatus(HttpStatus.CREATED)
	public JoinStatusResponse create(@RequestBody JoinRequestCreate body) {
		return joins.create(body);
	}

	@Operation(summary = "Trạng thái yêu cầu; đã xác nhận thì kèm token phiên bàn")
	@GetMapping("/table-sessions/requests/{id}")
	public JoinStatusResponse status(@PathVariable long id, @RequestParam String secret) {
		return joins.status(id, secret);
	}

	@PostMapping("/table-sessions/requests/{id}/cancel")
	public JoinStatusResponse cancel(@PathVariable long id, @RequestBody SecretRequest body) {
		return joins.cancel(id, body.secret());
	}

	@Operation(summary = "Yêu cầu vào bàn đang chờ nhân viên xác nhận")
	@GetMapping("/join-requests")
	public List<JoinRequestRow> pending() {
		return joins.pending();
	}

	@Operation(summary = "Lịch sử yêu cầu vào bàn đã xử lý")
	@GetMapping("/join-requests/history")
	public List<JoinRequestRow> history() {
		return joins.history();
	}

	@PostMapping("/join-requests/{id}/approve")
	public JoinStatusResponse approve(@PathVariable long id, @RequestBody(required = false) java.util.Map<String, Integer> body) {
		return joins.approve(id, body == null ? null : body.get("guestCount"));
	}

	@PostMapping("/join-requests/{id}/reject")
	public JoinStatusResponse reject(@PathVariable long id, @RequestBody(required = false) ReasonRequest body) {
		return joins.reject(id, body == null ? null : body.reason());
	}

}
