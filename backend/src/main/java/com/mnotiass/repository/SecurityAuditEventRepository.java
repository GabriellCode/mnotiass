package com.mnotiass.repository;

import com.mnotiass.domain.SecurityAuditEvent;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface SecurityAuditEventRepository extends JpaRepository<SecurityAuditEvent, UUID> {
    Page<SecurityAuditEvent> findAllByOrderByOccurredAtDesc(Pageable pageable);
    long countByEventType(String eventType);
}
