package com.restaurant.manager.service;

import java.util.List;
import java.util.Set;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.restaurant.manager.dto.request.UserRequest;
import com.restaurant.manager.dto.response.UserResponse;
import com.restaurant.manager.entity.User;
import com.restaurant.manager.exception.ApiException;
import com.restaurant.manager.repository.OrderRepository;
import com.restaurant.manager.repository.RoleRepository;
import com.restaurant.manager.repository.UserRepository;
import com.restaurant.manager.security.CurrentUser;
import com.restaurant.manager.security.TokenStore;

/**
 * Tài khoản nhân viên và khách. Nhân viên vận hành xem được danh sách (tra khách theo số điện thoại, xem ai thu tiền);
 * khách chỉ thấy và tự sửa hồ sơ của mình; đổi vai trò hoặc khóa tài khoản cần user:manage.
 */
@Service
public class UserService {

	private static final Set<String> VIEW = Set.of("user:manage", "staff:view", "customer:view", "order:view", "bill:view", "dashboard:view", "report:view");
	/** Trường khách được tự sửa trong hồ sơ. Mật khẩu đổi qua POST /auth/password (bắt buộc mật khẩu cũ). */
	private static final Set<String> SELF = Set.of("fullName", "phone", "gender", "likeTagIds", "allergyTagIds");

	private final UserRepository users;
	private final OrderRepository orders;
	private final PasswordEncoder encoder;
	private final RoleRepository roles;
	private final TokenStore tokens;

	private final AuditService audit;

	public UserService(UserRepository users, OrderRepository orders, PasswordEncoder encoder, RoleRepository roles, TokenStore tokens, AuditService audit) {
		this.audit = audit;
		this.users = users;
		this.orders = orders;
		this.encoder = encoder;
		this.roles = roles;
		this.tokens = tokens;
	}

	/** Nhân viên xem danh sách tài khoản nhân viên (số lượng nhỏ, trả hết); khách hàng xem qua /customers có phân trang. */
	@Transactional(readOnly = true)
	public List<UserResponse> list() {
		CurrentUser p = CurrentUser.get();
		if (p.isStaff() && p.canAny(VIEW)) {
			return users.findByKind("STAFF").stream().map(UserResponse::of).toList();
		}
		if (p.userId() == null) {
			throw ApiException.forbidden();
		}
		return List.of(UserResponse.of(Repos.find(users, p.userId())));
	}

	/**
	 * user:manage tạo mọi loại tài khoản; staff:manage (quản lý) chỉ tạo nhân viên và không gán vai trò Quản trị.
	 * Tài khoản có vai trò (đăng nhập được) phải có mật khẩu tạm; nhân viên không vai trò (phục vụ, bếp không dùng hệ thống) thì không.
	 */
	@Transactional
	public UserResponse create(UserRequest req) {
		CurrentUser p = CurrentUser.get();
		boolean admin = p.can("user:manage");
		if (!admin && !(p.can("staff:manage") && "STAFF".equals(req.kind()))) {
			throw ApiException.forbidden();
		}
		checkRole(req.kind(), req.roleId(), admin);
		if (req.roleId() != null && req.roleId() != 0 && req.password() == null) {
			throw ApiException.badRequest("Nhập mật khẩu tạm để người này đăng nhập được");
		}
		if ("STAFF".equals(req.kind()) && (req.phone() == null || req.email() == null)) {
			throw ApiException.badRequest("Nhân viên cần có email và số điện thoại");
		}
		checkUnique(req, null);
		var e = new User();
		req.applyTo(e);
		if (req.password() != null) {
			e.setPasswordHash(encoder.encode(req.password()));
		}
		var saved = users.save(e);
		audit.log("CREATE", "user", saved.getId(), "Tạo tài khoản " + saved.getFullName() + (saved.getRoleId() != null ? " (vai trò #" + saved.getRoleId() + ")" : ""));
		return UserResponse.of(saved);
	}

