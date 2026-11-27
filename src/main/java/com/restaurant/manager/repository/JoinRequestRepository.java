package com.restaurant.manager.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import com.restaurant.manager.entity.JoinRequest;

import jakarta.persistence.LockModeType;

public interface JoinRequestRepository extends JpaRepository<JoinRequest, Long> {

	/** Hai nhân viên bấm xác nhận cùng lúc: người sau chờ rồi thấy yêu cầu đã xử lý. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select x from JoinRequest x where x.id = ?1")
	Optional<JoinRequest> lockById(Long id);

	List<JoinRequest> findByStatusOrderByCreatedAtAsc(String status);

	List<JoinRequest> findTop50ByStatusNotOrderByHandledAtDescCreatedAtDesc(String status);

	long countByTableIdAndStatus(Long tableId, String status);

}
