package com.restaurant.manager.dto.request;

/** Mở bàn; customerEmail hoặc customerPhone gắn khách có tài khoản vào đơn. */
public record OpenTableRequest(Integer guestCount, Long reservationId, Long customerId, String customerPhone, String customerEmail) {
}
