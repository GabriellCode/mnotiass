package com.mnotiass.repository;

import com.mnotiass.domain.NotificationEvent;
import com.mnotiass.domain.NotificationStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface NotificationEventRepository extends JpaRepository<NotificationEvent, UUID> {

    Optional<NotificationEvent> findByIdempotencyKey(String idempotencyKey);

    Page<NotificationEvent> findByStatusOrderByCreatedAtDesc(NotificationStatus status, Pageable pageable);

    Page<NotificationEvent> findByOwnerUsernameOrderByCreatedAtDesc(String ownerUsername, Pageable pageable);

    Page<NotificationEvent> findByOwnerUsernameAndStatusOrderByCreatedAtDesc(
            String ownerUsername, NotificationStatus status, Pageable pageable);

    List<NotificationEvent> findByStatus(NotificationStatus status);

    long countByStatus(NotificationStatus status);

    long countByOwnerUsername(String ownerUsername);
}
