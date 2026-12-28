package com.invox.invoice.repository;

import com.invox.invoice.entity.Invoice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface InvoiceRepository extends JpaRepository<Invoice, UUID> {
    List<Invoice> findByTenantIdOrderByCreatedAtDesc(String tenantId);
    Optional<Invoice> findByIdAndTenantId(UUID id, String tenantId);
    long countByTenantId(String tenantId);
}
