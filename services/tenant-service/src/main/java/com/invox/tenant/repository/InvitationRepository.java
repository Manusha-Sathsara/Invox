package com.invox.tenant.repository;

import com.invox.tenant.entity.Invitation;
import com.invox.tenant.entity.InvitationStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InvitationRepository extends JpaRepository<Invitation, UUID>, JpaSpecificationExecutor<Invitation> {

    Optional<Invitation> findByIdAndTenantId(UUID id, UUID tenantId);

    Optional<Invitation> findByTokenHash(String tokenHash);

    boolean existsByTenantIdAndEmailIgnoreCaseAndStatusAndExpiresAtAfter(
            UUID tenantId,
            String email,
            InvitationStatus status,
            Instant now
    );

    @Query("""
            SELECT i FROM Invitation i
            JOIN Tenant t ON t.id = i.tenantId
            WHERE LOWER(i.email) = LOWER(:email)
              AND i.status = com.invox.tenant.entity.InvitationStatus.INVITED
              AND i.expiresAt > :now
              AND t.status = com.invox.tenant.entity.TenantStatus.ACTIVE
            ORDER BY i.createdAt DESC
            """)
    List<Invitation> findPendingForEmail(@Param("email") String email, @Param("now") Instant now);

    @Query("""
            SELECT COUNT(i) FROM Invitation i
            JOIN Tenant t ON t.id = i.tenantId
            WHERE i.status = com.invox.tenant.entity.InvitationStatus.INVITED
              AND i.expiresAt > :now
              AND t.status = com.invox.tenant.entity.TenantStatus.ACTIVE
            """)
    long countActivePendingInvitations(@Param("now") Instant now);
}
