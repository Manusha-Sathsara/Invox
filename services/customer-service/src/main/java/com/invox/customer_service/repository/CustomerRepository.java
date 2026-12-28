package com.invox.customer_service.repository;

import com.invox.customer_service.entity.Customer;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface CustomerRepository extends JpaRepository<Customer, UUID> {

    @Query("""
            SELECT c FROM Customer c
            WHERE (:active IS NULL OR c.active = :active)
              AND (:searchPattern IS NULL
                   OR LOWER(c.name) LIKE :searchPattern ESCAPE '\\'
                   OR LOWER(c.email) LIKE :searchPattern ESCAPE '\\'
                   OR LOWER(COALESCE(c.contactPerson, '')) LIKE :searchPattern ESCAPE '\\')
            """)
    Page<Customer> search(
            @Param("searchPattern") String searchPattern,
            @Param("active") Boolean active,
            Pageable pageable
    );
}
