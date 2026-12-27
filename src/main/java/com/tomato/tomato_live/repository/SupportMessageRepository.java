package com.tomato.tomato_live.repository;

import com.tomato.tomato_live.entity.SupportMessage;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface SupportMessageRepository extends JpaRepository<SupportMessage, UUID> {

    @Query("SELECT m FROM SupportMessage m WHERE m.conversationId = :conversationId ORDER BY m.createdAt DESC")
    List<SupportMessage> findRecentMessages(
            @Param("conversationId") UUID conversationId,
            Pageable pageable
    );
}
