package com.invox.notification.repository;

import com.invox.notification.entity.PdfArtifact;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface PdfArtifactRepository extends JpaRepository<PdfArtifact, String> {

    Optional<PdfArtifact> findByArtifactKeyAndTenantId(String artifactKey, UUID tenantId);
}
