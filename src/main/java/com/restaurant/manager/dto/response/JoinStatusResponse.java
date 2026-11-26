package com.restaurant.manager.dto.response;

/**
 * Trạng thái yêu cầu vào bàn cho máy của khách. secret chỉ trả lúc tạo; token phiên bàn chỉ có khi đã xác nhận và đơn còn mở.
 */
public record JoinStatusResponse(Long id, String secret, String status, Long tableId, String tableCode, String reason, String token,
		Long orderId) {
}
