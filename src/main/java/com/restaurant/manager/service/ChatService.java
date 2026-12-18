package com.restaurant.manager.service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.restaurant.manager.client.AiServiceClient;
import com.restaurant.manager.dto.response.ChatSessionResponse;
import com.restaurant.manager.entity.Area;
import com.restaurant.manager.entity.Category;
import com.restaurant.manager.entity.Ingredient;
import com.restaurant.manager.entity.ChatMessage;
import com.restaurant.manager.entity.ChatSession;
import com.restaurant.manager.entity.Tag;
import com.restaurant.manager.exception.ApiException;
import com.restaurant.manager.repository.AreaRepository;
import com.restaurant.manager.repository.CategoryRepository;
import com.restaurant.manager.repository.ChatMessageRepository;
import com.restaurant.manager.repository.ChatSessionRepository;
import com.restaurant.manager.repository.DiningTableRepository;
import com.restaurant.manager.repository.IngredientRepository;
import com.restaurant.manager.repository.ItemRepository;
import com.restaurant.manager.repository.TagRepository;
import com.restaurant.manager.repository.UserRepository;
import com.restaurant.manager.security.CurrentUser;

/**
 * Trợ lý hội thoại: ghép ngữ cảnh (thực đơn có trạng thái còn/hết, dị ứng của khách, bàn trống, thông tin nhà hàng, lịch sử) rồi gọi AI service.
 * AI service lỗi thì vẫn trả lời bằng món phổ biến đã lọc dị ứng và món hết, để trợ lý không ngừng hoạt động.
 */
@Service
public class ChatService {

	private static final Logger log = LoggerFactory.getLogger(ChatService.class);
	private static final int RATE_PER_MINUTE = 20; // bảo vệ hạn mức gọi LLM

	private final ChatSessionRepository sessions;
	private final ChatMessageRepository messages;
	private final ItemRepository items;
	private final IngredientRepository ingredients;
	private final CategoryRepository categories;
	private final TagRepository tags;
	private final DiningTableRepository tables;
	private final AreaRepository areas;
	private final UserRepository users;
	private final StringRedisTemplate redis;
	private final JdbcTemplate jdbc;
	private final Lookups lookups;
	private final AiServiceClient ai;
	private final SettingsService settings;

	public ChatService(ChatSessionRepository sessions, ChatMessageRepository messages, ItemRepository items, CategoryRepository categories,
			TagRepository tags, DiningTableRepository tables, AreaRepository areas, UserRepository users, StringRedisTemplate redis, JdbcTemplate jdbc,
			AiServiceClient ai, Lookups lookups, IngredientRepository ingredients, SettingsService settings) {
		this.settings = settings;
		this.lookups = lookups;
		this.ingredients = ingredients;
		this.sessions = sessions;
		this.messages = messages;
		this.items = items;
		this.categories = categories;
		this.tags = tags;
		this.tables = tables;
		this.areas = areas;
		this.users = users;
		this.redis = redis;
		this.jdbc = jdbc;
		this.ai = ai;
	}

	@Transactional
	public Map<String, Object> ask(String sessionId, String message) {
		if (message == null || message.isBlank() || message.length() > 500) {
			throw ApiException.badRequest("Câu hỏi từ 1 đến 500 ký tự");
		}
		CurrentUser p = CurrentUser.get();
		if (p.isStaff()) throw ApiException.forbidden();
		rateLimit(p);
		Long owner = p.isCustomer() ? p.userId() : null;
		ChatSession s = sessionId == null ? null : ownedSession(sessionId, p);
		if (s == null) { // Không gửi mã phiên: bắt đầu hội thoại độc lập
			s = new ChatSession();
			s.setId(UUID.randomUUID().toString());
			s.setCustomerId(owner);
			s.setOrderId(p.orderId());
			s.setTitle(message.length() > 120 ? message.substring(0, 120) : message);
			s = sessions.save(s);
		}
		var req = context(p, s, message);
		Map<String, Object> out;
		try {
			out = ai.chat(req);
		} catch (Exception e) {
			log.warn("AI service lỗi, dùng gợi ý dự phòng: {}", e.getMessage());
			out = fallback();
		}
		save(s, "USER", message, List.of(), null, null);
		@SuppressWarnings("unchecked")
		List<Number> ids = (List<Number>) out.getOrDefault("itemIds", List.of());
		Integer latency = out.get("latencyMs") instanceof Number n ? n.intValue() : null;
		save(s, "ASSISTANT", String.valueOf(out.get("reply")), ids, (String) out.get("intent"), latency);
		s.setTurns(s.getTurns() + 1);
		if (latency != null) {
			s.setLatencyMs(latency);
		}
		var res = new HashMap<>(out);
		res.put("sessionId", s.getId());
		return res;
	}

