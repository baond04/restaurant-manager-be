package com.restaurant.manager.dto.response;

/** Số đếm trên menu nhân viên; null khi vai trò không được xem mục đó. */
public record NavCountsResponse(Long service, Long kitchen, Long reservations, Long bills) {
}
