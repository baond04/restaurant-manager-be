package com.restaurant.manager.dto.response;

import java.time.Instant;

import com.restaurant.manager.entity.Item;
import com.restaurant.manager.entity.OrderItem;

/** Một món trên màn hình bếp. */
public record KitchenLineResponse(Long id, Long orderId, String tableCode, Long itemId, String itemName, Integer qty, String note, String status,
		Instant createdAt, Instant statusAt, Integer prepMinutes) {

	public static KitchenLineResponse of(OrderItem l, String tableCode, Item item) {
		return new KitchenLineResponse(l.getId(), l.getOrderId(), tableCode, l.getItemId(), item.getName(), l.getQty(), l.getNote(), l.getStatus(),
				l.getCreatedAt(), l.getStatusAt(), item.getPrepMinutes());
	}

}
