package com.restaurant.manager.entity;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import lombok.Getter;
import lombok.Setter;

/** Khách xin vào bàn bằng tên bàn, kèm món chọn sẵn; nhân viên xác nhận thì mở bàn (nếu chưa mở) và món vào đơn. */
@Getter
@Setter
@Entity
@Table(name = "join_requests")
public class JoinRequest extends AuditableEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	private Long tableId;
	private Long customerId;
	private String guestName;
	private Integer guestCount;
	private String secret;
	private String status = "PENDING";
	private Long orderId;
	private String reason;
	private Long handledBy;
	private Instant handledAt;

	@ElementCollection
	@CollectionTable(name = "join_request_lines", joinColumns = @JoinColumn(name = "request_id"))
	private List<Line> lines = new ArrayList<>();

	@Getter
	@Setter
	@Embeddable
	public static class Line {
		private Long itemId;
		private Integer qty;
		private String note;
	}

}
