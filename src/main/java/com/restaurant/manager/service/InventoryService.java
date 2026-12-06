package com.restaurant.manager.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.restaurant.manager.dto.request.IngredientRequest;
import com.restaurant.manager.dto.request.TxQuery;
import com.restaurant.manager.dto.response.CursorPage;
import com.restaurant.manager.dto.response.IngredientResponse;
import com.restaurant.manager.dto.response.InventoryTransactionResponse;
import com.restaurant.manager.entity.Ingredient;
import com.restaurant.manager.entity.InventoryTransaction;
import com.restaurant.manager.entity.Item;
import com.restaurant.manager.entity.OrderItem;
import com.restaurant.manager.exception.ApiException;
import com.restaurant.manager.repository.IngredientRepository;
import com.restaurant.manager.repository.InventoryTransactionRepository;
import com.restaurant.manager.repository.ItemRepository;
import com.restaurant.manager.repository.KeysetQuery;
import com.restaurant.manager.security.CurrentUser;
import com.restaurant.manager.websocket.RealtimePublisher;

/** Nguyên liệu và phiếu kho. Tồn kho chỉ đổi qua phiếu (nhập, xuất, điều chỉnh) hoặc khi gọi món (trừ theo công thức). */
@Service
public class InventoryService {

	private final IngredientRepository ingredients;
	private final InventoryTransactionRepository txs;
	private final ItemRepository items;

	private final JdbcTemplate jdbc;

	private final AuditService audit;
	private final RealtimePublisher realtime;

	public InventoryService(IngredientRepository ingredients, InventoryTransactionRepository txs, ItemRepository items, JdbcTemplate jdbc, AuditService audit,
			RealtimePublisher realtime) {
		this.audit = audit;
		this.realtime = realtime;
		this.jdbc = jdbc;
		this.ingredients = ingredients;
		this.txs = txs;
		this.items = items;
	}

	@Transactional(readOnly = true)
	public List<IngredientResponse> ingredients() {
		CurrentUser.get().requireAny(Set.of("inventory:view", "menu:write"));
		return ingredients.findAll().stream().map(IngredientResponse::of).toList();
	}

	@Transactional
	public IngredientResponse create(IngredientRequest req) {
		CurrentUser.get().require("inventory:write");
		var e = new Ingredient();
		req.applyTo(e);
		e = ingredients.save(e);
		if (req.stock() != null && req.stock().signum() > 0) { // tồn đầu kỳ đi qua phiếu nhập để sổ kho khớp tồn
			addTransaction(new TxRequest(e.getId(), "IMPORT", req.stock(), e.getCost(), "Tồn đầu kỳ"));
		}
		realtime.publish("/topic/inventory", "/topic/dashboard");
		return IngredientResponse.of(e);
	}

	@Transactional
	public IngredientResponse update(long id, IngredientRequest req) {
		CurrentUser.get().require("inventory:write");
		Ingredient e = Repos.find(ingredients, id);
		req.applyTo(e);
		realtime.publish("/topic/inventory", "/topic/dashboard");
		return IngredientResponse.of(e);
	}

	@Transactional
	public void delete(long id) {
		CurrentUser.get().require("inventory:write");
		if (items.usesIngredient(id)) {
			throw ApiException.conflict("Nguyên liệu đang dùng trong công thức món.");
		}
		ingredients.delete(Repos.find(ingredients, id));
		realtime.publish("/topic/inventory", "/topic/dashboard");
	}

	/** Phiếu kho mới nhất trước, phân trang theo con trỏ. */
	@Transactional(readOnly = true)
	public CursorPage<InventoryTransactionResponse> transactions(TxQuery f, String cursor, Integer limit) {
		CurrentUser.get().require("inventory:view");
		var s = new KeysetQuery("inventory_transactions x", "x.created_at", "x.id", true).and("x.created_at >= ?", f.from())
				.and("x.created_at < ?", f.to()).and("x.type = ?", f.type()).and("x.ingredient_id = ?", f.ingredientId()).fetch(jdbc, cursor, limit);
		return new CursorPage<>(s.inOrder(txs.findAllById(s.ids()), InventoryTransaction::getId).stream().map(InventoryTransactionResponse::of).toList(),
				s.nextCursor());
	}

