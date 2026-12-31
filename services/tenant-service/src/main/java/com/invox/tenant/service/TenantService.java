package com.invox.tenant.service;

import com.invox.security.DualTokenAuthFilter;
import com.invox.security.InvoxPermission;
import com.invox.security.InvoxPrincipal;
import com.invox.security.TenantContext;
import com.invox.security.WorkspaceRole;
import com.invox.tenant.dto.AuditLogResponse;
import com.invox.tenant.dto.ChangeRoleRequest;
import com.invox.tenant.dto.ContextTokenResponse;
import com.invox.tenant.dto.CreateWorkspaceRequest;
import com.invox.tenant.dto.IdentityProfileResponse;
import org.springframework.security.core.Authentication;
import com.invox.tenant.dto.MemberResponse;
import com.invox.tenant.dto.MyWorkspaceResponse;
import com.invox.tenant.dto.OwnershipTransferResponse;
import com.invox.tenant.dto.SlugAvailabilityResponse;
import com.invox.tenant.dto.TransferOwnershipRequest;
import com.invox.tenant.dto.UpdateWorkspaceRequest;
import com.invox.tenant.dto.WorkspaceResponse;
import com.invox.tenant.entity.AuditAction;
import com.invox.tenant.entity.Membership;
import com.invox.tenant.entity.MembershipStatus;
import com.invox.tenant.entity.Tenant;
import com.invox.tenant.entity.TenantStatus;
import com.invox.tenant.exception.TenantApiException;
import com.invox.tenant.repository.MembershipRepository;
import com.invox.tenant.repository.TenantRepository;
import com.invox.tenant.security.WorkspaceTokenService;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class TenantService {

    public static final String ERROR_CODE_TENANT_SUSPENDED = "TENANT_SUSPENDED";
    public static final String ERROR_CODE_PLATFORM_OPERATOR_RESTRICTED = "PLATFORM_OPERATOR_RESTRICTED";
    private static final Pattern SLUG_PATTERN = Pattern.compile("^[a-z0-9-]{3,64}$");
    private static final Set<String> RESERVED_SLUGS = Set.of(
            "me", "current", "invitations", "my-workspaces", "check-slug", "admin", "api", "system", "well-known"
    );

    private final TenantRepository tenantRepository;
    private final MembershipRepository membershipRepository;
    private final WorkspaceTokenService workspaceTokenService;
    private final AuditLogService auditLogService;

    public TenantService(
            TenantRepository tenantRepository,
            MembershipRepository membershipRepository,
            WorkspaceTokenService workspaceTokenService,
            AuditLogService auditLogService
    ) {
        this.tenantRepository = tenantRepository;
        this.membershipRepository = membershipRepository;
        this.workspaceTokenService = workspaceTokenService;
        this.auditLogService = auditLogService;
    }

    @Transactional
    public WorkspaceResponse createWorkspace(InvoxPrincipal principal, CreateWorkspaceRequest request) {
        if (principal.superAdminEligible()) {
            throw new TenantApiException(
                    HttpStatus.FORBIDDEN,
                    "Platform operator accounts cannot create customer workspaces. Sign in with a customer account instead.",
                    ERROR_CODE_PLATFORM_OPERATOR_RESTRICTED
            );
        }
        String email = requireEmail(principal);
        String slug = normalizeSlug(request.slug());
        if (!SLUG_PATTERN.matcher(slug).matches()) {
            throw new TenantApiException(HttpStatus.BAD_REQUEST, "Slug must be 3-64 lowercase alphanumeric or hyphen characters");
        }
        if (RESERVED_SLUGS.contains(slug)) {
            throw new TenantApiException(HttpStatus.BAD_REQUEST, "Slug '" + slug + "' is reserved");
        }
        if (tenantRepository.existsBySlug(slug)) {
            throw new TenantApiException(HttpStatus.CONFLICT, "Workspace slug '" + slug + "' is already taken");
        }

        String currency = normalizeCurrency(request.currency() != null ? request.currency() : "USD");

        Tenant tenant = new Tenant();
        tenant.setName(request.name().trim());
        tenant.setSlug(slug);
        tenant.setStatus(TenantStatus.ACTIVE);
        tenant.setCurrency(currency);
        tenant.setHasIssuedInvoice(false);
        tenant.setDefaultTaxRate(request.defaultTaxRate() != null ? request.defaultTaxRate() : new BigDecimal("0.00"));
        tenant.setInvoicePrefix(hasText(request.invoicePrefix()) ? request.invoicePrefix().trim() : "INV");
        tenant.setPaymentTermsDays(request.paymentTermsDays() != null ? request.paymentTermsDays() : 30);
        tenant.setTaxId(trimToNull(request.taxId()));
        tenant.setAddress(trimToNull(request.address()));
        tenant.setLogoUrl(trimToNull(request.logoUrl()));
        tenant.setBankInstructions(trimToNull(request.bankInstructions()));
        tenant = tenantRepository.save(tenant);

        Membership owner = new Membership();
        owner.setTenantId(tenant.getId());
        owner.setUserSub(principal.sub());
        owner.setEmail(email);
        owner.setRole(WorkspaceRole.OWNER);
        owner.setStatus(MembershipStatus.ACTIVE);
        owner.setMembershipVer(1L);
        membershipRepository.save(owner);

        auditLogService.record(
                tenant.getId(),
                principal.sub(),
                email,
                AuditAction.WORKSPACE_CREATED,
                "TENANT",
                tenant.getId().toString(),
                null,
                snapshotTenant(tenant)
        );

        return WorkspaceResponse.from(tenant);
    }

    @Transactional(readOnly = true)
    public List<MyWorkspaceResponse> listMyWorkspaces(InvoxPrincipal principal) {
        if (principal.superAdminEligible()) {
            return List.of();
        }
        List<Membership> memberships = membershipRepository.findActiveMembershipsForUser(principal.sub());
        if (memberships.isEmpty()) {
            return List.of();
        }
        List<UUID> tenantIds = memberships.stream().map(Membership::getTenantId).toList();
        Map<UUID, Tenant> tenantsById = tenantRepository.findAllById(tenantIds).stream()
                .collect(Collectors.toMap(Tenant::getId, Function.identity()));

        List<MyWorkspaceResponse> result = new ArrayList<>(memberships.size());
        for (Membership membership : memberships) {
            Tenant tenant = tenantsById.get(membership.getTenantId());
            if (tenant == null || tenant.getStatus() == TenantStatus.DELETED) {
                continue;
            }
            result.add(new MyWorkspaceResponse(
                    tenant.getId(),
                    tenant.getSlug(),
                    tenant.getName(),
                    tenant.getStatus(),
                    tenant.getCurrency(),
                    tenant.isHasIssuedInvoice(),
                    membership.getRole(),
                    membership.getStatus(),
                    membership.getMembershipVer()
            ));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public SlugAvailabilityResponse checkSlug(String rawSlug) {
        String slug = normalizeSlug(rawSlug);
        boolean available = SLUG_PATTERN.matcher(slug).matches()
                && !RESERVED_SLUGS.contains(slug)
                && !tenantRepository.existsBySlug(slug);
        return new SlugAvailabilityResponse(slug, available);
    }

    @Transactional(readOnly = true)
    public IdentityProfileResponse getMyIdentity(InvoxPrincipal principal, Authentication authentication) {
        boolean superAdminActive = authentication != null && authentication.getAuthorities().stream()
                .anyMatch(a -> DualTokenAuthFilter.PLATFORM_READ_AUTHORITY.equals(a.getAuthority()));
        return new IdentityProfileResponse(
                principal.sub(),
                principal.email(),
                principal.superAdminEligible(),
                superAdminActive
        );
    }

    @Transactional(readOnly = true)
    public ContextTokenResponse issueContextToken(InvoxPrincipal principal, String rawSlug) {
        if (principal.superAdminEligible()) {
            throw new TenantApiException(
                    HttpStatus.FORBIDDEN,
                    "Platform operator accounts cannot access customer workspaces. Sign in with a customer account instead.",
                    ERROR_CODE_PLATFORM_OPERATOR_RESTRICTED
            );
        }
        String slug = normalizeSlug(rawSlug);
        Tenant tenant = tenantRepository.findBySlug(slug)
                .filter(t -> t.getStatus() != TenantStatus.DELETED)
                .orElseThrow(() -> new TenantApiException(HttpStatus.FORBIDDEN, "Access to workspace denied"));

        Membership membership = membershipRepository.findByTenantIdAndUserSub(tenant.getId(), principal.sub())
                .filter(m -> m.getStatus() == MembershipStatus.ACTIVE)
                .orElseThrow(() -> new TenantApiException(HttpStatus.FORBIDDEN, "User is not an active member of this workspace"));

        // Reveal TENANT_SUSPENDED only after confirming active membership so outsiders cannot enumerate slugs.
        if (tenant.getStatus() == TenantStatus.SUSPENDED) {
            throw new TenantApiException(
                    HttpStatus.FORBIDDEN,
                    "Workspace is suspended",
                    ERROR_CODE_TENANT_SUSPENDED
            );
        }
        if (tenant.getStatus() != TenantStatus.ACTIVE) {
            throw new TenantApiException(HttpStatus.FORBIDDEN, "Access to workspace denied");
        }

        WorkspaceTokenService.IssuedWorkspaceToken issued = workspaceTokenService.mint(
                principal.sub(),
                hasText(principal.email()) ? principal.email() : membership.getEmail(),
                tenant.getId(),
                membership.getRole(),
                membership.getMembershipVer()
        );

        return new ContextTokenResponse(
                issued.token(),
                issued.expiresIn(),
                tenant.getId(),
                tenant.getSlug(),
                tenant.getName(),
                tenant.getCurrency(),
                membership.getRole(),
                membership.getMembershipVer()
        );
    }

    @Transactional(readOnly = true)
    public WorkspaceResponse getCurrentWorkspace(InvoxPrincipal principal) {
        UUID tenantId = requireTenantId();
        Tenant tenant = requireActiveTenant(tenantId);
        requireActiveMemberWithPermission(tenantId, principal.sub(), InvoxPermission.MEMBERS_READ);
        return WorkspaceResponse.from(tenant);
    }

    @Transactional
    public WorkspaceResponse updateCurrentWorkspace(InvoxPrincipal principal, UpdateWorkspaceRequest request) {
        UUID tenantId = requireTenantId();
        Tenant tenant = requireActiveTenantForUpdate(tenantId);
        Membership actor = requireActiveMember(tenantId, principal.sub());
        if (actor.getRole() != WorkspaceRole.OWNER && actor.getRole() != WorkspaceRole.ADMIN) {
            throw new TenantApiException(HttpStatus.FORBIDDEN, "Insufficient role to update workspace settings");
        }

        Map<String, Object> before = snapshotTenant(tenant);

        if (request.currency() != null) {
            String requestedCurrency = normalizeCurrency(request.currency());
            if (!requestedCurrency.equals(tenant.getCurrency())) {
                if (tenant.isHasIssuedInvoice()) {
                    throw new TenantApiException(
                            HttpStatus.CONFLICT,
                            "Workspace currency cannot be changed after an invoice has been issued"
                    );
                }
                tenant.setCurrency(requestedCurrency);
            }
        }

        tenant.setName(request.name().trim());
        if (request.defaultTaxRate() != null) {
            tenant.setDefaultTaxRate(request.defaultTaxRate());
        }
        if (hasText(request.invoicePrefix())) {
            tenant.setInvoicePrefix(request.invoicePrefix().trim());
        }
        if (request.paymentTermsDays() != null) {
            tenant.setPaymentTermsDays(request.paymentTermsDays());
        }
        tenant.setTaxId(trimToNull(request.taxId()));
        tenant.setAddress(trimToNull(request.address()));
        tenant.setLogoUrl(trimToNull(request.logoUrl()));
        tenant.setBankInstructions(trimToNull(request.bankInstructions()));
        tenant = tenantRepository.saveAndFlush(tenant);

        auditLogService.record(
                tenant.getId(),
                principal.sub(),
                principal.email(),
                AuditAction.WORKSPACE_UPDATED,
                "TENANT",
                tenant.getId().toString(),
                before,
                snapshotTenant(tenant)
        );
        return WorkspaceResponse.from(tenant);
    }

    @Transactional
    public void deleteCurrentWorkspace(InvoxPrincipal principal) {
        UUID tenantId = requireTenantId();
        Tenant tenant = requireNonDeletedTenantForUpdate(tenantId);
        Membership actor = requireActiveMember(tenantId, principal.sub());
        if (actor.getRole() != WorkspaceRole.OWNER) {
            throw new TenantApiException(HttpStatus.FORBIDDEN, "Only the workspace OWNER can delete this workspace");
        }

        Map<String, Object> before = snapshotTenant(tenant);
        tenant.setStatus(TenantStatus.DELETED);
        tenant = tenantRepository.save(tenant);

        auditLogService.record(
                tenant.getId(),
                principal.sub(),
                principal.email(),
                AuditAction.WORKSPACE_DELETED,
                "TENANT",
                tenant.getId().toString(),
                before,
                snapshotTenant(tenant)
        );
    }

    @Transactional
    public WorkspaceResponse lockCurrency(InvoxPrincipal principal) {
        UUID tenantId = requireTenantId();
        Tenant tenant = requireActiveTenantForUpdate(tenantId);
        requireActiveMemberWithPermission(tenantId, principal.sub(), InvoxPermission.INVOICES_ISSUE);
        if (!tenant.isHasIssuedInvoice()) {
            Map<String, Object> before = snapshotTenant(tenant);
            tenant.setHasIssuedInvoice(true);
            tenant = tenantRepository.saveAndFlush(tenant);
            auditLogService.record(
                    tenant.getId(),
                    principal.sub(),
                    principal.email(),
                    AuditAction.CURRENCY_LOCKED,
                    "TENANT",
                    tenant.getId().toString(),
                    before,
                    snapshotTenant(tenant)
            );
        }
        return WorkspaceResponse.from(tenant);
    }

    @Transactional(readOnly = true)
    public Page<MemberResponse> listMembers(
            InvoxPrincipal principal,
            WorkspaceRole role,
            MembershipStatus status,
            String queryText,
            Pageable pageable
    ) {
        UUID tenantId = requireTenantId();
        requireActiveTenant(tenantId);
        requireActiveMemberWithPermission(tenantId, principal.sub(), InvoxPermission.MEMBERS_READ);
        Specification<Membership> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("tenantId"), tenantId));
            if (role != null) {
                predicates.add(cb.equal(root.get("role"), role));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (hasText(queryText)) {
                String pattern = "%" + queryText.trim().toLowerCase(Locale.ROOT) + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("email")), pattern),
                        cb.like(cb.lower(cb.coalesce(root.get("displayName"), "")), pattern)
                ));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return membershipRepository.findAll(spec, pageable).map(MemberResponse::from);
    }

    @Transactional
    public MemberResponse changeMemberRole(InvoxPrincipal principal, UUID membershipId, ChangeRoleRequest request) {
        if (request.role() == WorkspaceRole.OWNER) {
            throw new TenantApiException(
                    HttpStatus.BAD_REQUEST,
                    "Cannot assign OWNER role directly; use ownership transfer instead"
            );
        }

        UUID tenantId = requireTenantId();
        requireActiveTenantForUpdate(tenantId);
        Membership actor = requireManagerMember(tenantId, principal.sub());
        Membership target = requireMemberInTenant(membershipId, tenantId);

        assertCanManageTarget(actor, target);
        if (target.getStatus() == MembershipStatus.REMOVED) {
            throw new TenantApiException(HttpStatus.CONFLICT, "Cannot change role of a removed member");
        }
        if (target.getRole() == request.role()) {
            return MemberResponse.from(target);
        }
        if (target.getRole() == WorkspaceRole.OWNER && target.getStatus() == MembershipStatus.ACTIVE) {
            assertNotLastActiveOwner(tenantId, "Cannot demote the last active OWNER");
        }

        Map<String, Object> before = snapshotMember(target);
        target.setRole(request.role());
        target.incrementVersion();
        target = membershipRepository.save(target);

        auditLogService.record(
                tenantId,
                principal.sub(),
                principal.email(),
                AuditAction.MEMBER_ROLE_CHANGED,
                "MEMBERSHIP",
                target.getId().toString(),
                before,
                snapshotMember(target)
        );
        return MemberResponse.from(target);
    }

    @Transactional
    public MemberResponse suspendMember(InvoxPrincipal principal, UUID membershipId) {
        UUID tenantId = requireTenantId();
        requireActiveTenantForUpdate(tenantId);
        Membership actor = requireManagerMember(tenantId, principal.sub());
        Membership target = requireMemberInTenant(membershipId, tenantId);

        assertCanManageTarget(actor, target);
        if (target.getStatus() == MembershipStatus.REMOVED) {
            throw new TenantApiException(HttpStatus.CONFLICT, "Cannot suspend a removed member");
        }
        if (target.getStatus() == MembershipStatus.SUSPENDED) {
            return MemberResponse.from(target);
        }
        if (target.getRole() == WorkspaceRole.OWNER && target.getStatus() == MembershipStatus.ACTIVE) {
            assertNotLastActiveOwner(tenantId, "Cannot suspend the last active OWNER");
        }

        Map<String, Object> before = snapshotMember(target);
        target.setStatus(MembershipStatus.SUSPENDED);
        target.incrementVersion();
        target = membershipRepository.save(target);

        auditLogService.record(
                tenantId,
                principal.sub(),
                principal.email(),
                AuditAction.MEMBER_SUSPENDED,
                "MEMBERSHIP",
                target.getId().toString(),
                before,
                snapshotMember(target)
        );
        return MemberResponse.from(target);
    }

    @Transactional
    public MemberResponse reactivateMember(InvoxPrincipal principal, UUID membershipId) {
        UUID tenantId = requireTenantId();
        requireActiveTenantForUpdate(tenantId);
        Membership actor = requireManagerMember(tenantId, principal.sub());
        Membership target = requireMemberInTenant(membershipId, tenantId);

        assertCanManageTarget(actor, target);
        if (target.getStatus() == MembershipStatus.REMOVED) {
            throw new TenantApiException(HttpStatus.CONFLICT, "Removed members must be re-invited to rejoin");
        }
        if (target.getStatus() == MembershipStatus.ACTIVE) {
            return MemberResponse.from(target);
        }

        Map<String, Object> before = snapshotMember(target);
        target.setStatus(MembershipStatus.ACTIVE);
        target.incrementVersion();
        target = membershipRepository.save(target);

        auditLogService.record(
                tenantId,
                principal.sub(),
                principal.email(),
                AuditAction.MEMBER_REACTIVATED,
                "MEMBERSHIP",
                target.getId().toString(),
                before,
                snapshotMember(target)
        );
        return MemberResponse.from(target);
    }

    @Transactional
    public void removeMember(InvoxPrincipal principal, UUID membershipId) {
        UUID tenantId = requireTenantId();
        requireActiveTenantForUpdate(tenantId);
        Membership actor = requireManagerMember(tenantId, principal.sub());
        Membership target = requireMemberInTenant(membershipId, tenantId);

        assertCanManageTarget(actor, target);
        if (target.getStatus() == MembershipStatus.REMOVED) {
            return;
        }
        if (target.getRole() == WorkspaceRole.OWNER && target.getStatus() == MembershipStatus.ACTIVE) {
            assertNotLastActiveOwner(tenantId, "Cannot remove the last active OWNER");
        }

        Map<String, Object> before = snapshotMember(target);
        target.setStatus(MembershipStatus.REMOVED);
        target.incrementVersion();
        target = membershipRepository.save(target);

        auditLogService.record(
                tenantId,
                principal.sub(),
                principal.email(),
                AuditAction.MEMBER_REMOVED,
                "MEMBERSHIP",
                target.getId().toString(),
                before,
                snapshotMember(target)
        );
    }

    @Transactional
    public void leaveWorkspace(InvoxPrincipal principal) {
        UUID tenantId = requireTenantId();
        requireActiveTenantForUpdate(tenantId);
        Membership self = membershipRepository.findByTenantIdAndUserSub(tenantId, principal.sub())
                .orElseThrow(() -> new TenantApiException(HttpStatus.NOT_FOUND, "Membership not found in this workspace"));

        if (self.getStatus() == MembershipStatus.REMOVED) {
            throw new TenantApiException(HttpStatus.CONFLICT, "You have already left this workspace");
        }
        if (self.getRole() == WorkspaceRole.OWNER && self.getStatus() == MembershipStatus.ACTIVE) {
            assertNotLastActiveOwner(tenantId, "Last active OWNER cannot leave; transfer ownership first");
        }

        Map<String, Object> before = snapshotMember(self);
        self.setStatus(MembershipStatus.REMOVED);
        self.incrementVersion();
        self = membershipRepository.save(self);

        auditLogService.record(
                tenantId,
                principal.sub(),
                principal.email(),
                AuditAction.MEMBER_LEFT,
                "MEMBERSHIP",
                self.getId().toString(),
                before,
                snapshotMember(self)
        );
    }

    @Transactional
    public OwnershipTransferResponse transferOwnership(InvoxPrincipal principal, TransferOwnershipRequest request) {
        UUID tenantId = requireTenantId();
        requireActiveTenantForUpdate(tenantId);

        Membership currentOwner = requireActiveMember(tenantId, principal.sub());
        if (currentOwner.getRole() != WorkspaceRole.OWNER) {
            throw new TenantApiException(HttpStatus.FORBIDDEN, "Only an active OWNER can transfer ownership");
        }

        Membership target = requireMemberInTenant(request.targetMembershipId(), tenantId);
        if (target.getId().equals(currentOwner.getId())) {
            throw new TenantApiException(HttpStatus.BAD_REQUEST, "Cannot transfer ownership to yourself");
        }
        if (target.getStatus() != MembershipStatus.ACTIVE) {
            throw new TenantApiException(HttpStatus.CONFLICT, "Target member must be ACTIVE to receive ownership");
        }

        Map<String, Object> before = Map.of(
                "previousOwner", snapshotMember(currentOwner),
                "newOwner", snapshotMember(target)
        );

        currentOwner.setRole(WorkspaceRole.ADMIN);
        currentOwner.incrementVersion();
        target.setRole(WorkspaceRole.OWNER);
        target.incrementVersion();

        currentOwner = membershipRepository.save(currentOwner);
        target = membershipRepository.save(target);

        Map<String, Object> after = Map.of(
                "previousOwner", snapshotMember(currentOwner),
                "newOwner", snapshotMember(target)
        );

        auditLogService.record(
                tenantId,
                principal.sub(),
                principal.email(),
                AuditAction.OWNERSHIP_TRANSFERRED,
                "TENANT",
                tenantId.toString(),
                before,
                after
        );

        return new OwnershipTransferResponse(MemberResponse.from(currentOwner), MemberResponse.from(target));
    }

    @Transactional(readOnly = true)
    public Page<AuditLogResponse> listAuditLogs(
            InvoxPrincipal principal,
            String action,
            String actorSub,
            Instant from,
            Instant to,
            Pageable pageable
    ) {
        UUID tenantId = requireTenantId();
        requireActiveTenant(tenantId);
        requireActiveMemberWithPermission(tenantId, principal.sub(), InvoxPermission.AUDIT_READ);
        return auditLogService.findForTenant(tenantId, action, actorSub, from, to, pageable);
    }

    public UUID requireTenantId() {
        UUID tenantId = TenantContext.getTenantId();
        if (tenantId == null) {
            throw new IllegalStateException("TenantContext tenantId is required");
        }
        return tenantId;
    }

    Tenant requireActiveTenant(UUID tenantId) {
        Tenant tenant = tenantRepository.findById(tenantId)
                .filter(t -> t.getStatus() != TenantStatus.DELETED)
                .orElseThrow(() -> new TenantApiException(HttpStatus.NOT_FOUND, "Workspace not found"));
        if (tenant.getStatus() == TenantStatus.SUSPENDED) {
            throw new TenantApiException(HttpStatus.CONFLICT, "Workspace is suspended", ERROR_CODE_TENANT_SUSPENDED);
        }
        if (tenant.getStatus() != TenantStatus.ACTIVE) {
            throw new TenantApiException(HttpStatus.CONFLICT, "Workspace is not active");
        }
        return tenant;
    }

    Tenant requireActiveTenantForUpdate(UUID tenantId) {
        Tenant tenant = requireNonDeletedTenantForUpdate(tenantId);
        if (tenant.getStatus() == TenantStatus.SUSPENDED) {
            throw new TenantApiException(HttpStatus.CONFLICT, "Workspace is suspended", ERROR_CODE_TENANT_SUSPENDED);
        }
        if (tenant.getStatus() != TenantStatus.ACTIVE) {
            throw new TenantApiException(HttpStatus.CONFLICT, "Workspace is not active");
        }
        return tenant;
    }

    Tenant requireNonDeletedTenantForUpdate(UUID tenantId) {
        return tenantRepository.findByIdForUpdate(tenantId)
                .filter(t -> t.getStatus() != TenantStatus.DELETED)
                .orElseThrow(() -> new TenantApiException(HttpStatus.NOT_FOUND, "Workspace not found"));
    }

    Membership requireActiveMember(UUID tenantId, String userSub) {
        return membershipRepository.findByTenantIdAndUserSub(tenantId, userSub)
                .filter(m -> m.getStatus() == MembershipStatus.ACTIVE)
                .orElseThrow(() -> new TenantApiException(HttpStatus.FORBIDDEN, "Active workspace membership is required"));
    }

    Membership requireActiveMemberWithPermission(UUID tenantId, String userSub, InvoxPermission permission) {
        Membership actor = requireActiveMember(tenantId, userSub);
        if (!InvoxPermission.forRole(actor.getRole()).contains(permission)) {
            throw new TenantApiException(HttpStatus.FORBIDDEN, "Insufficient role for this operation");
        }
        return actor;
    }

    Membership requireManagerMember(UUID tenantId, String userSub) {
        Membership actor = requireActiveMember(tenantId, userSub);
        if (actor.getRole() != WorkspaceRole.OWNER && actor.getRole() != WorkspaceRole.ADMIN) {
            throw new TenantApiException(HttpStatus.FORBIDDEN, "Insufficient role to manage workspace members");
        }
        return actor;
    }

    private Membership requireMemberInTenant(UUID membershipId, UUID tenantId) {
        return membershipRepository.findByIdAndTenantId(membershipId, tenantId)
                .orElseThrow(() -> new TenantApiException(HttpStatus.NOT_FOUND, "Member not found in this workspace"));
    }

    private void assertCanManageTarget(Membership actor, Membership target) {
        if (target.getRole() == WorkspaceRole.OWNER && actor.getRole() != WorkspaceRole.OWNER) {
            throw new TenantApiException(HttpStatus.FORBIDDEN, "Only an OWNER can modify another OWNER");
        }
    }

    private void assertNotLastActiveOwner(UUID tenantId, String message) {
        long activeOwners = membershipRepository.countByTenantIdAndStatusAndRole(
                tenantId,
                MembershipStatus.ACTIVE,
                WorkspaceRole.OWNER
        );
        if (activeOwners <= 1) {
            throw new TenantApiException(HttpStatus.CONFLICT, message);
        }
    }

    static Map<String, Object> snapshotTenant(Tenant tenant) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", tenant.getId());
        map.put("name", tenant.getName());
        map.put("slug", tenant.getSlug());
        map.put("status", tenant.getStatus().name());
        map.put("currency", tenant.getCurrency());
        map.put("hasIssuedInvoice", tenant.isHasIssuedInvoice());
        map.put("defaultTaxRate", tenant.getDefaultTaxRate());
        map.put("invoicePrefix", tenant.getInvoicePrefix());
        map.put("paymentTermsDays", tenant.getPaymentTermsDays());
        map.put("taxId", tenant.getTaxId());
        map.put("address", tenant.getAddress());
        map.put("logoUrl", tenant.getLogoUrl());
        map.put("bankInstructions", tenant.getBankInstructions());
        return map;
    }

    static Map<String, Object> snapshotMember(Membership membership) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", membership.getId());
        map.put("userSub", membership.getUserSub());
        map.put("email", membership.getEmail());
        map.put("role", membership.getRole().name());
        map.put("status", membership.getStatus().name());
        map.put("membershipVer", membership.getMembershipVer());
        return map;
    }

    static String requireEmail(InvoxPrincipal principal) {
        if (!hasText(principal.email())) {
            throw new TenantApiException(HttpStatus.BAD_REQUEST, "Authenticated identity token must include an email claim");
        }
        return principal.email().trim().toLowerCase(Locale.ROOT);
    }

    private static String normalizeSlug(String rawSlug) {
        return rawSlug == null ? "" : rawSlug.trim().toLowerCase(Locale.ROOT);
    }

    private static String normalizeCurrency(String rawCurrency) {
        String code = rawCurrency.trim().toUpperCase(Locale.ROOT);
        try {
            return Currency.getInstance(code).getCurrencyCode();
        } catch (IllegalArgumentException ex) {
            throw new TenantApiException(HttpStatus.BAD_REQUEST, "Invalid ISO-4217 currency code: " + rawCurrency);
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
