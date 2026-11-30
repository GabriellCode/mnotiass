package com.mnotiass.repository;

import com.mnotiass.domain.NotificationAttempt;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface NotificationAttemptRepository extends JpaRepository<NotificationAttempt, UUID> {
    List<NotificationAttempt> findByNotificationIdOrderByExecutedAtAsc(UUID notificationId);
}
