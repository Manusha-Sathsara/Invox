package com.invox.notification.storage;

import com.invox.notification.entity.PdfArtifact;
import com.invox.notification.repository.PdfArtifactRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Database-backed {@link PdfStoragePort} persisting rendered PDFs inside
 * {@code notification.pdf_artifacts} so multiple service replicas share artifacts consistently.
 */
@Component
@RequiredArgsConstructor
public class DatabasePdfStorageAdapter implements PdfStoragePort {

    private static final UUID NIL_TENANT = new UUID(0L, 0L);

    private final PdfArtifactRepository artifactRepository;

    @Override
    @Transactional
    public void store(UUID tenantId, String key, byte[] content, String etag, Instant expiresAt) {
        requireNonNilTenant(tenantId);
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("artifact key must not be blank");
        }
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("artifact content must not be empty");
        }
        if (etag == null || etag.isBlank()) {
            throw new IllegalArgumentException("artifact etag must not be blank");
        }

        Optional<PdfArtifact> existing = artifactRepository.findById(key);
        if (existing.isPresent()) {
            PdfArtifact artifact = existing.get();
            if (!tenantId.equals(artifact.getTenantId())) {
                throw new IllegalStateException("Artifact key belongs to a different tenant");
            }
            artifact.setContent(content);
            artifact.setEtag(etag);
            artifact.setExpiresAt(expiresAt);
            artifactRepository.save(artifact);
            return;
        }

        artifactRepository.save(PdfArtifact.builder()
                .artifactKey(key)
                .tenantId(tenantId)
                .content(content)
                .etag(etag)
                .expiresAt(expiresAt)
                .createdAt(Instant.now())
                .build());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<StoredPdf> load(UUID tenantId, String key) {
        requireNonNilTenant(tenantId);
        if (key == null || key.isBlank()) {
            return Optional.empty();
        }
        return artifactRepository.findByArtifactKeyAndTenantId(key, tenantId)
                .filter(artifact -> artifact.getExpiresAt() == null || artifact.getExpiresAt().isAfter(Instant.now()))
                .map(artifact -> new StoredPdf(
                        artifact.getArtifactKey(),
                        artifact.getTenantId(),
                        artifact.getContent(),
                        artifact.getEtag(),
                        artifact.getExpiresAt(),
                        artifact.getCreatedAt()
                ));
    }

    private static void requireNonNilTenant(UUID tenantId) {
        if (tenantId == null || NIL_TENANT.equals(tenantId)) {
            throw new IllegalArgumentException("Valid non-nil tenantId is required");
        }
    }
}