	@Transactional
	public void feedback(String sessionId, int value, boolean addedToCart) {
		ChatSession s = ownedSession(sessionId, CurrentUser.get());
		s.setFeedback(Integer.signum(value));
		if (addedToCart) {
			s.setAddedToCart(true);
		}
	}

	/** Khách có tài khoản chỉ truy cập phiên của mình. Phiên vãng lai dùng mã UUID và phạm vi đơn bàn nếu có. */
	private ChatSession ownedSession(String sessionId, CurrentUser p) {
		return sessions.findById(sessionId).filter(s -> p.isCustomer()
				? Objects.equals(s.getCustomerId(), p.userId())
				: !p.isStaff() && s.getCustomerId() == null && Objects.equals(s.getOrderId(), p.orderId()))
				.orElseThrow(() -> ApiException.notFound("Không tìm thấy cuộc trò chuyện"));
	}

	/** Lịch sử riêng của khách đăng nhập, phân trang bằng cơ chế dùng chung. */
	@Transactional(readOnly = true)
	public com.restaurant.manager.dto.response.CursorPage<ChatSessionResponse> mySessions(String cursor, Integer limit) {
		CurrentUser p = CurrentUser.get();
		if (!p.isCustomer()) throw ApiException.forbidden();
		var page = new com.restaurant.manager.repository.KeysetQuery("chat_sessions c", "coalesce(c.updated_at, c.created_at)", "c.id", true).textId()
				.and("c.customer_id = ?", p.userId()).fetch(jdbc, cursor, limit);
		var rows = page.inOrder(sessions.findAllById(page.textIds()), ChatSession::getId);
		return new com.restaurant.manager.dto.response.CursorPage<>(rows.stream().map(ChatSessionResponse::of).toList(), page.nextCursor());
	}

	/** Tải lại nội dung một phiên của khách đăng nhập. Không dùng quyền quản trị ai:view. */
	@Transactional(readOnly = true)
	public List<com.restaurant.manager.dto.response.ChatMessageResponse> myMessages(String sessionId) {
		CurrentUser p = CurrentUser.get();
		if (!p.isCustomer()) throw ApiException.forbidden();
		ownedSession(sessionId, p);
		return messages.findBySessionIdOrderByCreatedAtAscIdAsc(sessionId).stream()
				.map(com.restaurant.manager.dto.response.ChatMessageResponse::of).toList();
	}

	/** Hội thoại mới nhất trước, lọc ở máy chủ, phân trang theo con trỏ (bảng tăng theo mỗi lượt khách hỏi). */
	@Transactional(readOnly = true)
	public com.restaurant.manager.dto.response.CursorPage<ChatSessionResponse> sessions(com.restaurant.manager.dto.request.ChatQuery f, String cursor, Integer limit) {
		CurrentUser.get().require("ai:view");
		var s = new com.restaurant.manager.repository.KeysetQuery("chat_sessions c left join users u on u.id = c.customer_id", "c.created_at", "c.id", true).textId()
				.and("c.feedback = ?", f.feedback()).and("c.added_to_cart = ?", f.addedToCart()).and("c.created_at >= ?", f.from()).and("c.created_at < ?", f.to())
				.search(f.q(), "c.title", "u.full_name").fetch(jdbc, cursor, limit);
		var rows = s.inOrder(sessions.findAllById(s.textIds()), ChatSession::getId);
		var names = lookups.userNames(rows.stream().map(ChatSession::getCustomerId).toList());
		return new com.restaurant.manager.dto.response.CursorPage<>(rows.stream().map(x -> ChatSessionResponse.of(x, names.get(x.getCustomerId()))).toList(), s.nextCursor());
	}

