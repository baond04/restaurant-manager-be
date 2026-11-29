package com.restaurant.manager.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/**
 * Gửi email HTML bất đồng bộ (không làm chậm thanh toán, đăng nhập). SMTP cấu
 * hình qua MAIL_*.
 * Lỗi gửi chỉ ghi log: email là thông báo, không được làm hỏng nghiệp vụ đã
 * xong.
 */
@Service
public class MailService {

	private static final Logger log = LoggerFactory.getLogger(MailService.class);

	private final JavaMailSender sender;
	private final String from;

	public MailService(JavaMailSender sender, @Value("${app.mail.from:no-reply@nhahang.local}") String from) {
		this.sender = sender;
		this.from = from;
	}

	@Async
	public void send(String to, String subject, String html) {
		if (to == null || to.isBlank()) {
			return;
		}
		try {
			var msg = sender.createMimeMessage();
			var h = new MimeMessageHelper(msg, "UTF-8");
			h.setFrom(from);
			h.setTo(to);
			h.setSubject(subject);
			h.setText(html, true);
			sender.send(msg);
			log.info("Đã gửi email tới {}", to);
		} catch (Exception e) {
			log.warn("Không gửi được email tới {}: {}", to, e.getMessage());
		}
	}

}
