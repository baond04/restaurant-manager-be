package com.restaurant.manager.dto.response;

import java.util.List;

/** Một trang của danh sách phân trang theo con trỏ. nextCursor null là đã hết; gửi lại nextCursor để lấy trang sau. */
public record CursorPage<T>(List<T> items, String nextCursor) {
}
