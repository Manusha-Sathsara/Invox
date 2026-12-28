package com.invox.notification.repository;

import com.invox.notification.entity.EmailOutbox;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface EmailOutboxRepository extends JpaRepository<EmailOutbox, UUID> {

    Optional<EmailOutbox> findByTenantIdAndIdempotencyKey(UUID tenantId, String idempotencyKey);

    Page<EmailOutbox> findByTenantId(UUID tenantId, Pageable pageable);
}
