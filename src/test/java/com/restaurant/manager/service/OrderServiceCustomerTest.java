package com.restaurant.manager.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.restaurant.manager.entity.DiningTable;
import com.restaurant.manager.entity.Order;
import com.restaurant.manager.entity.Reservation;
import com.restaurant.manager.entity.User;
import com.restaurant.manager.exception.ApiException;
import com.restaurant.manager.repository.DiningTableRepository;
import com.restaurant.manager.repository.ItemRepository;
import com.restaurant.manager.repository.OrderItemRepository;
import com.restaurant.manager.repository.OrderRepository;
import com.restaurant.manager.repository.ReservationRepository;
import com.restaurant.manager.repository.ServiceRequestRepository;
import com.restaurant.manager.repository.UserRepository;
import com.restaurant.manager.websocket.RealtimePublisher;

/** Kiểm tra mở bàn và gắn khách theo email (kèm đồng bộ lượt đặt bàn liên kết). */
class OrderServiceCustomerTest {

	private OrderRepository orders;
	private DiningTableRepository tables;
	private ServiceRequestRepository requests;
	private ReservationRepository reservations;
	private UserRepository users;
	private RealtimePublisher realtime;
	private OrderService service;

	@BeforeEach
	void setUp() {
		orders = mock(OrderRepository.class);
		tables = mock(DiningTableRepository.class);
		requests = mock(ServiceRequestRepository.class);
		reservations = mock(ReservationRepository.class);
		users = mock(UserRepository.class);
		realtime = mock(RealtimePublisher.class);
		service = new OrderService(orders, mock(OrderItemRepository.class), tables, mock(ItemRepository.class), requests, reservations,
				mock(InventoryService.class), users, mock(JdbcTemplate.class), mock(AuditService.class), realtime);

		Jwt jwt = Jwt.withTokenValue("test").header("alg", "none").subject("5").claim("kind", "STAFF")
				.claim("perms", List.of("table:operate", "order:create")).build();
		SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
	}

	@AfterEach
	void tearDown() {
		SecurityContextHolder.clearContext();
	}

	private DiningTable freeTable(long id, String code) {
		var t = new DiningTable();
		t.setId(id);
		t.setCode(code);
		t.setStatus("AVAILABLE");
		t.setIsActive(true);
		when(tables.lockById(id)).thenReturn(Optional.of(t));
		return t;
	}

	private User customer(long id, String email) {
		var u = new User();
		u.setId(id);
		u.setKind("CUSTOMER");
		u.setEmail(email);
		return u;
	}

	@Test
	void openTableLinksCustomerByEmailAndWalkInLeavesNull() {
		DiningTable t1 = freeTable(1L, "A1");
		when(users.findByEmailIgnoreCase("an@gmail.com")).thenReturn(Optional.of(customer(100L, "an@gmail.com")));
		when(orders.save(any(Order.class))).thenAnswer(inv -> {
			Order o = inv.getArgument(0);
			o.setId(50L);
			return o;
		});

		var res = service.open(1L, 3, null, null, null, "  AN@GMAIL.COM ");

		assertThat(res.customerId()).isEqualTo(100L);
		assertThat(res.guestCount()).isEqualTo(3);
		assertThat(t1.getStatus()).isEqualTo("OCCUPIED");
		verify(realtime).publish("/topic/orders", "/topic/order/50", "/topic/nav", "/topic/dashboard", null, null, "/topic/customer/100");

		DiningTable t2 = freeTable(2L, "A2");
		var walkIn = service.open(2L, 2, null, null, null, "   ");
		assertThat(walkIn.customerId()).isNull();
		assertThat(t2.getStatus()).isEqualTo("OCCUPIED");
	}

	@Test
	void openTableRejectsUnknownOrStaffEmailWithoutOpeningTable() {
		DiningTable t = freeTable(1L, "A1");
		var staff = new User();
		staff.setId(9L);
		staff.setKind("STAFF");
		staff.setEmail("nv@nhahang.vn");
		when(users.findByEmailIgnoreCase("nv@nhahang.vn")).thenReturn(Optional.of(staff));
		when(users.findByEmailIgnoreCase("khongco@gmail.com")).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.open(1L, 2, null, null, null, "khongco@gmail.com"))
				.isInstanceOf(ApiException.class)
				.hasMessageContaining("khongco@gmail.com");
		assertThatThrownBy(() -> service.open(1L, 2, null, null, null, "nv@nhahang.vn"))
				.isInstanceOf(ApiException.class);
		assertThat(t.getStatus()).isEqualTo("AVAILABLE");
		verify(orders, never()).save(any());
	}

	@Test
	void openAndAttachSyncReservationCustomerIdAndStatus() {
		DiningTable t = freeTable(3L, "B1");
		var r = new Reservation();
		r.setId(77L);
		r.setStatus("CONFIRMED");
		r.setCustomerId(null);
		when(reservations.lockById(77L)).thenReturn(Optional.of(r));
		when(reservations.findById(77L)).thenReturn(Optional.of(r));
		when(users.findByEmailIgnoreCase("minh@gmail.com")).thenReturn(Optional.of(customer(101L, "minh@gmail.com")));
		when(orders.save(any(Order.class))).thenAnswer(inv -> {
			Order o = inv.getArgument(0);
			o.setId(88L);
			return o;
		});

		var opened = service.open(3L, 4, 77L, null, null, "minh@gmail.com");

		assertThat(opened.customerId()).isEqualTo(101L);
		assertThat(opened.reservationId()).isEqualTo(77L);
		assertThat(r.getStatus()).isEqualTo("SEATED");
		assertThat(r.getCustomerId()).isEqualTo(101L);
		assertThat(t.getStatus()).isEqualTo("OCCUPIED");

		var existingOrder = new Order();
		existingOrder.setId(99L);
		existingOrder.setStatus("OPEN");
		existingOrder.setReservationId(77L);
		r.setCustomerId(null);
		when(orders.lockById(99L)).thenReturn(Optional.of(existingOrder));

		var attached = service.attachCustomer(99L, null, "minh@gmail.com");
		assertThat(attached.customerId()).isEqualTo(101L);
		assertThat(r.getCustomerId()).isEqualTo(101L);
	}

}

