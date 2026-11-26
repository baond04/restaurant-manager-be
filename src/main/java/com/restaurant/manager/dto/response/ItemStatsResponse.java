package com.restaurant.manager.dto.response;

/** Số phần đã bán (không tính món hủy) và điểm đánh giá trung bình (chỉ đánh giá đang hiện) của một món. */
public record ItemStatsResponse(long itemId, long sold, double ratingAvg, long ratingCount) {
}
