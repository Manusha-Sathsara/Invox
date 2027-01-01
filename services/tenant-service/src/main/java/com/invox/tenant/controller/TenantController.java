package com.invox.tenant.controller;

import com.invox.security.InvoxPrincipal;
import com.invox.security.WorkspaceRole;
import com.invox.tenant.dto.AcceptInvitationRequest;
import com.invox.tenant.dto.AcceptInvitationResponse;
import com.invox.tenant.dto.AuditLogResponse;
import com.invox.tenant.dto.ChangeRoleRequest;
import com.invox.tenant.dto.ContextTokenResponse;
import com.invox.tenant.dto.CreateInvitationRequest;
import com.invox.tenant.dto.CreateWorkspaceRequest;
import com.invox.tenant.dto.IdentityProfileResponse;
import com.invox.tenant.dto.InvitationCreatedResponse;
import org.springframework.security.core.Authentication;
import com.invox.tenant.dto.InvitationResponse;
import com.invox.tenant.dto.MemberResponse;
import com.invox.tenant.dto.MyWorkspaceResponse;
import com.invox.tenant.dto.OwnershipTransferResponse;
import com.invox.tenant.dto.SlugAvailabilityResponse;
import com.invox.tenant.dto.TransferOwnershipRequest;
import com.invox.tenant.dto.UpdateWorkspaceRequest;
import com.invox.tenant.dto.WorkspaceResponse;
import com.invox.tenant.entity.InvitationStatus;
import com.invox.tenant.entity.MembershipStatus;
import com.invox.tenant.service.InvitationService;
import com.invox.tenant.service.TenantService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tenants")
public class TenantController {

    private final TenantService tenantService;
    private final InvitationService invitationService;

    public TenantController(
            TenantService tenantService,
            InvitationService invitationService
    ) {
        this.tenantService = tenantService;
        this.invitationService = invitationService;
    }

    // ---- Identity-only endpoints (X-JWT-Assertion required; no workspace token) ----

    @GetMapping("/me")
    public IdentityProfileResponse getMyIdentity(
            @AuthenticationPrincipal InvoxPrincipal principal,
            Authentication authentication
    ) {
        return tenantService.getMyIdentity(principal, authentication);
    }

