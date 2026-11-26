package com.restaurant.manager.controller;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.restaurant.manager.dto.request.OnCreate;
import com.restaurant.manager.dto.request.ReviewRequest;
import com.restaurant.manager.dto.request.ReviewQuery;
import com.restaurant.manager.dto.response.CursorPage;
import com.restaurant.manager.dto.response.ReviewResponse;
import com.restaurant.manager.dto.response.ReviewRowResponse;
import com.restaurant.manager.service.ReviewService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Đánh giá món")
@RestController
@RequestMapping("/api/v1")
public class ReviewController {

	private final ReviewService reviews;

	public ReviewController(ReviewService reviews) {
		this.reviews = reviews;
	}

	@Operation(summary = "Đánh giá mới nhất trước, phân trang theo con trỏ")
	@GetMapping("/reviews")
	public CursorPage<ReviewRowResponse> list(ReviewQuery query, @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return reviews.page(query, cursor, limit);
	}

	@Operation(summary = "Đánh giá công khai của một món, phân trang theo con trỏ")
	@GetMapping("/items/{id}/reviews")
	public CursorPage<ReviewRowResponse> forItem(@PathVariable long id, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return reviews.page(new ReviewQuery(id, null, false, null, null, null), cursor, limit);
	}

	@Operation(summary = "Đánh giá món trong một đơn đã thanh toán; gửi lại trong 7 ngày là sửa")
	@PostMapping("/reviews")
	@ResponseStatus(HttpStatus.CREATED)
	public ReviewResponse create(@Validated(OnCreate.class) @RequestBody ReviewRequest req) {
		return reviews.create(req);
	}

	@PatchMapping("/reviews/{id}/visibility")
	public ReviewResponse visibility(@PathVariable long id, @RequestBody Map<String, Boolean> body) {
		return reviews.setHidden(id, Boolean.TRUE.equals(body.get("hidden")));
	}

	@Operation(summary = "Quản lý trả lời đánh giá (để trống là xóa trả lời)")
	@PostMapping("/reviews/{id}/reply")
	public ReviewResponse reply(@PathVariable long id, @RequestBody Map<String, String> body) {
		return reviews.reply(id, body.get("reply"));
	}

}
