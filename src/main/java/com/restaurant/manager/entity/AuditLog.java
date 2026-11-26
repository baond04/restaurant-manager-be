package com.restaurant.manager.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.Getter;
import lombok.Setter;

/** Một dòng nhật ký thao tác. Người thao tác và thời điểm nằm ở createdBy, createdAt (tự điền khi lưu). */
@Getter
@Setter
@Entity
@Table(name = "audit_log")
public class AuditLog extends AuditableEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	private String action;
	private String entity;
	private String entityId;
	private String detail;

}
