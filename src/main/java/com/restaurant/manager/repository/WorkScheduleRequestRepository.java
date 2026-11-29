package com.restaurant.manager.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import com.restaurant.manager.entity.WorkScheduleRequest;

import jakarta.persistence.LockModeType;

public interface WorkScheduleRequestRepository extends JpaRepository<WorkScheduleRequest, Long> {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select x from WorkScheduleRequest x where x.id = ?1")
	Optional<WorkScheduleRequest> lockById(Long id);

	List<WorkScheduleRequest> findByEmployeeIdOrderByWorkDateDescIdDesc(Long employeeId);

	List<WorkScheduleRequest> findByStatusOrderByWorkDateAscIdAsc(String status);

	List<WorkScheduleRequest> findTop50ByStatusNotOrderByReviewedAtDescIdDesc(String status);

	boolean existsByEmployeeIdAndShiftIdAndWorkDateAndTypeAndStatus(Long employeeId, Long shiftId, LocalDate workDate, String type, String status);

}

