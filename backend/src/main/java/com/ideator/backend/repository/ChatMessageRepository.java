package com.ideator.backend.repository;

import com.ideator.backend.model.ChatMessage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface ChatMessageRepository extends JpaRepository<ChatMessage, UUID> {
    void deleteByProjectId(Long projectId);
    List<ChatMessage> findByProjectIdOrderByCreatedAtAsc(Long projectId);
    java.util.Optional<ChatMessage> findFirstByProjectIdAndSenderOrderByCreatedAtAsc(Long id, ChatMessage.Sender sender);
    List<ChatMessage> findTop20ByProjectIdOrderByCreatedAtDesc(Long id);
    List<ChatMessage> findByProjectId(Long projectId);
}