	public record TxRequest(Long ingredientId, String type, BigDecimal qty, Long unitCost, String note) {
	}

	/** Một dòng kiểm kê: số đếm thực tế của một nguyên liệu. */
	public record CountLine(Long ingredientId, BigDecimal counted) {
	}

	public record StocktakeRequest(List<CountLine> lines, String note) {
	}

	/** Kết quả kiểm kê: số nguyên liệu lệch và tổng giá trị chênh lệch (âm là hao hụt). */
	public record StocktakeResult(int checked, int adjusted, long valueDiff) {
	}

	/**
	 * Kiểm kê: nhập số đếm thực tế của nhiều nguyên liệu cùng lúc. Dòng nào lệch tồn sổ sách thì tự tạo phiếu ADJUST
	 * bằng đúng phần chênh lệch (một giao dịch: lỗi một dòng thì không dòng nào được ghi), ghi nhật ký tổng hợp.
	 */
	@Transactional
	public StocktakeResult stocktake(StocktakeRequest req) {
		CurrentUser p = CurrentUser.get();
		p.require("inventory:write");
		if (req.lines() == null || req.lines().isEmpty()) {
			throw ApiException.badRequest("Chưa nhập số đếm nào");
		}
		if (req.lines().stream().map(CountLine::ingredientId).distinct().count() < req.lines().size()) {
			throw ApiException.badRequest("Mỗi nguyên liệu chỉ nhập một lần");
		}
		String note = "Kiểm kê" + (req.note() == null || req.note().isBlank() ? "" : ": " + req.note().trim());
		if (note.length() > 255) {
			throw ApiException.badRequest("Ghi chú tối đa 240 ký tự");
		}
		int adjusted = 0;
		long value = 0;
		var details = new ArrayList<String>();
		// Khóa theo thứ tự id để hai người kiểm kê cùng lúc không khóa chéo nhau
		for (CountLine l : req.lines().stream().sorted(java.util.Comparator.comparing(CountLine::ingredientId)).toList()) {
			if (l.counted() == null || l.counted().signum() < 0 || l.counted().compareTo(BigDecimal.valueOf(1_000_000)) > 0) {
				throw ApiException.badRequest("Số đếm phải từ 0 đến 1.000.000");
			}
			Ingredient ing = ingredients.lockById(l.ingredientId()).orElseThrow(() -> ApiException.notFound("Không tìm thấy nguyên liệu #" + l.ingredientId()));
			BigDecimal diff = l.counted().subtract(ing.getStock());
			if (diff.signum() == 0) {
				continue;
			}
			ing.setStock(l.counted());
			var tx = new InventoryTransaction();
			tx.setIngredientId(ing.getId());
			tx.setType("ADJUST");
			tx.setQty(diff);
			tx.setUnitCost(ing.getCost());
			tx.setNote(note);
			tx.setEmployeeId(p.userId());
			txs.save(tx);
			adjusted++;
			value += diff.multiply(BigDecimal.valueOf(ing.getCost())).longValue();
			details.add(ing.getName() + " " + (diff.signum() > 0 ? "+" : "") + diff.stripTrailingZeros().toPlainString());
		}
		if (adjusted > 0) {
			audit.log("STOCKTAKE", "ingredient", null, note + " · lệch " + adjusted + " nguyên liệu (" + value + "đ): " + String.join(", ", details));
		}
		realtime.publish("/topic/inventory", "/topic/dashboard");
		return new StocktakeResult(req.lines().size(), adjusted, value);
	}

