package com.restaurant.manager.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.restaurant.manager.entity.Review;

public interface ReviewRepository extends JpaRepository<Review, Long> {

	java.util.Optional<Review> findByCustomerIdAndOrderIdAndItemId(Long customerId, Long orderId, Long itemId);

	java.util.List<Review> findByCustomerIdAndOrderIdIn(Long customerId, java.util.Collection<Long> orderIds);

}
