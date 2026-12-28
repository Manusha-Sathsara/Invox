package com.invox.notification.repository;

import com.invox.notification.entity.PdfJob;
import com.invox.notification.entity.PdfJobStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface PdfJobRepository extends JpaRepository<PdfJob, UUID> {

    Optional<PdfJob> findByTenantIdAndInvoiceIdAndInvoiceVersion(
            UUID tenantId,
            UUID invoiceId,
            Long invoiceVersion
    );

    Optional<PdfJob> findByIdAndTenantIdAndInvoiceId(
            UUID id,
            UUID tenantId,
            UUID invoiceId
    );

    Optional<PdfJob> findByIdAndTenantId(UUID id, UUID tenantId);

    Page<PdfJob> findByTenantIdAndStatus(UUID tenantId, PdfJobStatus status, Pageable pageable);
}
