package com.restaurant.manager.dto.response;

import java.util.List;

/** Một lần ăn trong lịch sử của khách: đơn, hóa đơn, các món, và đánh giá khách đã viết cho đơn đó. */
public record OrderHistoryResponse(OrderResponse order, BillRowResponse bill, List<OrderItemResponse> lines, List<ReviewResponse> reviews) {
}