	/** Toàn bộ tin nhắn của một hội thoại, cũ trước (quản lý xem lại để đánh giá chất lượng trả lời). */
	@Transactional(readOnly = true)
	public List<com.restaurant.manager.dto.response.ChatMessageResponse> messages(String sessionId) {
		CurrentUser.get().require("ai:view");
		return messages.findBySessionIdOrderByCreatedAtAscIdAsc(sessionId).stream().map(com.restaurant.manager.dto.response.ChatMessageResponse::of).toList();
	}

	public Map<String, Object> model() {
		try {
			return ai.health();
		} catch (Exception e) {
			return Map.of("status", "down", "error", "Không kết nối được AI service");
		}
	}

	/**
	 * Huấn luyện lại mô hình gợi ý GNN+GCL: tương tác từ lượt gọi món đã thanh toán và đánh giá tốt (view v_interactions),
	 * kèm thực đơn (danh mục, thẻ, nguyên liệu) để AI dựng nút thuộc tính của đồ thị khách–món–thuộc tính.
	 */
	@Transactional(readOnly = true)
	public Map<String, Object> retrain() {
		CurrentUser.get().require("ai:manage");
		try {
			return train();
		} catch (Exception e) {
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI service không phản hồi");
		}
	}

	/**
	 * AI service giữ mô hình trong RAM: hộp AI khởi động lại (hoặc mới chạy lần đầu) thì mô hình trống, trợ lý chỉ xếp theo
	 * thứ tự thực đơn. Mỗi phút hỏi /health; chưa có mô hình thì tự huấn luyện, không phải chờ quản lý bấm nút.
	 */
	@org.springframework.scheduling.annotation.Scheduled(initialDelay = 30_000, fixedDelay = 60_000)
	@Transactional(readOnly = true)
	public void trainIfEmpty() {
		try {
			if (ai.health().get("recommender") instanceof Map<?, ?> rec && !Boolean.TRUE.equals(rec.get("trained"))) {
				var meta = train();
				log.info("AI chưa có mô hình gợi ý, đã tự huấn luyện: {}", meta);
			}
		} catch (Exception e) {
			log.debug("AI service chưa sẵn sàng: {}", e.getMessage());
		}
	}

	private Map<String, Object> train() {
		List<Map<String, Object>> rows = jdbc.queryForList("select customer_id as \"customerId\", item_id as \"itemId\", weight from v_interactions");
		return ai.retrain(Map.of("interactions", rows, "items", menu()));
	}

	/**
	 * Thực đơn gửi sang AI: thẻ (Chay, Cay, Sống/tái, Có cồn, nguyên liệu chính) và nguyên liệu trong công thức (bảng recipe),
	 * để lọc dị ứng theo thành phần thật dù món thiếu thẻ.
	 */
	private List<Map<String, Object>> menu() {
		Map<Long, String> cats = categories.findAll().stream().collect(Collectors.toMap(Category::getId, Category::getName));
		Map<Long, String> tagNames = tags.findAll().stream().collect(Collectors.toMap(Tag::getId, Tag::getName));
		Map<Long, String> ingNames = ingredients.findAll().stream().collect(Collectors.toMap(Ingredient::getId, Ingredient::getName));
		return items.findByDeletedAtIsNullOrderById().stream()
				.map(i -> Map.<String, Object>of("id", i.getId(), "name", i.getName(), "description", Objects.requireNonNullElse(i.getDescription(), ""),
						"price", i.getPrice(), "category", cats.getOrDefault(i.getCategoryId(), ""),
						"tags", i.getTagIds().stream().map(tagNames::get).filter(Objects::nonNull).toList(),
						"ingredients", i.getRecipe().stream().map(r -> ingNames.get(r.getIngredientId())).filter(Objects::nonNull).distinct().toList(),
						"spicyLevel", i.getSpicyLevel(), "isAvailable", i.getIsAvailable()))
				.toList();
	}