	@Transactional
	public UserResponse update(long id, UserRequest req) {
		CurrentUser p = CurrentUser.get();
		User e = Repos.find(users, id);
		boolean self = Long.valueOf(id).equals(p.userId()) && SELF.containsAll(sentFields(req));
		boolean admin = p.can("user:manage");
		if (!self && !admin && !(p.can("staff:manage") && manageableByManager(e) && !"CUSTOMER".equals(req.kind()))) {
			throw ApiException.forbidden();
		}
		if (!self && Long.valueOf(id).equals(p.userId()) && ("LOCKED".equals(req.status()) || req.roleId() != null && !req.roleId().equals(e.getRoleId()))) {
			throw ApiException.badRequest("Không tự khóa hoặc tự đổi vai trò của chính mình");
		}
		if (req.roleId() != null) {
			checkRole(req.kind() != null ? req.kind() : e.getKind(), req.roleId(), admin);
		}
		checkUnique(req, id);
		req.applyTo(e);
		boolean revoke = "LOCKED".equals(req.status());
		if (req.password() != null) {
			e.setPasswordHash(encoder.encode(req.password()));
			revoke = true;
			if (!self) {
				audit.log("RESET_PASSWORD", "user", id, "Đặt lại mật khẩu cho " + e.getFullName());
			}
		}
		if (req.status() != null && !self) {
			audit.log("LOCKED".equals(req.status()) ? "LOCK" : "UNLOCK", "user", id, ("LOCKED".equals(req.status()) ? "Khóa " : "Mở khóa ") + e.getFullName());
		}
		if (req.roleId() != null && !self) {
			audit.log("CHANGE_ROLE", "user", id, "Đổi vai trò của " + e.getFullName() + " thành #" + req.roleId());
		}
		if (revoke) {
			tokens.revokeAll(id, null); // khóa hoặc đặt lại mật khẩu: đăng xuất mọi thiết bị của người đó
		}
		return UserResponse.of(e);
	}

	@Transactional
	public void delete(long id) {
		CurrentUser p = CurrentUser.get();
		User e = Repos.find(users, id);
		p.require("user:manage"); // chỉ Quản trị xóa; quản lý xem, thêm, sửa nhân viên nhưng không xóa
		if (Long.valueOf(id).equals(p.userId())) {
			throw ApiException.badRequest("Không tự xóa tài khoản của chính mình");
		}
		if (orders.existsByOpenedByOrCustomerId(id, id)) {
			throw ApiException.conflict("Tài khoản đã có dữ liệu. Hãy khóa hoặc chuyển sang \"Đã nghỉ việc\" thay vì xóa.");
		}
		users.delete(e);
		tokens.revokeAll(id, null);
		audit.log("DELETE", "user", id, "Xóa tài khoản " + e.getFullName() + " (" + e.getEmail() + ")");
	}

	/** Quản lý (không có user:manage) chỉ đụng tới nhân viên không phải Quản trị. */
	private boolean manageableByManager(User e) {
		return "STAFF".equals(e.getKind()) && (e.getRoleId() == null || roles.findById(e.getRoleId()).map(r -> !Boolean.TRUE.equals(r.getLocked())).orElse(true));
	}

	/** Vai trò phải tồn tại và hợp loại tài khoản; chỉ user:manage gán được vai trò Quản trị. */
	private void checkRole(String kind, Long roleId, boolean admin) {
		if (roleId == null || roleId == 0) {
			return;
		}
		var role = roles.findById(roleId).orElseThrow(() -> ApiException.badRequest("Vai trò không tồn tại"));
		if ("STAFF".equals(kind) == "CUSTOMER".equals(role.getCode())) {
			throw ApiException.badRequest("STAFF".equals(kind) ? "Nhân viên không dùng vai trò Khách hàng" : "Khách hàng chỉ dùng vai trò Khách hàng");
		}
		if (!admin && Boolean.TRUE.equals(role.getLocked())) {
			throw ApiException.forbidden();
		}
	}

	/** Tên các trường client gửi lên (khác null), để biết khách có sửa trường ngoài hồ sơ của mình không. */
	private static Set<String> sentFields(UserRequest req) {
		var out = new java.util.HashSet<String>();
		for (var c : UserRequest.class.getRecordComponents()) {
			try {
				if (c.getAccessor().invoke(req) != null) {
					out.add(c.getName());
				}
			} catch (ReflectiveOperationException e) {
				throw new IllegalStateException(e);
			}
		}
		return out;
	}

	private void checkUnique(UserRequest req, Long id) {
		if (req.email() != null && users.findByEmailIgnoreCase(req.email()).filter(u -> !u.getId().equals(id)).isPresent()) {
			throw ApiException.conflict("Email đã được dùng");
		}
		if (req.phone() != null && users.findByPhone(req.phone()).filter(u -> !u.getId().equals(id)).isPresent()) {
			throw ApiException.conflict("Số điện thoại đã được dùng");
		}
	}

}
