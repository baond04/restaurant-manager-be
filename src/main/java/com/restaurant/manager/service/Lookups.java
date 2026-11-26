package com.restaurant.manager.service;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.restaurant.manager.entity.DiningTable;
import com.restaurant.manager.entity.Order;
import com.restaurant.manager.entity.User;
import com.restaurant.manager.entity.Voucher;
import com.restaurant.manager.repository.DiningTableRepository;
import com.restaurant.manager.repository.OrderRepository;
import com.restaurant.manager.repository.UserRepository;
import com.restaurant.manager.repository.VoucherRepository;

/** Tra tên theo lô cho các dòng của một trang (mỗi bảng một truy vấn, không N+1), để FE không phải tải cả bảng chỉ để hiện tên. */
@Component
public class Lookups {

	private final UserRepository users;
	private final OrderRepository orders;
	private final DiningTableRepository tables;
	private final VoucherRepository vouchers;

	public Lookups(UserRepository users, OrderRepository orders, DiningTableRepository tables, VoucherRepository vouchers) {
		this.users = users;
		this.orders = orders;
		this.tables = tables;
		this.vouchers = vouchers;
	}

	public Map<Long, String> userNames(Collection<Long> ids) {
		return users.findAllById(distinct(ids)).stream().collect(Collectors.toMap(User::getId, User::getFullName));
	}

	public Map<Long, Order> orders(Collection<Long> ids) {
		return orders.findAllById(distinct(ids)).stream().collect(Collectors.toMap(Order::getId, o -> o));
	}

	/** Mã bàn theo id đơn; đơn mang đi là "Mang đi". */
	public Map<Long, String> tableCodes(Collection<Order> list) {
		Map<Long, String> code = tables.findAllById(distinct(list.stream().map(Order::getTableId).toList())).stream()
				.collect(Collectors.toMap(DiningTable::getId, DiningTable::getCode));
		var out = new HashMap<Long, String>();
		list.forEach(o -> out.put(o.getId(), o.getTableId() == null ? "Mang đi" : code.getOrDefault(o.getTableId(), "")));
		return out;
	}

	public Map<Long, String> voucherCodes(Collection<Long> ids) {
		return vouchers.findAllById(distinct(ids)).stream().collect(Collectors.toMap(Voucher::getId, Voucher::getCode));
	}

	private static java.util.List<Long> distinct(Collection<Long> ids) {
		return ids.stream().filter(Objects::nonNull).distinct().toList();
	}

}
