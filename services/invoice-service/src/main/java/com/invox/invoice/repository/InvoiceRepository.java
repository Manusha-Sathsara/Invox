package com.invox.invoice.repository;

import com.invox.invoice.entity.Invoice;
import com.invox.invoice.entity.InvoiceStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface InvoiceRepository extends JpaRepository<Invoice, UUID>, JpaSpecificationExecutor<Invoice> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Invoice i WHERE i.id = :id")
    Optional<Invoice> findByIdForUpdate(@Param("id") UUID id);

    List<Invoice> findByStatusNotIn(Collection<InvoiceStatus> statuses);

    Optional<Invoice> findFirstByStatusNotOrderByCreatedAtAscIdAsc(InvoiceStatus status);

    Optional<Invoice> findFirstByStatusNotAndIdNotOrderByCreatedAtAscIdAsc(InvoiceStatus status, UUID id);

    Optional<Invoice> findFirstByOrderByCreatedAtAscIdAsc();
}
