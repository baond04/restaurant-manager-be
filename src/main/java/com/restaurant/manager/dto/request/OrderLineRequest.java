package com.restaurant.manager.dto.request;

/** Một món trong lượt gọi món. */
public record OrderLineRequest(Long itemId, Integer qty, String note, String source) {
}