	/** Phiếu kho thủ công; xuất quá tồn thì từ chối. */
	@Transactional
	public InventoryTransactionResponse addTransaction(TxRequest req) {
		CurrentUser p = CurrentUser.get();
		p.require("inventory:write");
		ApiException.requireOneOf(req.type(), "Loại phiếu không hợp lệ", "IMPORT", "EXPORT", "ADJUST");
		if (req.qty() == null || req.qty().signum() == 0) {
			throw ApiException.badRequest("Số lượng phải khác 0");
		}
		if (!"ADJUST".equals(req.type()) && req.qty().signum() < 0) {
			throw ApiException.badRequest("Số lượng phải lớn hơn 0");
		}
		if (req.qty().abs().compareTo(BigDecimal.valueOf(1_000_000)) > 0) {
			throw ApiException.badRequest("Số lượng quá lớn");
		}
		if (!"IMPORT".equals(req.type()) && (req.note() == null || req.note().isBlank())) {
			throw ApiException.badRequest("Ghi lý do xuất hoặc điều chỉnh kho");
		}
		if (req.note() != null && req.note().length() > 255) {
			throw ApiException.badRequest("Ghi chú tối đa 255 ký tự");
		}
		Ingredient ing = ingredients.lockById(req.ingredientId()).orElseThrow(() -> ApiException.notFound("Không tìm thấy nguyên liệu"));
		BigDecimal delta = "EXPORT".equals(req.type()) ? req.qty().abs().negate() : req.qty();
		if (ing.getStock().add(delta).signum() < 0) {
			throw ApiException.conflict("Tồn kho " + ing.getName() + " không đủ");
		}
		ing.setStock(ing.getStock().add(delta));
		var tx = new InventoryTransaction();
		tx.setIngredientId(ing.getId());
		tx.setType(req.type());
		tx.setQty(req.qty());
		tx.setUnitCost(req.unitCost() == null ? ing.getCost() : req.unitCost());
		tx.setNote(req.note() == null ? null : req.note().trim());
		tx.setEmployeeId(p.userId());
		if (!"IMPORT".equals(req.type())) {
			audit.log(req.type(), "ingredient", ing.getId(), ing.getName() + " " + (delta.signum() > 0 ? "+" : "") + delta.stripTrailingZeros().toPlainString() + " " + ing.getUnit() + ": " + req.note().trim());
		}
		InventoryTransactionResponse out = InventoryTransactionResponse.of(txs.save(tx));
		realtime.publish("/topic/inventory", "/topic/dashboard");
		return out;
	}

	/** Trừ kho theo công thức khi gọi món; thiếu thì kho về 0 và vẫn ghi phiếu để quản lý thấy chênh lệch. */
	@Transactional
	public void consume(Item item, int qty, OrderItem line) {
		for (var r : item.getRecipe()) {
			Ingredient ing = ingredients.lockById(r.getIngredientId()).orElseThrow();
			BigDecimal used = r.getQty().multiply(BigDecimal.valueOf(qty));
			ing.setStock(ing.getStock().subtract(used).max(BigDecimal.ZERO));
			var tx = new InventoryTransaction();
			tx.setIngredientId(ing.getId());
			tx.setType("CONSUME");
			tx.setQty(used);
			tx.setUnitCost(ing.getCost());
			tx.setNote("Món #" + line.getId());
			tx.setOrderItemId(line.getId());
			txs.save(tx);
		}
		if (!item.getRecipe().isEmpty()) {
			realtime.publish("/topic/inventory", "/topic/dashboard");
		}
	}

	/**
	 * Hủy dòng món: bếp chưa nấu thì hoàn đúng lượng đã trừ (RETURN); đã nấu thì nguyên liệu mất, chỉ ghi hao hụt (WASTE, không đổi tồn).
	 * Lượng lấy từ phiếu CONSUME của chính dòng đó, không tính lại theo công thức hiện tại (công thức có thể đã sửa).
	 */
	@Transactional
	public void release(OrderItem line, boolean waste, Long employeeId) {
		List<InventoryTransaction> list = txs.findByOrderItemIdAndType(line.getId(), "CONSUME");
		for (InventoryTransaction used : list) {
			Ingredient ing = ingredients.lockById(used.getIngredientId()).orElseThrow();
			if (!waste) {
				ing.setStock(ing.getStock().add(used.getQty()));
			}
			var tx = new InventoryTransaction();
			tx.setIngredientId(ing.getId());
			tx.setType(waste ? "WASTE" : "RETURN");
			tx.setQty(used.getQty());
			tx.setUnitCost(used.getUnitCost());
			tx.setNote((waste ? "Hao hụt do hủy món #" : "Hoàn kho do hủy món #") + line.getId());
			tx.setOrderItemId(line.getId());
			tx.setEmployeeId(employeeId);
			txs.save(tx);
		}
		if (!list.isEmpty()) {
			realtime.publish("/topic/inventory", "/topic/dashboard");
		}
	}

}
