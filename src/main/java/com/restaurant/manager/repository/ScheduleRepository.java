package com.restaurant.manager.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.restaurant.manager.entity.Schedule;

public interface ScheduleRepository extends JpaRepository<Schedule, Long> {

	boolean existsByShiftId(Long shiftId);

	java.util.List<Schedule> findByDateBetween(java.time.LocalDate from, java.time.LocalDate to);

	java.util.List<Schedule> findByEmployeeIdAndDateBetween(Long employeeId, java.time.LocalDate from, java.time.LocalDate to);

	boolean existsByEmployeeIdAndShiftIdAndDateAndIdNot(Long employeeId, Long shiftId, java.time.LocalDate date, Long id);

}
