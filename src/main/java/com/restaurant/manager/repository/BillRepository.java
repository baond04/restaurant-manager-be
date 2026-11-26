package com.restaurant.manager.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;

import com.restaurant.manager.entity.Bill;

import jakarta.persistence.LockModeType;

public interface BillRepository extends JpaRepository<Bill, Long> {

	/** Đọc và khóa dòng đến hết transaction (SELECT ... FOR UPDATE) để hai thao tác đồng thời không ghi đè nhau. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select x from Bill x where x.id = ?1")
	Optional<Bill> lockById(Long id);

	Optional<Bill> findByLookupToken(String lookupToken);

	java.util.List<Bill> findByOrderIdIn(java.util.Collection<Long> orderIds);

}
