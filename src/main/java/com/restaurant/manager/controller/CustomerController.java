package com.restaurant.manager.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.restaurant.manager.dto.request.CustomerQuery;
import com.restaurant.manager.dto.response.CursorPage;
import com.restaurant.manager.dto.response.CustomerRowResponse;
import com.restaurant.manager.service.CustomerService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Khách hàng")
@RestController
@RequestMapping("/api/v1/customers")
public class CustomerController {

	private final CustomerService customers;

	public CustomerController(CustomerService customers) {
		this.customers = customers;
	}

	@Operation(summary = "Khách hàng mới đăng ký trước, phân trang theo con trỏ; kèm lượt ăn và tổng chi")
	@GetMapping
	public CursorPage<CustomerRowResponse> list(CustomerQuery query, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return customers.page(query, cursor, limit);
	}

	@Operation(summary = "Một khách hàng (tên, điểm) để hiện ở bàn và lúc thanh toán")
	@GetMapping("/{id}")
	public CustomerRowResponse one(@PathVariable long id) {
		return customers.one(id);
	}

}
