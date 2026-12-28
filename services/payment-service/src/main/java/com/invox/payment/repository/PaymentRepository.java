package com.invox.payment.repository;

import com.invox.payment.entity.Payment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface PaymentRepository extends JpaRepository<Payment, UUID> {
    List<Payment> findByTenantIdOrderByCreatedAtDesc(String tenantId);
    List<Payment> findByInvoiceIdAndTenantIdOrderByCreatedAtDesc(UUID invoiceId, String tenantId);
}
