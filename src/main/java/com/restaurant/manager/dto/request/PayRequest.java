package com.restaurant.manager.dto.request;

/** Thu ngân thu tiền. customerPhone: gắn khách có tài khoản để tích điểm. */
public record PayRequest(Long voucherId, Integer pointsUsed, String method, String customerPhone) {
}
