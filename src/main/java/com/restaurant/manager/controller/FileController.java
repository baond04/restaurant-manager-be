package com.restaurant.manager.controller;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.restaurant.manager.exception.ApiException;
import com.restaurant.manager.security.CurrentUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Tải ảnh (ảnh món) lên máy chủ. Kiểm loại thật bằng chữ ký đầu file (không tin Content-Type client gửi), tối đa 2 MB,
 * đổi tên ngẫu nhiên. Docker lưu ở volume, xem deploy/docker-compose.yml.
 * shortcut: lưu đĩa cục bộ một máy; chạy nhiều máy hoặc cần CDN thì chuyển sang MinIO/S3.
 */
@Tag(name = "Tệp")
@RestController
@RequestMapping("/api/v1")
public class FileController {

	private static final long MAX_BYTES = 2 * 1024 * 1024;
	private static final Map<String, MediaType> EXT = Map.of("jpg", MediaType.IMAGE_JPEG, "png", MediaType.IMAGE_PNG, "webp", MediaType.parseMediaType("image/webp"));

	private final Path dir;

	public FileController(@Value("${app.upload-dir:uploads}") String dir) throws IOException {
		this.dir = Files.createDirectories(Path.of(dir)).toAbsolutePath().normalize();
	}

	@Operation(summary = "Tải ảnh jpg, png, webp (tối đa 2 MB); trả đường dẫn để lưu vào món")
	@PostMapping("/uploads")
	public Map<String, String> upload(@RequestParam("file") MultipartFile file) throws IOException {
		CurrentUser.get().requireAny(java.util.Set.of("menu:write"));
		if (file.isEmpty() || file.getSize() > MAX_BYTES) {
			throw ApiException.badRequest("Ảnh phải có dung lượng từ 1 byte đến 2 MB");
		}
		String ext;
		try (InputStream in = file.getInputStream()) {
			ext = sniff(in.readNBytes(12));
		}
		if (ext == null) {
			throw ApiException.badRequest("Chỉ nhận ảnh jpg, png hoặc webp");
		}
		String name = UUID.randomUUID() + "." + ext;
		file.transferTo(dir.resolve(name));
		return Map.of("url", "/api/v1/files/" + name);
	}

	@Operation(summary = "Xem ảnh đã tải lên")
	@GetMapping("/files/{name}")
	public ResponseEntity<FileSystemResource> file(@PathVariable String name) {
		if (!name.matches("[0-9a-f-]{36}\\.(jpg|png|webp)")) { // chặn ../ và tên lạ
			throw ApiException.notFound("Không tìm thấy ảnh");
		}
		Path p = dir.resolve(name);
		if (!Files.isRegularFile(p)) {
			throw ApiException.notFound("Không tìm thấy ảnh");
		}
		return ResponseEntity.ok().contentType(EXT.get(name.substring(name.lastIndexOf('.') + 1)))
				.cacheControl(CacheControl.maxAge(java.time.Duration.ofDays(365)).cachePublic()) // tên ngẫu nhiên, không bao giờ đổi nội dung
				.header("X-Content-Type-Options", "nosniff").body(new FileSystemResource(p));
	}

	/** Đuôi file theo chữ ký đầu file (magic bytes), null nếu không phải ảnh được nhận. */
	static String sniff(byte[] b) {
		if (b.length >= 3 && (b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xD8 && (b[2] & 0xff) == 0xFF) {
			return "jpg";
		}
		if (b.length >= 8 && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
			return "png";
		}
		if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
			return "webp";
		}
		return null;
	}

}
