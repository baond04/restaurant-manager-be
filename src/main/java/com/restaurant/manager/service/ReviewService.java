package com.restaurant.manager.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.restaurant.manager.dto.request.ReviewQuery;
import com.restaurant.manager.dto.request.ReviewRequest;
import com.restaurant.manager.dto.response.CursorPage;
import com.restaurant.manager.dto.response.ReviewResponse;
import com.restaurant.manager.dto.response.ReviewRowResponse;
import com.restaurant.manager.entity.Review;
import com.restaurant.manager.exception.ApiException;
import com.restaurant.manager.repository.KeysetQuery;
import com.restaurant.manager.repository.OrderItemRepository;
import com.restaurant.manager.repository.ReviewRepository;
import com.restaurant.manager.security.CurrentUser;
import com.restaurant.manager.security.TokenStore;

/**
 * Đánh giá món. Chống spam:
 * - chỉ đánh giá món có trong đơn đã thanh toán của chính mình (theo orderId);
 * - mỗi món trong mỗi đơn một đánh giá (unique trong DB); gửi lại trong 7 ngày là sửa, sau 7 ngày thì khóa;
 * - tối đa 10 lần gửi mỗi ngày; chấm 1–2 sao phải viết lý do ít nhất 10 ký tự; chặn từ cấm và nội dung lặp ký tự.
 * Quản lý ẩn đánh giá vi phạm và trả lời đánh giá.
 */
@Service
public class ReviewService {

	private static final Duration EDIT_WINDOW = Duration.ofDays(7);
	private static final Set<String> BANNED = Set.of("dm", "đm", "vcl", "vkl", "cc", "đéo", "địt", "lồn", "cặc", "ngu như", "http://", "https://");

	private final ReviewRepository reviews;
	private final OrderItemRepository orderItems;
	private final TokenStore tokens;

	private final JdbcTemplate jdbc;
	private final Lookups lookups;

	public ReviewService(ReviewRepository reviews, OrderItemRepository orderItems, TokenStore tokens, JdbcTemplate jdbc, Lookups lookups) {
		this.jdbc = jdbc;
		this.lookups = lookups;
		this.reviews = reviews;
		this.orderItems = orderItems;
		this.tokens = tokens;
	}

	/** Đánh giá mới nhất trước, phân trang theo con trỏ. Người không kiểm duyệt chỉ thấy đánh giá đang hiện. */
	@Transactional(readOnly = true)
	public CursorPage<ReviewRowResponse> page(ReviewQuery f, String cursor, Integer limit) {
		Boolean hidden = CurrentUser.get().can("review:moderate") ? f.hidden() : Boolean.FALSE;
		var s = new KeysetQuery("reviews r join users u on u.id = r.customer_id", "r.created_at", "r.id", true).and("r.item_id = ?", f.itemId())
				.in("r.rating", f.rating()).and("r.hidden = ?", hidden).and("r.created_at >= ?", f.from()).and("r.created_at < ?", f.to())
				.search(f.q(), "r.comment", "u.full_name").fetch(jdbc, cursor, limit);
		List<Review> rows = s.inOrder(reviews.findAllById(s.ids()), Review::getId);
		var names = lookups.userNames(rows.stream().map(Review::getCustomerId).toList());
		return new CursorPage<>(rows.stream().map(r -> ReviewRowResponse.of(r, names.get(r.getCustomerId()))).toList(), s.nextCursor());
	}

	/** Tạo, hoặc sửa nếu món này trong đơn này đã được đánh giá (trong 7 ngày). */
	@Transactional
	public ReviewResponse create(ReviewRequest req) {
		CurrentUser p = CurrentUser.get();
		if (!p.isCustomer()) {
			throw ApiException.forbidden();
		}
		if (req.orderId() == null) {
			throw ApiException.badRequest("Thiếu đơn: chỉ đánh giá món trong một lần ăn cụ thể");
		}
		if (!orderItems.customerOrderedIn(req.orderId(), p.userId(), req.itemId())) {
			throw ApiException.badRequest("Chỉ đánh giá được món bạn đã gọi trong đơn đã thanh toán");
		}
		String comment = req.comment() == null ? "" : req.comment().trim();
		checkContent(req.rating(), comment);
		tokens.limit("review", String.valueOf(p.userId()), 10, Duration.ofDays(1), "Mỗi ngày gửi tối đa 10 đánh giá");
		Review e = reviews.findByCustomerIdAndOrderIdAndItemId(p.userId(), req.orderId(), req.itemId()).orElse(null);
		if (e != null && e.getCreatedAt().plus(EDIT_WINDOW).isBefore(Instant.now())) {
			throw ApiException.conflict("Đánh giá chỉ sửa được trong 7 ngày");
		}
		if (e == null) {
			e = new Review();
			e.setCustomerId(p.userId());
			e.setOrderId(req.orderId());
			e.setItemId(req.itemId());
			e.setHidden(false);
		}
		e.setRating(req.rating());
		e.setComment(comment.isEmpty() ? null : comment);
		return ReviewResponse.of(reviews.save(e));
	}

	/** Quản lý chỉ đổi cờ ẩn, không sửa nội dung của khách. */
	@Transactional
	public ReviewResponse setHidden(long id, boolean hidden) {
		CurrentUser.get().require("review:moderate");
		Review e = Repos.find(reviews, id);
		e.setHidden(hidden);
		return ReviewResponse.of(e);
	}

	@Transactional
	public ReviewResponse reply(long id, String text) {
		CurrentUser p = CurrentUser.get();
		p.require("review:moderate");
		Review e = Repos.find(reviews, id);
		e.setReply(text == null || text.isBlank() ? null : text.trim());
		e.setRepliedBy(e.getReply() == null ? null : p.userId());
		e.setRepliedAt(e.getReply() == null ? null : Instant.now());
		return ReviewResponse.of(e);
	}

	static void checkContent(Integer rating, String comment) {
		if (rating != null && rating <= 2 && comment.length() < 10) {
			throw ApiException.badRequest("Chấm 1–2 sao, vui lòng cho biết lý do (ít nhất 10 ký tự)");
		}
		String lower = " " + comment.toLowerCase(Locale.ROOT) + " ";
		for (String w : BANNED) {
			if (lower.matches("(?s).*[^\\p{L}]" + java.util.regex.Pattern.quote(w) + "[^\\p{L}].*") || w.startsWith("http") && lower.contains(w)) {
				throw ApiException.badRequest("Nội dung có từ ngữ không phù hợp hoặc đường link");
			}
		}
		if (comment.matches("(?s).*(.)\\1{6,}.*")) {
			throw ApiException.badRequest("Nội dung lặp ký tự, vui lòng viết lại");
		}
	}

}
