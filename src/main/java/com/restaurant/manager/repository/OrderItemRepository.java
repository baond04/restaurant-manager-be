package com.restaurant.manager.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.restaurant.manager.entity.OrderItem;

public interface OrderItemRepository extends JpaRepository<OrderItem, Long> {

	List<OrderItem> findByOrderId(Long orderId);

	List<OrderItem> findByOrderIdIn(java.util.Collection<Long> orderIds);

	List<OrderItem> findByStatusIn(java.util.Collection<String> statuses);

	@org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
	@Query("select x from OrderItem x where x.id = ?1")
	java.util.Optional<OrderItem> lockById(Long id);

	/** Món nằm trong đơn đã thanh toán của khách, chưa hủy: điều kiện để đánh giá. */
	@Query("select count(l) > 0 from OrderItem l, CustomerOrder o where l.orderId = o.id and o.id = ?1 and o.customerId = ?2 and l.itemId = ?3 and o.status = 'COMPLETED' and l.status <> 'CANCELLED'")
	boolean customerOrderedIn(Long orderId, Long customerId, Long itemId);

	boolean existsByOrderIdAndStatusNot(Long orderId, String status);

	@Query("select count(l) > 0 from OrderItem l, CustomerOrder o where l.orderId = o.id and o.customerId = ?1 and l.itemId = ?2 and o.status = 'COMPLETED'")
	boolean customerOrdered(Long customerId, Long itemId);

}
