package com.restaurant.manager.service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.restaurant.manager.dto.response.BillRowResponse;
import com.restaurant.manager.dto.response.CursorPage;
import com.restaurant.manager.dto.response.OrderHistoryResponse;
import com.restaurant.manager.dto.response.OrderItemResponse;
import com.restaurant.manager.dto.response.OrderResponse;
import com.restaurant.manager.dto.response.ReviewResponse;
import com.restaurant.manager.entity.Order;
import com.restaurant.manager.exception.ApiException;
import com.restaurant.manager.repository.BillRepository;
import com.restaurant.manager.repository.KeysetQuery;
import com.restaurant.manager.repository.OrderItemRepository;
import com.restaurant.manager.repository.OrderRepository;
import com.restaurant.manager.repository.ReviewRepository;
import com.restaurant.manager.security.CurrentUser;

/** Lịch sử ăn của khách đang đăng nhập: chỉ đơn đã có hóa đơn, mới nhất trước, mỗi trang gói sẵn hóa đơn, món và đánh giá. */
@Service
public class MyOrdersService {

	private final OrderRepository orders;
	private final BillRepository bills;
	private final OrderItemRepository lines;
	private final ReviewRepository reviews;
	private final BillingService billing;
	private final JdbcTemplate jdbc;

	public MyOrdersService(OrderRepository orders, BillRepository bills, OrderItemRepository lines, ReviewRepository reviews, BillingService billing,
			JdbcTemplate jdbc) {
		this.orders = orders;
		this.bills = bills;
		this.lines = lines;
		this.reviews = reviews;
		this.billing = billing;
		this.jdbc = jdbc;
	}

	@Transactional(readOnly = true)
	public CursorPage<OrderHistoryResponse> page(String cursor, Integer limit) {
		CurrentUser p = CurrentUser.get();
		if (!p.isCustomer()) {
			throw ApiException.forbidden();
		}
		var s = new KeysetQuery("orders o join bills b on b.order_id = o.id", "o.opened_at", "o.id", true).and("o.customer_id = ?", p.userId())
				.fetch(jdbc, cursor, limit);
		List<Order> page = s.inOrder(orders.findAllById(s.ids()), Order::getId);
		Map<Long, BillRowResponse> billOf = billing.rows(bills.findByOrderIdIn(s.ids())).stream()
				.collect(Collectors.toMap(BillRowResponse::orderId, b -> b));
		var linesOf = lines.findByOrderIdIn(s.ids()).stream().collect(Collectors.groupingBy(l -> l.getOrderId()));
		var reviewsOf = reviews.findByCustomerIdAndOrderIdIn(p.userId(), s.ids()).stream().collect(Collectors.groupingBy(r -> r.getOrderId()));
		return new CursorPage<>(page.stream().map(o -> new OrderHistoryResponse(OrderResponse.of(o), billOf.get(o.getId()),
				linesOf.getOrDefault(o.getId(), List.of()).stream().map(OrderItemResponse::of).toList(),
				reviewsOf.getOrDefault(o.getId(), List.of()).stream().map(ReviewResponse::of).toList())).toList(), s.nextCursor());
	}

}