    @PostMapping({"", "/"})
    public ResponseEntity<WorkspaceResponse> createWorkspace(
            @AuthenticationPrincipal InvoxPrincipal principal,
            @Valid @RequestBody CreateWorkspaceRequest request
    ) {
        WorkspaceResponse created = tenantService.createWorkspace(principal, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/my-workspaces")
    public List<MyWorkspaceResponse> getMyWorkspaces(@AuthenticationPrincipal InvoxPrincipal principal) {
        return tenantService.listMyWorkspaces(principal);
    }

    @GetMapping("/check-slug/{slug}")
    public SlugAvailabilityResponse checkSlug(@PathVariable String slug) {
        return tenantService.checkSlug(slug);
    }

    @PostMapping("/{slug}/context-token")
    public ContextTokenResponse mintContextToken(
            @AuthenticationPrincipal InvoxPrincipal principal,
            @PathVariable String slug
    ) {
        return tenantService.issueContextToken(principal, slug);
    }

    @GetMapping("/invitations/me")
    public List<InvitationResponse> getMyInvitations(@AuthenticationPrincipal InvoxPrincipal principal) {
        return invitationService.listMyInvitations(principal);
    }

    @PostMapping("/invitations/accept")
    public AcceptInvitationResponse acceptInvitation(
            @AuthenticationPrincipal InvoxPrincipal principal,
            @RequestBody AcceptInvitationRequest request
    ) {
        return invitationService.acceptInvitation(principal, request);
    }

    @PostMapping("/invitations/{id}/decline")
    public InvitationResponse declineInvitation(
            @AuthenticationPrincipal InvoxPrincipal principal,
            @PathVariable UUID id
    ) {
        return invitationService.declineInvitation(principal, id);
    }

    // ---- Workspace-scoped endpoints (dual tokens + RBAC @PreAuthorize) ----

    @GetMapping("/current")
    @PreAuthorize("hasAuthority('members:read')")
    public WorkspaceResponse getCurrentWorkspace(@AuthenticationPrincipal InvoxPrincipal principal) {
        return tenantService.getCurrentWorkspace(principal);
    }

    @PutMapping("/current")
    @PreAuthorize("hasAuthority('settings:manage')")
    public WorkspaceResponse updateCurrentWorkspace(
            @AuthenticationPrincipal InvoxPrincipal principal,
            @Valid @RequestBody UpdateWorkspaceRequest request
    ) {
        return tenantService.updateCurrentWorkspace(principal, request);
    }

    @DeleteMapping("/current")
    @PreAuthorize("hasAuthority('workspace:delete')")
    public ResponseEntity<Void> deleteCurrentWorkspace(@AuthenticationPrincipal InvoxPrincipal principal) {
        tenantService.deleteCurrentWorkspace(principal);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/current/currency-lock")
    @PreAuthorize("hasAuthority('invoices:issue')")
    public WorkspaceResponse lockCurrency(@AuthenticationPrincipal InvoxPrincipal principal) {
        return tenantService.lockCurrency(principal);
    }

    @GetMapping("/current/members")
    @PreAuthorize("hasAuthority('members:read')")
    public Page<MemberResponse> listMembers(
            @AuthenticationPrincipal InvoxPrincipal principal,
            @RequestParam(required = false) WorkspaceRole role,
            @RequestParam(required = false) MembershipStatus status,
            @RequestParam(required = false) String q,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.ASC) Pageable pageable
    ) {
        return tenantService.listMembers(principal, role, status, q, pageable);
    }

    @PatchMapping("/current/members/{membershipId}/role")
    @PreAuthorize("hasAuthority('members:manage')")
    public MemberResponse changeMemberRole(
            @AuthenticationPrincipal InvoxPrincipal principal,
            @PathVariable UUID membershipId,
            @Valid @RequestBody ChangeRoleRequest request
    ) {
        return tenantService.changeMemberRole(principal, membershipId, request);
    }

    @PostMapping("/current/members/{membershipId}/suspend")
    @PreAuthorize("hasAuthority('members:manage')")
    public MemberResponse suspendMember(
            @AuthenticationPrincipal InvoxPrincipal principal,
            @PathVariable UUID membershipId
    ) {
        return tenantService.suspendMember(principal, membershipId);
    }

    @PostMapping("/current/members/{membershipId}/reactivate")
    @PreAuthorize("hasAuthority('members:manage')")
    public MemberResponse reactivateMember(
            @AuthenticationPrincipal InvoxPrincipal principal,
            @PathVariable UUID membershipId
    ) {
        return tenantService.reactivateMember(principal, membershipId);
    }

    @DeleteMapping("/current/members/{membershipId}")
    @PreAuthorize("hasAuthority('members:manage')")
    public ResponseEntity<Void> removeMember(
            @AuthenticationPrincipal InvoxPrincipal principal,
            @PathVariable UUID membershipId
    ) {
        tenantService.removeMember(principal, membershipId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/current/members/leave")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Void> leaveWorkspace(@AuthenticationPrincipal InvoxPrincipal principal) {
        tenantService.leaveWorkspace(principal);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/current/ownership/transfer")
    @PreAuthorize("hasAuthority('ownership:transfer')")
    public OwnershipTransferResponse transferOwnership(
            @AuthenticationPrincipal InvoxPrincipal principal,
            @Valid @RequestBody TransferOwnershipRequest request
    ) {
        return tenantService.transferOwnership(principal, request);
    }

    @PostMapping("/current/invitations")
    @PreAuthorize("hasAuthority('members:invite')")
    public ResponseEntity<InvitationCreatedResponse> createInvitation(
            @AuthenticationPrincipal InvoxPrincipal principal,
            @Valid @RequestBody CreateInvitationRequest request
    ) {
        InvitationCreatedResponse created = invitationService.createInvitation(principal, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/current/invitations")
    @PreAuthorize("hasAuthority('members:invite')")
    public Page<InvitationResponse> listInvitations(
            @AuthenticationPrincipal InvoxPrincipal principal,
            @RequestParam(required = false) InvitationStatus status,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return invitationService.listInvitations(principal, status, pageable);
    }

    @PostMapping("/current/invitations/{id}/resend")
    @PreAuthorize("hasAuthority('members:invite')")
    public InvitationCreatedResponse resendInvitation(
            @AuthenticationPrincipal InvoxPrincipal principal,
            @PathVariable UUID id
    ) {
        return invitationService.resendInvitation(principal, id);
    }

    @DeleteMapping("/current/invitations/{id}")
    @PreAuthorize("hasAuthority('members:invite')")
    public ResponseEntity<Void> revokeInvitation(
            @AuthenticationPrincipal InvoxPrincipal principal,
            @PathVariable UUID id
    ) {
        invitationService.revokeInvitation(principal, id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/current/audit-logs")
    @PreAuthorize("hasAuthority('audit:read')")
    public Page<AuditLogResponse> listAuditLogs(
            @AuthenticationPrincipal InvoxPrincipal principal,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String actorSub,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return tenantService.listAuditLogs(principal, action, actorSub, from, to, pageable);
    }
}
