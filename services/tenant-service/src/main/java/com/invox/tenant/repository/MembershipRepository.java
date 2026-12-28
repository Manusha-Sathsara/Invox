package com.invox.tenant.repository;

import com.invox.security.WorkspaceRole;
import com.invox.tenant.entity.Membership;
import com.invox.tenant.entity.MembershipStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MembershipRepository extends JpaRepository<Membership, UUID>, JpaSpecificationExecutor<Membership> {

    Optional<Membership> findByTenantIdAndUserSub(UUID tenantId, String userSub);

    Optional<Membership> findByIdAndTenantId(UUID id, UUID tenantId);

    boolean existsByTenantIdAndEmailIgnoreCaseAndStatus(UUID tenantId, String email, MembershipStatus status);

    long countByTenantIdAndStatusAndRole(UUID tenantId, MembershipStatus status, WorkspaceRole role);

    @Query("""
            SELECT m FROM Membership m
            JOIN Tenant t ON t.id = m.tenantId
            WHERE m.userSub = :userSub
              AND m.status = com.invox.tenant.entity.MembershipStatus.ACTIVE
              AND t.status <> com.invox.tenant.entity.TenantStatus.DELETED
            ORDER BY t.createdAt ASC
            """)
    List<Membership> findActiveMembershipsForUser(@Param("userSub") String userSub);
}
