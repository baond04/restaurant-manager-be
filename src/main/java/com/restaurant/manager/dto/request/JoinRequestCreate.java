package com.restaurant.manager.dto.request;

import java.util.List;

/** Khách xin vào bàn: tên bàn in trên bàn (ví dụ A03), số khách, tên gọi (khách không tài khoản), món chọn sẵn (có thể rỗng). */
public record JoinRequestCreate(String tableCode, Integer guestCount, String guestName, List<OrderLineRequest> lines) {
}
