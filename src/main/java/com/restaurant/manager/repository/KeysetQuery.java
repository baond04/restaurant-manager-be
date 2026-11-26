package com.restaurant.manager.repository;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;

import com.restaurant.manager.exception.ApiException;

/**
 * Phân trang theo con trỏ (keyset), không dùng OFFSET.
 * <pre>
 * select id, sort_col from ... where [bộ lọc] and (sort_col, id) &lt; (:giá trị, :id của dòng cuối trang trước)
 * order by sort_col desc, id desc limit n + 1
 * </pre>
 * Cần index (cột lọc bằng "=", sort_col, id) để PostgreSQL nhảy thẳng tới con trỏ (migration V6): trang nào cũng tốn như trang đầu.
 * Lấy dư một dòng để biết còn trang sau không. Con trỏ là base64 của "thời điểm|id", client chỉ gửi lại, không cần hiểu.
 */
public final class KeysetQuery {

	public static final int DEFAULT_LIMIT = 20;
	public static final int MAX_LIMIT = 100;

	private final String from;
	private final String sortCol;
	private final String idCol;
	private final boolean desc;
	private boolean textId;
	private final List<String> where = new ArrayList<>();
	private final List<Object> args = new ArrayList<>();

	/** from: phần sau FROM (bảng và join); sortCol, idCol: cột sắp xếp (timestamptz) và khóa chính. */
	public KeysetQuery(String from, String sortCol, String idCol, boolean desc) {
		this.from = from;
		this.sortCol = sortCol;
		this.idCol = idCol;
		this.desc = desc;
	}

	/** Khóa chính dạng chuỗi (ví dụ chat_sessions.id): dùng Slice.textIds() thay cho ids(). */
	public KeysetQuery textId() {
		this.textId = true;
		return this;
	}

	/** Thêm điều kiện; bỏ qua nếu một giá trị là null hoặc chuỗi rỗng (bộ lọc không chọn). */
	public KeysetQuery and(String condition, Object... values) {
		for (Object v : values) {
			if (v == null || v instanceof String s && s.isBlank()) {
				return this;
			}
		}
		where.add(condition);
		for (Object v : values) {
			args.add(v instanceof Instant i ? OffsetDateTime.ofInstant(i, ZoneOffset.UTC) : v);
		}
		return this;
	}

	/** column in (...); danh sách rỗng hoặc null thì bỏ qua. */
	public KeysetQuery in(String column, Collection<?> values) {
		if (values == null || values.isEmpty()) {
			return this;
		}
		where.add(column + " in (" + String.join(", ", values.stream().map(v -> "?").toList()) + ")");
		args.addAll(values);
		return this;
	}

	/** Tìm gần đúng không phân biệt hoa thường trên nhiều cột: (c1 ilike ? or c2 ilike ?). */
	public KeysetQuery search(String text, String... columns) {
		if (text == null || text.isBlank()) {
			return this;
		}
		String like = "%" + text.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
		where.add("(" + String.join(" or ", java.util.Arrays.stream(columns).map(c -> c + " ilike ?").toList()) + ")");
		for (int i = 0; i < columns.length; i++) {
			args.add(like);
		}
		return this;
	}

	/** Tổng hợp trên cùng bộ lọc (không phân trang), ví dụ "count(*), coalesce(sum(b.total), 0)". */
	public <T> T aggregate(JdbcTemplate jdbc, String select, org.springframework.jdbc.core.RowMapper<T> mapper) {
		String sql = "select " + select + " from " + from + (where.isEmpty() ? "" : " where " + String.join(" and ", where));
		return jdbc.queryForObject(sql, mapper, args.toArray());
	}

	/** Id của một trang theo thứ tự, và con trỏ trang sau (null là hết). */
	public record Slice(List<String> textIds, String nextCursor) {

		public List<Long> ids() {
			return textIds.stream().map(Long::valueOf).toList();
		}

		/** Sắp các entity vừa nạp bằng findAllById theo đúng thứ tự id của trang. */
		public <E, K> List<E> inOrder(Iterable<E> rows, Function<E, K> id) {
			Map<String, Integer> pos = new java.util.HashMap<>();
			for (int i = 0; i < textIds.size(); i++) {
				pos.put(textIds.get(i), i);
			}
			var out = new ArrayList<E>();
			rows.forEach(out::add);
			out.sort(Comparator.comparing(e -> pos.get(String.valueOf(id.apply(e)))));
			return out;
		}
	}

	public Slice fetch(JdbcTemplate jdbc, String cursor, Integer limit) {
		int n = limit == null ? DEFAULT_LIMIT : Math.max(1, Math.min(MAX_LIMIT, limit));
		var conds = new ArrayList<>(where);
		var params = new ArrayList<>(args);
		if (cursor != null && !cursor.isBlank()) {
			var c = decode(cursor);
			conds.add("(" + sortCol + ", " + idCol + ") " + (desc ? "<" : ">") + " (?, ?)");
			params.add(OffsetDateTime.ofInstant(c.at(), ZoneOffset.UTC));
			params.add(textId ? c.id() : Long.valueOf(c.id()));
		}
		String dir = desc ? " desc" : " asc";
		String sql = "select " + idCol + ", " + sortCol + " from " + from + (conds.isEmpty() ? "" : " where " + String.join(" and ", conds))
				+ " order by " + sortCol + dir + ", " + idCol + dir + " limit " + (n + 1);
		var rows = jdbc.query(sql, (rs, i) -> new Cursor(rs.getObject(2, OffsetDateTime.class).toInstant(), rs.getString(1)), params.toArray());
		boolean more = rows.size() > n;
		var page = more ? rows.subList(0, n) : rows;
		return new Slice(page.stream().map(Cursor::id).collect(Collectors.toList()), more ? encode(page.get(n - 1)) : null);
	}

	record Cursor(Instant at, String id) {
	}

	static String encode(Cursor c) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString((c.at() + "|" + c.id()).getBytes(StandardCharsets.UTF_8));
	}

	static Cursor decode(String s) {
		try {
			String[] p = new String(Base64.getUrlDecoder().decode(s), StandardCharsets.UTF_8).split("\\|");
			if (p.length != 2 || p[1].isBlank()) {
				throw new IllegalArgumentException();
			}
			return new Cursor(Instant.parse(p[0]), p[1]);
		} catch (RuntimeException e) {
			throw ApiException.badRequest("Con trỏ trang không hợp lệ");
		}
	}

}
