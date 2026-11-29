package com.restaurant.manager.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import com.restaurant.manager.entity.Schedule;

import jakarta.persistence.LockModeType;

public interface ScheduleRepository extends JpaRepository<Schedule, Long> {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select x from Schedule x where x.id = ?1")
	Optional<Schedule> lockById(Long id);

	boolean existsByShiftId(Long shiftId);

	List<Schedule> findByDateBetween(LocalDate from, LocalDate to);

	List<Schedule> findByEmployeeIdAndDateBetween(Long employeeId, LocalDate from, LocalDate to);

	List<Schedule> findByEmployeeIdAndDate(Long employeeId, LocalDate date);

	boolean existsByEmployeeIdAndShiftIdAndDateAndIdNot(Long employeeId, Long shiftId, LocalDate date, Long id);

}
