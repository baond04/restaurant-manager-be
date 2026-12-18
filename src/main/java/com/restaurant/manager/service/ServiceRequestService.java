package com.restaurant.manager.service;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.restaurant.manager.dto.response.ServiceRequestResponse;
import com.restaurant.manager.entity.ServiceRequest;
import com.restaurant.manager.exception.ApiException;
import com.restaurant.manager.repository.ServiceRequestRepository;
import com.restaurant.manager.security.CurrentUser;
import com.restaurant.manager.websocket.RealtimePublisher;

/** Yêu cầu của khách tại bàn (gọi nhân viên, tính tiền, thêm nước); nhân viên nhận rồi đánh dấu xong. */
@Service
public class ServiceRequestService {

	private final ServiceRequestRepository requests;
	private final RealtimePublisher realtime;

	public ServiceRequestService(ServiceRequestRepository requests, RealtimePublisher realtime) {
		this.requests = requests;
		this.realtime = realtime;
	}

	@Transactional(readOnly = true)
	public List<ServiceRequestResponse> list() {
		CurrentUser p = CurrentUser.get();
		boolean staff = p.isStaff() && p.canAny(Set.of("request:handle", "table:view", "report:view", "bill:view", "bill:pay"));
		if (!staff && !p.isGuest()) {
			throw ApiException.forbidden();
		}
		return requests.findAll().stream().filter(s -> !"REQUEST_BILL".equals(s.getType()) && !"TRANSFERRED".equals(s.getType()))
				.filter(s -> staff || p.orderId().equals(s.getOrderId())).map(ServiceRequestResponse::of).toList();
	}

	/** Khách đã vào bàn (token phiên bàn); mỗi đơn chỉ một yêu cầu cùng loại đang mở (yêu cầu cũ của khách trước ở bàn này không chặn khách mới). */
	@Transactional
	public ServiceRequestResponse create(String type) {
		CurrentUser p = CurrentUser.get();
		if (!p.isGuest()) {
			throw ApiException.forbidden();
		}
		ApiException.requireOneOf(type, "Loại yêu cầu không hợp lệ", "CALL_STAFF", "EXTRA_WATER", "EXTRA_UTENSIL", "OTHER");
		if (requests.existsByOrderIdAndTypeAndStatusNot(p.orderId(), type, "DONE")) {
			throw ApiException.conflict("Yêu cầu này đã gửi, nhân viên sẽ đến ngay");
		}
		var s = new ServiceRequest();
		s.setTableId(p.tableId());
		s.setOrderId(p.orderId());
		s.setType(type);
		ServiceRequestResponse out = ServiceRequestResponse.of(requests.save(s));
		realtime.publish("/topic/service", "/topic/nav", "/topic/bills", "/topic/order/" + p.orderId());
		return out;
	}

	@Transactional
	public ServiceRequestResponse handle(long id, boolean done) {
		CurrentUser p = CurrentUser.get();
		p.require("request:handle");
		ServiceRequest s = Repos.find(requests, id);
		if (done) {
			s.setStatus("DONE");
			s.setDoneAt(Instant.now());
		} else {
			s.setStatus("ACKNOWLEDGED");
			s.setAckAt(Instant.now());
		}
		if (s.getHandledBy() == null) {
			s.setHandledBy(p.userId());
		}
		realtime.publish("/topic/service", "/topic/nav", "/topic/bills", "/topic/order/" + s.getOrderId());
		return ServiceRequestResponse.of(s);
	}

}
