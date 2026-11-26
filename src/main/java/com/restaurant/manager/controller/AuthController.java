package com.restaurant.manager.controller;

import java.util.List;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.restaurant.manager.dto.request.ChangePasswordRequest;
import com.restaurant.manager.dto.request.ForgotPasswordRequest;
import com.restaurant.manager.dto.request.ResetPasswordRequest;
import com.restaurant.manager.dto.request.LoginRequest;
import com.restaurant.manager.dto.request.RegisterRequest;
import com.restaurant.manager.dto.response.AuthResponse;
import com.restaurant.manager.exception.ApiException;
import com.restaurant.manager.security.CurrentUser;
import com.restaurant.manager.security.TokenStore;
import com.restaurant.manager.service.AuthService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

/**
 * Các API phiên đăng nhập nằm dưới /auth vì cookie refresh token chỉ gửi tới đường dẫn này.
 * Nhân viên và khách dùng hai cookie riêng (rt_staff, rt_customer): đăng nhập nhân viên ở tab khác không thay phiên của tab khách.
 */
@Tag(name = "Xác thực")
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

	private static String cookieName(String kind) {
		return "STAFF".equals(kind) ? "rt_staff" : "rt_customer";
	}

	private final AuthService auth;

	public AuthController(AuthService auth) {
		this.auth = auth;
	}

	@Operation(summary = "Đăng nhập bằng email hoặc số điện thoại")
	@PostMapping("/login")
	public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest req, HttpServletRequest http) {
		return withCookie(auth.login(req, client(http)));
	}

	@Operation(summary = "Khách tự đăng ký tài khoản (mật khẩu mạnh); lượt đặt bàn cũ cùng số điện thoại về tài khoản")
	@PostMapping("/register")
	public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest req, HttpServletRequest http) {
		return withCookie(auth.register(req, client(http)));
	}

	@Operation(summary = "Đổi refresh token trong cookie lấy access token mới; kind: STAFF (trang nhân viên) hoặc CUSTOMER (trang khách)")
	@PostMapping("/refresh")
	public ResponseEntity<AuthResponse> refresh(@RequestParam(defaultValue = "CUSTOMER") String kind, HttpServletRequest http) {
		ApiException.requireOneOf(kind, "kind phải là STAFF hoặc CUSTOMER", "STAFF", "CUSTOMER");
		AuthService.Session s = auth.refresh(cookie(http, kind));
		if (!kind.equals(s.body().user().kind())) {
			auth.logout(s.refreshToken());
			throw ApiException.unauthorized("Phiên không thuộc trang này");
		}
		return withCookie(s);
	}

	@PostMapping("/logout")
	public ResponseEntity<Void> logout(@RequestParam(defaultValue = "CUSTOMER") String kind, HttpServletRequest http) {
		ApiException.requireOneOf(kind, "kind phải là STAFF hoặc CUSTOMER", "STAFF", "CUSTOMER");
		auth.logout(cookie(http, kind));
		return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie(kind, "", 0).toString()).build();
	}

	@Operation(summary = "Người đang đăng nhập và quyền")
	@GetMapping("/me")
	public AuthResponse me() {
		return auth.me(userId());
	}

	@Operation(summary = "Đổi mật khẩu (cần mật khẩu cũ); các thiết bị khác bị đăng xuất")
	@PostMapping("/password")
	public ResponseEntity<Void> changePassword(@RequestBody ChangePasswordRequest body, HttpServletRequest http) {
		auth.changePassword(userId(), body.oldPassword(), body.newPassword(), myCookie(http));
		return ResponseEntity.noContent().build();
	}

	@Operation(summary = "Quên mật khẩu: gửi link đặt lại qua email (luôn trả 204)")
	@PostMapping("/forgot")
	public ResponseEntity<Void> forgot(@RequestBody ForgotPasswordRequest body) {
		auth.forgot(body.email());
		return ResponseEntity.noContent().build();
	}

	@Operation(summary = "Đặt mật khẩu mới bằng link trong email")
	@PostMapping("/reset")
	public ResponseEntity<Void> reset(@RequestBody ResetPasswordRequest body) {
		auth.reset(body.token(), body.newPassword());
		return ResponseEntity.noContent().build();
	}

	@Operation(summary = "Thiết bị đang đăng nhập của tôi")
	@GetMapping("/sessions")
	public List<TokenStore.SessionInfo> sessions(HttpServletRequest http) {
		return auth.sessions(userId(), myCookie(http));
	}

	@Operation(summary = "Đăng xuất một thiết bị")
	@DeleteMapping("/sessions/{id}")
	public ResponseEntity<Void> revoke(@PathVariable String id) {
		auth.revokeSession(userId(), id);
		return ResponseEntity.noContent().build();
	}

	private static long userId() {
		Long id = CurrentUser.get().userId();
		if (id == null) {
			throw ApiException.unauthorized("Chưa đăng nhập");
		}
		return id;
	}

	private static AuthService.Client client(HttpServletRequest http) {
		String fwd = http.getHeader("X-Forwarded-For");
		String ip = fwd != null && !fwd.isBlank() ? fwd.split(",")[0].trim() : http.getRemoteAddr();
		return new AuthService.Client(http.getHeader("User-Agent"), ip);
	}

	private static ResponseEntity<AuthResponse> withCookie(AuthService.Session s) {
		return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie(s.body().user().kind(), s.refreshToken(), TokenStore.REFRESH_TTL.toSeconds()).toString()).body(s.body());
	}

	private static ResponseCookie cookie(String kind, String value, long maxAge) {
		return ResponseCookie.from(cookieName(kind), value).httpOnly(true).secure(true).sameSite("Strict").path("/api/v1/auth").maxAge(maxAge).build();
	}

	/** Refresh token trong cookie của loại tài khoản kind; null nếu không có. */
	private static String cookie(HttpServletRequest http, String kind) {
		if (http.getCookies() == null) {
			return null;
		}
		for (Cookie c : http.getCookies()) {
			if (c.getName().equals(cookieName(kind))) {
				return c.getValue();
			}
		}
		return null;
	}

	/** Cookie phiên của người đang gọi (đổi mật khẩu, danh sách thiết bị: giữ lại phiên hiện tại). */
	private static String myCookie(HttpServletRequest http) {
		return cookie(http, CurrentUser.get().isStaff() ? "STAFF" : "CUSTOMER");
	}

}
