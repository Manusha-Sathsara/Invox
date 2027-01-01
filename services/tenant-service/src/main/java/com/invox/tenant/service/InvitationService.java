package com.invox.tenant.service;

import com.invox.security.InvoxPermission;
import com.invox.security.InvoxPrincipal;
import com.invox.security.WorkspaceRole;
import com.invox.tenant.dto.AcceptInvitationRequest;
import com.invox.tenant.dto.AcceptInvitationResponse;
import com.invox.tenant.dto.CreateInvitationRequest;
import com.invox.tenant.dto.InvitationCreatedResponse;
import com.invox.tenant.dto.InvitationResponse;
import com.invox.tenant.entity.AuditAction;
import com.invox.tenant.entity.Invitation;
import com.invox.tenant.entity.InvitationStatus;
import com.invox.tenant.entity.Membership;
import com.invox.tenant.entity.MembershipStatus;
import com.invox.tenant.entity.Tenant;
import com.invox.tenant.exception.InvitationExpiredException;
import com.invox.tenant.exception.TenantApiException;
import com.invox.tenant.repository.InvitationRepository;
import com.invox.tenant.repository.MembershipRepository;
import com.invox.tenant.repository.TenantRepository;
import com.invox.tenant.security.TokenHashUtil;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.Predicate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class InvitationService {

    private static final Duration INVITATION_TTL = Duration.ofDays(7);

    private final InvitationRepository invitationRepository;
    private final MembershipRepository membershipRepository;
    private final TenantRepository tenantRepository;
    private final TenantService tenantService;
    private final AuditLogService auditLogService;
    private final InvitationMailService invitationMailService;
    private final EntityManager entityManager;
    private final String frontendUrl;

    public InvitationService(
            InvitationRepository invitationRepository,
            MembershipRepository membershipRepository,
            TenantRepository tenantRepository,
            TenantService tenantService,
            AuditLogService auditLogService,
            InvitationMailService invitationMailService,
            EntityManager entityManager,
            @Value("${invox.frontend-url:http://localhost:5173}") String frontendUrl
    ) {
        this.invitationRepository = invitationRepository;
        this.membershipRepository = membershipRepository;
        this.tenantRepository = tenantRepository;
        this.tenantService = tenantService;
        this.auditLogService = auditLogService;
        this.invitationMailService = invitationMailService;
        this.entityManager = entityManager;
        this.frontendUrl = stripTrailingSlash(frontendUrl);
    }

    @Transactional
    public InvitationCreatedResponse createInvitation(InvoxPrincipal principal, CreateInvitationRequest request) {
        if (request.role() == WorkspaceRole.OWNER) {
            throw new TenantApiException(HttpStatus.BAD_REQUEST, "Cannot invite a user directly as OWNER");
        }

        UUID tenantId = tenantService.requireTenantId();
        Tenant tenant = tenantService.requireActiveTenantForUpdate(tenantId);
        tenantService.requireManagerMember(tenantId, principal.sub());

        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        if (membershipRepository.existsByTenantIdAndEmailIgnoreCaseAndStatus(
                tenantId, normalizedEmail, MembershipStatus.ACTIVE
        )) {
            throw new TenantApiException(HttpStatus.CONFLICT, "User is already an active member of this workspace");
        }
        if (membershipRepository.existsByTenantIdAndEmailIgnoreCaseAndStatus(
                tenantId, normalizedEmail, MembershipStatus.SUSPENDED
        )) {
            throw new TenantApiException(
                    HttpStatus.CONFLICT,
                    "User is currently suspended in this workspace; reactivate the member instead of inviting"
            );
        }

        Instant now = Instant.now();
        if (invitationRepository.existsByTenantIdAndEmailIgnoreCaseAndStatusAndExpiresAtAfter(
                tenantId, normalizedEmail, InvitationStatus.INVITED, now
        )) {
            throw new TenantApiException(
                    HttpStatus.CONFLICT,
                    "An active invitation already exists for this email; resend or revoke it instead"
            );
        }

        String rawToken = TokenHashUtil.generateToken();
        Instant expiresAt = now.plus(INVITATION_TTL);

        Invitation invitation = new Invitation();
        invitation.setTenantId(tenantId);
        invitation.setEmail(normalizedEmail);
        invitation.setRole(request.role());
        invitation.setTokenHash(TokenHashUtil.sha256Hex(rawToken));
        invitation.setInvitedBySub(principal.sub());
        invitation.setStatus(InvitationStatus.INVITED);
        invitation.setExpiresAt(expiresAt);
        invitation = invitationRepository.saveAndFlush(invitation);

        auditLogService.record(
                tenantId,
                principal.sub(),
                principal.email(),
                AuditAction.INVITE_CREATED,
                "INVITATION",
                invitation.getId().toString(),
                null,
                snapshotInvitation(invitation)
        );

        String inviteUrl = buildInviteUrl(rawToken);
        invitationMailService.sendInvitation(
                normalizedEmail,
                tenant.getName(),
                invitation.getRole(),
                inviteUrl,
                expiresAt
        );

        return InvitationCreatedResponse.from(invitation, inviteUrl);
    }

    @Transactional(readOnly = true)
    public Page<InvitationResponse> listInvitations(
            InvoxPrincipal principal,
            InvitationStatus status,
            Pageable pageable
    ) {
        UUID tenantId = tenantService.requireTenantId();
        Tenant tenant = tenantService.requireActiveTenant(tenantId);
        tenantService.requireActiveMemberWithPermission(tenantId, principal.sub(), InvoxPermission.MEMBERS_INVITE);

        Specification<Invitation> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("tenantId"), tenantId));
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return invitationRepository.findAll(spec, pageable)
                .map(inv -> InvitationResponse.from(inv, tenant.getSlug(), tenant.getName()));
    }

    @Transactional
    public InvitationCreatedResponse resendInvitation(InvoxPrincipal principal, UUID invitationId) {
        UUID tenantId = tenantService.requireTenantId();
        Tenant tenant = tenantService.requireActiveTenantForUpdate(tenantId);
        tenantService.requireManagerMember(tenantId, principal.sub());

        Invitation invitation = invitationRepository.findByIdAndTenantId(invitationId, tenantId)
                .orElseThrow(() -> new TenantApiException(HttpStatus.NOT_FOUND, "Invitation not found"));

        if (invitation.getStatus() != InvitationStatus.INVITED && invitation.getStatus() != InvitationStatus.EXPIRED) {
            throw new TenantApiException(HttpStatus.CONFLICT, "Only pending or expired invitations can be resent");
        }

        Map<String, Object> before = snapshotInvitation(invitation);
        String rawToken = TokenHashUtil.generateToken();
        Instant expiresAt = Instant.now().plus(INVITATION_TTL);

        invitation.setTokenHash(TokenHashUtil.sha256Hex(rawToken));
        invitation.setStatus(InvitationStatus.INVITED);
        invitation.setExpiresAt(expiresAt);
        invitation = invitationRepository.saveAndFlush(invitation);

        auditLogService.record(
                tenantId,
                principal.sub(),
                principal.email(),
                AuditAction.INVITE_RESENT,
                "INVITATION",
                invitation.getId().toString(),
                before,
                snapshotInvitation(invitation)
        );

        String inviteUrl = buildInviteUrl(rawToken);
        invitationMailService.sendInvitation(
                invitation.getEmail(),
                tenant.getName(),
                invitation.getRole(),
                inviteUrl,
                expiresAt
        );

        return InvitationCreatedResponse.from(invitation, inviteUrl);
    }

    @Transactional
    public void revokeInvitation(InvoxPrincipal principal, UUID invitationId) {
        UUID tenantId = tenantService.requireTenantId();
        tenantService.requireActiveTenantForUpdate(tenantId);
        tenantService.requireManagerMember(tenantId, principal.sub());

        Invitation invitation = invitationRepository.findByIdAndTenantId(invitationId, tenantId)
                .orElseThrow(() -> new TenantApiException(HttpStatus.NOT_FOUND, "Invitation not found"));

        if (invitation.getStatus() != InvitationStatus.INVITED) {
            throw new TenantApiException(HttpStatus.CONFLICT, "Only pending invitations can be revoked");
        }

        Map<String, Object> before = snapshotInvitation(invitation);
        invitation.setStatus(InvitationStatus.REVOKED);
        invitation = invitationRepository.save(invitation);

        auditLogService.record(
                tenantId,
                principal.sub(),
                principal.email(),
                AuditAction.INVITE_REVOKED,
                "INVITATION",
                invitation.getId().toString(),
                before,
                snapshotInvitation(invitation)
        );
    }

    @Transactional(readOnly = true)
    public List<InvitationResponse> listMyInvitations(InvoxPrincipal principal) {
        if (principal.superAdminEligible()) {
            return List.of();
        }
        String email = TenantService.requireEmail(principal);
        List<Invitation> invitations = invitationRepository.findPendingForEmail(email, Instant.now());
        if (invitations.isEmpty()) {
            return List.of();
        }
        List<UUID> tenantIds = invitations.stream().map(Invitation::getTenantId).distinct().toList();
        Map<UUID, Tenant> tenantsById = tenantRepository.findAllById(tenantIds).stream()
                .collect(Collectors.toMap(Tenant::getId, Function.identity()));

        List<InvitationResponse> responses = new ArrayList<>(invitations.size());
        for (Invitation invitation : invitations) {
            Tenant tenant = tenantsById.get(invitation.getTenantId());
            if (tenant != null) {
                responses.add(InvitationResponse.from(invitation, tenant.getSlug(), tenant.getName()));
            }
        }
        return responses;
    }

    @Transactional(noRollbackFor = InvitationExpiredException.class)
    public AcceptInvitationResponse acceptInvitation(InvoxPrincipal principal, AcceptInvitationRequest request) {
        if (principal.superAdminEligible()) {
            throw new TenantApiException(
                    HttpStatus.FORBIDDEN,
                    "Platform operator accounts cannot join customer workspaces.",
                    TenantService.ERROR_CODE_PLATFORM_OPERATOR_RESTRICTED
            );
        }
        String actorEmail = TenantService.requireEmail(principal);
        boolean hasToken = request.token() != null && !request.token().isBlank();
        boolean hasId = request.invitationId() != null;
        if (!hasToken && !hasId) {
            throw new TenantApiException(HttpStatus.BAD_REQUEST, "Either invitation token or invitationId is required");
        }

        String presentedTokenHash = hasToken ? TokenHashUtil.sha256Hex(request.token().trim()) : null;
        Invitation invitation = (hasToken
                ? invitationRepository.findByTokenHash(presentedTokenHash)
                : invitationRepository.findById(request.invitationId()))
                .orElseThrow(() -> new TenantApiException(HttpStatus.NOT_FOUND, "Invitation not found"));

        // Verify email ownership before acquiring lock or revealing invitation lifecycle state.
        if (!invitation.getEmail().equalsIgnoreCase(actorEmail)) {
            throw new TenantApiException(HttpStatus.FORBIDDEN, "Invitation does not match the authenticated user email");
        }

        Tenant tenant = tenantService.requireActiveTenantForUpdate(invitation.getTenantId());
        // Re-read after locking the tenant row so concurrent revoke/resend/accept cannot use a stale L1 snapshot.
        entityManager.refresh(invitation);

        if (hasToken && !presentedTokenHash.equals(invitation.getTokenHash())) {
            throw new TenantApiException(HttpStatus.NOT_FOUND, "Invitation not found");
        }
        if (!invitation.getEmail().equalsIgnoreCase(actorEmail)) {
            throw new TenantApiException(HttpStatus.FORBIDDEN, "Invitation does not match the authenticated user email");
        }
        assertInvitationActionable(invitation);

        Optional<Membership> existingOpt = membershipRepository.findByTenantIdAndUserSub(tenant.getId(), principal.sub());
        Membership membership;
        if (existingOpt.isPresent()) {
            membership = existingOpt.get();
            if (membership.getStatus() == MembershipStatus.ACTIVE) {
                throw new TenantApiException(HttpStatus.CONFLICT, "You are already an active member of this workspace");
            }
            if (membership.getStatus() == MembershipStatus.SUSPENDED) {
                throw new TenantApiException(
                        HttpStatus.CONFLICT,
                        "Your membership in this workspace is suspended; ask an administrator to reactivate your account"
                );
            }
            membership.setEmail(actorEmail);
            membership.setRole(invitation.getRole());
            membership.setStatus(MembershipStatus.ACTIVE);
            membership.incrementVersion();
        } else {
            membership = new Membership();
            membership.setTenantId(tenant.getId());
            membership.setUserSub(principal.sub());
            membership.setEmail(actorEmail);
            membership.setRole(invitation.getRole());
            membership.setStatus(MembershipStatus.ACTIVE);
            membership.setMembershipVer(1L);
        }
        membership = membershipRepository.save(membership);

        Map<String, Object> before = snapshotInvitation(invitation);
        invitation.setStatus(InvitationStatus.ACCEPTED);
        invitation = invitationRepository.save(invitation);

        auditLogService.record(
                tenant.getId(),
                principal.sub(),
                actorEmail,
                AuditAction.INVITE_ACCEPTED,
                "INVITATION",
                invitation.getId().toString(),
                before,
                snapshotInvitation(invitation)
        );

        return new AcceptInvitationResponse(
                tenant.getId(),
                tenant.getSlug(),
                tenant.getName(),
                membership.getId(),
                membership.getRole(),
                membership.getStatus(),
                membership.getMembershipVer()
        );
    }

    @Transactional(noRollbackFor = InvitationExpiredException.class)
    public InvitationResponse declineInvitation(InvoxPrincipal principal, UUID invitationId) {
        String actorEmail = TenantService.requireEmail(principal);
        Invitation invitation = invitationRepository.findById(invitationId)
                .orElseThrow(() -> new TenantApiException(HttpStatus.NOT_FOUND, "Invitation not found"));

        if (!invitation.getEmail().equalsIgnoreCase(actorEmail)) {
            throw new TenantApiException(HttpStatus.FORBIDDEN, "Invitation does not match the authenticated user email");
        }

        Tenant tenant = tenantService.requireActiveTenantForUpdate(invitation.getTenantId());
        // Re-read after locking the tenant row so concurrent revoke/accept/decline cannot use a stale L1 snapshot.
        entityManager.refresh(invitation);

        if (!invitation.getEmail().equalsIgnoreCase(actorEmail)) {
            throw new TenantApiException(HttpStatus.FORBIDDEN, "Invitation does not match the authenticated user email");
        }
        assertInvitationActionable(invitation);

        Map<String, Object> before = snapshotInvitation(invitation);
        invitation.setStatus(InvitationStatus.DECLINED);
        invitation = invitationRepository.save(invitation);

        auditLogService.record(
                tenant.getId(),
                principal.sub(),
                actorEmail,
                AuditAction.INVITE_DECLINED,
                "INVITATION",
                invitation.getId().toString(),
                before,
                snapshotInvitation(invitation)
        );
        return InvitationResponse.from(invitation, tenant.getSlug(), tenant.getName());
    }

    private void assertInvitationActionable(Invitation invitation) {
        if (invitation.getStatus() == InvitationStatus.EXPIRED) {
            throw new InvitationExpiredException("Invitation has expired");
        }
        if (invitation.getStatus() != InvitationStatus.INVITED) {
            throw new TenantApiException(HttpStatus.CONFLICT, "Invitation is no longer active");
        }
        if (!invitation.getExpiresAt().isAfter(Instant.now())) {
            invitation.setStatus(InvitationStatus.EXPIRED);
            invitationRepository.saveAndFlush(invitation);
            throw new InvitationExpiredException("Invitation has expired");
        }
    }

    private String buildInviteUrl(String rawToken) {
        return frontendUrl + "/invitations/accept?token=" + rawToken;
    }

    private static String stripTrailingSlash(String url) {
        String trimmed = url == null ? "http://localhost:5173" : url.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static Map<String, Object> snapshotInvitation(Invitation invitation) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", invitation.getId());
        map.put("email", invitation.getEmail());
        map.put("role", invitation.getRole().name());
        map.put("status", invitation.getStatus().name());
        map.put("expiresAt", invitation.getExpiresAt().toString());
        return map;
    }
}
