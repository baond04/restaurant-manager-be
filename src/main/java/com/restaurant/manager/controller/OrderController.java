package com.restaurant.manager.controller;

import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.restaurant.manager.dto.request.AddItemsRequest;
import com.restaurant.manager.dto.request.OpenTableRequest;
import com.restaurant.manager.dto.request.OrderQuery;
import com.restaurant.manager.dto.request.PhoneRequest;
import com.restaurant.manager.dto.request.ReasonRequest;
import com.restaurant.manager.dto.request.StatusRequest;
import com.restaurant.manager.dto.response.CursorPage;
import com.restaurant.manager.dto.response.KitchenLineResponse;
import com.restaurant.manager.dto.response.OrderHistoryResponse;
import com.restaurant.manager.dto.response.OrderItemResponse;
import com.restaurant.manager.dto.response.OrderResponse;
import com.restaurant.manager.service.MyOrdersService;
import com.restaurant.manager.service.OrderService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Phiên bàn và gọi món")
@RestController
@RequestMapping("/api/v1")
public class OrderController {

	private final OrderService orders;
	private final MyOrdersService myOrders;

	public OrderController(OrderService orders, MyOrdersService myOrders) {
		this.myOrders = myOrders;
		this.orders = orders;
	}

	@Operation(summary = "Đơn mới nhất trước, phân trang theo con trỏ")
	@GetMapping("/orders")
	public CursorPage<OrderResponse> orders(OrderQuery query, @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return orders.page(query, cursor, limit);
	}

	@Operation(summary = "Ai đang ngồi bàn: giờ mở, người mở, khách có tài khoản, lượt đặt bàn, tên khách vào bàn trên web")
	@GetMapping("/orders/{id}/info")
	public OrderService.OrderInfo info(@PathVariable long id) {
		return orders.info(id);
	}

	@Operation(summary = "Đơn đang phục vụ (nhân viên: mọi đơn đang mở; khách tại bàn: đơn của bàn mình)")
	@GetMapping("/orders/active")
	public List<OrderResponse> activeOrders() {
		return orders.active();
	}

	@Operation(summary = "Lịch sử ăn của khách đang đăng nhập: đơn, hóa đơn, món, đánh giá; phân trang theo con trỏ")
	@GetMapping("/me/orders")
	public CursorPage<OrderHistoryResponse> myOrders(@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return myOrders.page(cursor, limit);
	}

	@Operation(summary = "Món của các đơn đang phục vụ")
	@GetMapping("/order-items/active")
	public List<OrderItemResponse> activeLines() {
		return orders.activeLines();
	}

	@Operation(summary = "Mở bàn: tạo đơn đang mở (phiên bàn)")
	@PostMapping("/tables/{id}/open")
	public OrderResponse open(@PathVariable long id, @RequestBody OpenTableRequest req) {
		return orders.open(id, req.guestCount() == null ? 1 : req.guestCount(), req.reservationId(), req.customerId(), req.customerPhone(),
				req.customerEmail());
	}

	@PostMapping("/orders/{id}/move")
	public OrderResponse move(@PathVariable long id, @RequestBody Map<String, Long> body) {
		return orders.move(id, body.get("toTableId"));
	}

	@Operation(summary = "Gọi món: nhân viên gọi hộ, hoặc khách tại bàn gọi vào đơn của mình")
	@PostMapping("/orders/items")
	public OrderResponse addItems(@RequestBody AddItemsRequest req) {
		return orders.addItems(req.orderId(), req.tableId(), req.type(), req.lines(), req.source());
	}

	@PostMapping("/orders/{id}/cancel")
	public OrderResponse cancel(@PathVariable long id) {
		return orders.cancel(id);
	}

	@Operation(summary = "Hủy món: nhân viên ghi lý do; khách tự hủy khi bếp chưa nhận. Chưa nấu thì hoàn kho, đã nấu thì ghi hao hụt")
	@PostMapping("/order-items/{id}/cancel")
	public OrderItemResponse cancelLine(@PathVariable long id, @RequestBody(required = false) ReasonRequest body) {
		return orders.cancelLine(id, body == null ? null : body.reason());
	}

	@Operation(summary = "Bếp: COOKING, READY; phục vụ: SERVED")
	@PostMapping("/order-items/{id}/status")
	public OrderItemResponse lineStatus(@PathVariable long id, @RequestBody StatusRequest body) {
		return orders.setLineStatus(id, body.status());
	}

	@Operation(summary = "Phục vụ xác nhận món đã ra để ẩn khỏi giao diện gọi món")
	@PostMapping("/order-items/{id}/confirm")
	public OrderItemResponse confirmLine(@PathVariable long id) {
		return orders.confirmLine(id);
	}

	@Operation(summary = "Phục vụ xác nhận tất cả món đã ra của đơn")
	@PostMapping("/orders/{id}/confirm-served")
	public List<OrderItemResponse> confirmOrderServed(@PathVariable long id) {
		return orders.confirmOrderServed(id);
	}

	@Operation(summary = "Màn hình bếp: món chưa mang ra của các đơn đang mở")
	@GetMapping("/kitchen/lines")
	public List<KitchenLineResponse> kitchen() {
		return orders.kitchen();
	}

	@Operation(summary = "Gắn khách có tài khoản vào đơn theo email hoặc số điện thoại")
	@PostMapping("/orders/{id}/customer")
	public OrderResponse attachCustomer(@PathVariable long id, @RequestBody PhoneRequest body) {
		return orders.attachCustomer(id, body == null ? null : body.phone(), body == null ? null : body.email());
	}


}