	private Map<String, Object> context(CurrentUser p, ChatSession s, String message) {
		Map<Long, String> tagNames = tags.findAll().stream().collect(Collectors.toMap(Tag::getId, Tag::getName));
		var menu = menu();
		List<String> allergy = new ArrayList<>();
		if (p.isCustomer()) {
			users.findById(p.userId()).ifPresent(u -> u.getAllergyTagIds().forEach(t -> allergy.add(tagNames.get(t))));
		}
		Map<Long, String> areaNames = areas.findAll().stream().collect(Collectors.toMap(Area::getId, Area::getName));
		var free = tables.findAll().stream().filter(t -> "AVAILABLE".equals(t.getStatus()) && Boolean.TRUE.equals(t.getIsActive()))
				.sorted((a, b) -> b.getSeats() - a.getSeats()).limit(12) // bàn lớn trước: câu hỏi cho nhóm đông vẫn thấy bàn đủ chỗ
				.map(t -> t.getCode() + " (" + t.getSeats() + " chỗ, " + areaNames.get(t.getAreaId()) + ")").toList();
		// 40 tin (20 lượt khách): AI dựng lại ràng buộc của cả phiên từ mọi câu khách; prompt LLM tự cắt còn 8 tin gần nhất
		var history = messages.findTop40BySessionIdOrderByCreatedAtDesc(s.getId()).reversed().stream()
				.map(m -> Map.<String, Object>of("role", m.getRole(), "content", m.getContent(), "itemIds", ids(m.getItemIds()))).toList();
		var req = new HashMap<String, Object>();
		req.put("message", message);
		req.put("history", history);
		req.put("customerId", p.isCustomer() ? p.userId() : null);
		req.put("allergyTags", allergy);
		req.put("freeTables", free);
		req.put("menu", menu);
		// giờ mở cửa, địa chỉ, điện thoại, quy định ở trang Cài đặt: quản lý sửa trên web thì trợ lý trả lời theo ngay
		req.put("restaurantInfo", settings.publicInfo());
		return req;
	}

	private static Map<String, Object> fallback() {
		return Map.of("reply", "Trợ lý đang bận, bạn thử lại sau hoặc hỏi nhân viên giúp mình nhé.",
				"itemIds", List.of(), "intent", "KHAC", "llm", "fallback (AI service không phản hồi)");
	}

	private void save(ChatSession s, String role, String content, List<Number> itemIds, String intent, Integer latency) {
		var m = new ChatMessage();
		m.setSessionId(s.getId());
		m.setRole(role);
		m.setContent(content);
		m.setItemIds(itemIds.isEmpty() ? null : itemIds.stream().map(String::valueOf).collect(Collectors.joining(",")));
		m.setIntent(intent);
		m.setLatencyMs(latency);
		messages.save(m);
	}

	private static List<Long> ids(String csv) {
		return csv == null || csv.isBlank() ? List.of() : Arrays.stream(csv.split(",")).map(Long::valueOf).toList();
	}

	private void rateLimit(CurrentUser p) {
		String who = p.userId() != null ? "u" + p.userId() : p.orderId() != null ? "o" + p.orderId() : "anon";
		Long n = redis.opsForValue().increment("rl:chat:" + who);
		if (n != null && n == 1) {
			redis.expire("rl:chat:" + who, Duration.ofMinutes(1));
		}
		if (n != null && n > (who.equals("anon") ? RATE_PER_MINUTE * 5 : RATE_PER_MINUTE)) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Bạn hỏi nhanh quá, đợi một phút nhé");
		}
	}

}
