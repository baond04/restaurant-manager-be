package com.restaurant.manager.dto.request;

import java.util.List;

/** Gọi món: orderId hoặc tableId (nhân viên), không có cả hai là đơn mang đi; khách tại bàn lấy đơn từ token. */
public record AddItemsRequest(Long orderId, Long tableId, String type, List<OrderLineRequest> lines, String source) {
}
