package com.restaurant.manager.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.restaurant.manager.entity.ChatMessage;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {

	List<ChatMessage> findTop40BySessionIdOrderByCreatedAtDesc(String sessionId);

	List<ChatMessage> findBySessionIdOrderByCreatedAtAscIdAsc(String sessionId);

}
