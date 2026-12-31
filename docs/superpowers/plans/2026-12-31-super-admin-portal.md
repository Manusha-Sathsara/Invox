# Invox Super Admin Portal Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build Invox's Platform Super Admin Portal (`/admin`) with 2-Layer WSO2 RBAC (Asgardeo `InvoxSuperAdmin` role + `invox:admin:read`/`invox:admin:manage` scopes enforced at WSO2 APIM and `tenant-service`), audit-log visibility isolation, and zero regression for regular customer logins.

**Architecture:** Extend `invox-common-security` with fail-closed platform role/scope extraction on `X-JWT-Assertion` (keeping tenant-scoped routes strictly workspace-role-bound), add Flyway `V2` audit visibility + `/api/v1/tenants/me` + `/api/v1/admin/**` in `tenant-service`, publish `InvoxAdminAPI` in WSO2 APIM 4.7.0, and ship a dedicated `/admin` React portal with explicit admin scope elevation.

**Tech Stack:** Java 21 target (`mvnw.cmd`), Spring Boot 3.4.5, Flyway, PostgreSQL 18, Nimbus JOSE JWT, WSO2 API Manager 4.7.0 OpenAPI 3.0.3, PowerShell 5.1, React 18, TypeScript, Vite, Tailwind CSS v4, Motion.

**Spec:** [docs/superpowers/specs/2026-12-31-super-admin-portal-design.md](file:///d:/dev/Invox/docs/superpowers/specs/2026-12-31-super-admin-portal-design.md)

## Global Constraints

- Target branch: `feat/super-admin-portal` (stacked on `feat/ui-v2-scroll-3d`, targeting `main` after PR #38).
- Shell is Windows PowerShell 5.1: use `;` (not `&&`), check `$LASTEXITCODE`, quote Maven `-D...` flags with dots, run Maven via `services\mvnw.cmd`.
- Zero hardcoded secrets, credentials, or wildcard CORS (`*`) in tracked files.
- Regular customer SPA login (`startSignIn()`) MUST strictly request `openid profile email` only; `GET /api/v1/tenants/me` MUST live under `InvoxTenantAPI` with zero admin scopes.
- Platform role extraction MUST ignore `groups` completely and read only `roles` and `http://wso2.org/claims/role`.
- Email bootstrap (`allow-email-bootstrap`) defaults to `false` and MUST throw `IllegalStateException` at startup unless an allowlisted dev profile (`local`, `dev`, or `test`) is active.
- `TenantStatusChangeRequest.reason` MUST trim in its compact constructor before `@NotBlank @Size(min = 10, max = 500)` validation runs.
- `tenant-service` entities intentionally omit `@TenantId`; `/api/v1/tenants/current/audit-logs` MUST always filter `visibility = WORKSPACE`.
- All paginated `/api/v1/admin/**` endpoints MUST clamp `size` to `1..100`.
- Commit each task atomically using conventional commits in authentic chronological order.

## Review Focus

1. **Super Admin acting inside a customer workspace as `VIEWER`:** On tenant-scoped routes (`X-Workspace-Token` present), `DualTokenAuthFilter` must derive granted authorities strictly from `WorkspaceRole` and never attach `platform:*` authorities or escalate workspace permissions (pinned in Task 1).
2. **WSO2 APIM 4.7.0 claim encoding variance:** Real `X-JWT-Assertion` payloads may deliver `roles` / `http://wso2.org/claims/role` as JSON arrays or comma-delimited strings and `scope` as space-delimited strings or arrays (pinned in Task 1).
3. **Bootstrap email edge cases:** Mixed-case/whitespace bootstrap emails must normalize cleanly, and missing or `"false"` `email_verified` claims must fail closed (pinned in Task 1).
4. **Workspace directory edge cases:** Tenants with 0 active owners or 2+ active owners must serialize cleanly in `ownerEmails` without N+1 queries or duplicate rows, and KPIs must exclude expired invites and deleted tenants (pinned in Task 2).
5. **Open-redirect guard on admin callback redirect:** `invox_post_login_redirect` in `sessionStorage` must be cleared immediately on read and only navigate if strictly equal to `'/admin'` (pinned in Task 4).

---

### Task 1: Platform Admin Auth in `invox-common-security`

**Files:**
- Modify: `services/invox-common-security/src/main/java/com/invox/security/InvoxPrincipal.java`
- Modify: `services/invox-common-security/src/main/java/com/invox/security/InvoxSecurityProperties.java`
- Modify: `services/invox-common-security/src/main/java/com/invox/security/InvoxSecurityAutoConfiguration.java`
- Modify: `services/invox-common-security/src/main/java/com/invox/security/DualTokenAuthFilter.java`
- Test: `services/invox-common-security/src/test/java/com/invox/security/DualTokenAuthFilterTest.java`

**Interfaces:**
- Consumes: `RsaJwtVerifier` verified `JWTClaimsSet` (`X-JWT-Assertion`), Spring `Environment` active profiles.
- Produces:
  - `InvoxPrincipal(String sub, String email, UUID tenantId, WorkspaceRole role, Set<InvoxPermission> permissions, long membershipVersion, Set<String> platformRoles, Set<String> platformScopes, boolean superAdminEligible)` + backward-compatible 6-arg constructor delegating with `Set.of(), Set.of(), false`.
  - `InvoxSecurityProperties.SuperAdminProperties` (`requiredRole = "InvoxSuperAdmin"`, `readScope = "invox:admin:read"`, `manageScope = "invox:admin:manage"`, `requireScopesWithRole = true`, `allowEmailBootstrap = false`, `requireEmailVerifiedForBootstrap = true`, `bootstrapEmails = List.of()`).
  - Authorities granted on identity-only routes: `platform:read`, `platform:manage`, `ROLE_PLATFORM_ADMIN`.

- [ ] **Step 1: Cut feature branch `feat/super-admin-portal` from `feat/ui-v2-scroll-3d` and commit the approved spec & plan**

Run:
```powershell
git checkout -b feat/super-admin-portal
git add docs/superpowers/specs/2026-12-31-super-admin-portal-design.md docs/superpowers/plans/2026-12-31-super-admin-portal.md
git commit -m "docs(spec,plan): add approved Rev 3 Super Admin Portal design spec and implementation plan"
```

- [ ] **Step 2: Write failing unit tests in `DualTokenAuthFilterTest.java`**

Add tests pinning every rule in Spec §4.1, §5.1, and Review Focus #1–#3:
1. `realApim47TokenContractGrantsPlatformAuthoritiesWhenRoleAndScopesPresent`: uses exact WSO2 APIM 4.7.0 `X-JWT-Assertion` shape (`iss = "wso2.org/products/am"`, `sub`, `email`, `email_verified = true`, `roles = ["InvoxSuperAdmin"]`, `scope = "openid profile email invox:admin:read invox:admin:manage"`, `application`, `tierInfo`, `subscribedAPIs`), asserting `superAdminEligible == true` and authorities contain `ROLE_PLATFORM_ADMIN`, `platform:read`, `platform:manage`.
2. `legacyWso2SingularRoleClaimAndReadOnlyScopeGrantsOnlyPlatformRead`: `http://wso2.org/claims/role = "Internal/everyone, InvoxSuperAdmin"` with `scope = "openid invox:admin:read"` grants `ROLE_PLATFORM_ADMIN` + `platform:read` and does NOT grant `platform:manage`.
3. `roleWithoutAdminScopesMarksEligibleTrueButGrantsZeroPlatformAuthorities`: `roles = ["InvoxSuperAdmin"]` + `scope = "openid profile email"` sets `superAdminEligible == true` and grants **zero** `platform:*` or `ROLE_PLATFORM_ADMIN` authorities.
4. `groupsClaimIsIgnoredForPlatformAdmin`: `groups = ["InvoxSuperAdmin"]` + `scope = "invox:admin:read invox:admin:manage"` sets `superAdminEligible == false` and grants **zero** platform authorities.
5. `emailBootstrapFailsClosedWithoutVerifiedEmailAndGrantsWithVerifiedEmailInDev`: with `allowEmailBootstrap=true`, `bootstrapEmails=["Admin@Invox.Test"]`, rejects missing/`false` `email_verified` and grants `ROLE_PLATFORM_ADMIN`, `platform:read`, `platform:manage` when `email_verified=true` and email matches case-insensitively.
6. `emailBootstrapThrowsOnStartupUnlessAllowlistedDevProfileActive`: validates auto-configuration / helper throws `IllegalStateException` when `allowEmailBootstrap=true` with empty profiles, `prod`, `azure`, or `staging`, and succeeds with `local`, `dev`, or `test`.
7. `superAdminAsWorkspaceViewerCannotEscalateWorkspacePermissions`: on a tenant-scoped route (`X-Workspace-Token` with `role=VIEWER`) carrying an `InvoxSuperAdmin` `X-JWT-Assertion`, granted authorities contain `ROLE_VIEWER` + viewer permissions only and **zero** `platform:*` or write authorities.

- [ ] **Step 3: Run `invox-common-security` tests to confirm failure**

Run: `Set-Location d:\dev\Invox\services; .\mvnw.cmd -pl invox-common-security "-Dtest=DualTokenAuthFilterTest" test`
Expected: FAIL (compilation/assertion errors on missing fields/methods).

- [ ] **Step 4: Implement `InvoxPrincipal`, `InvoxSecurityProperties`, `InvoxSecurityAutoConfiguration`, and `DualTokenAuthFilter`**

- Update `InvoxPrincipal` with `platformRoles`, `platformScopes`, `superAdminEligible` and 6-arg overload.
- Add `SuperAdminProperties` nested class on `InvoxSecurityProperties` with fail-closed defaults.
- Add `validateSuperAdminBootstrapConfiguration(InvoxSecurityProperties, Environment)` in `InvoxSecurityAutoConfiguration` (allowlist `Set.of("local", "dev", "test")`; throw `IllegalStateException` if `allowEmailBootstrap` is `true` and no allowlisted profile is active).
- Update `DualTokenAuthFilter`:
  - `extractPlatformRoles(JWTClaimsSet)`: reads ONLY `"roles"` and `"http://wso2.org/claims/role"` (JSON `List<?>` or comma-delimited `String`); trims tokens; ignores `"groups"`.
  - `extractScopes(JWTClaimsSet)`: reads `"scope"` and `"scp"` (space-delimited `String` or JSON `List<?>`).
  - `resolvePlatformAccess(JWTClaimsSet, String email)`: deterministic two-mode logic (Production Role+Scope vs Opt-in Dev Bootstrap with `email_verified == true` and `WARN` log).
  - `proceedIdentityOnly(...)`: attaches resolved `platformAuthorities` and `InvoxPrincipal(..., platformRoles, platformScopes, superAdminEligible)`.
  - Tenant-scoped path: preserves `WorkspaceRole`-only granted authorities (zero `platform:*` leakage), while keeping `platformRoles`/`platformScopes`/`superAdminEligible` on `InvoxPrincipal`.

- [ ] **Step 5: Run `invox-common-security` test suite to verify PASS**

Run: `Set-Location d:\dev\Invox\services; .\mvnw.cmd -pl invox-common-security test`
Expected: `BUILD SUCCESS`, all tests green.

- [ ] **Step 6: Commit Task 1**

```powershell
git add services/invox-common-security
git commit -m "feat(security): add fail-closed platform super-admin role/scope verification and dev-only bootstrap guard"
```

---

### Task 2: Backend Admin APIs, Audit Visibility & Suspended Workspace Enforcement in `tenant-service`

**Files:**
- Create: `services/tenant-service/src/main/resources/db/migration/V2__audit_log_visibility.sql`
- Create: `services/tenant-service/src/main/java/com/invox/tenant/entity/AuditVisibility.java`
- Create: `services/tenant-service/src/main/java/com/invox/tenant/dto/IdentityProfileResponse.java`
- Create: `services/tenant-service/src/main/java/com/invox/tenant/dto/PlatformOverviewResponse.java`
- Create: `services/tenant-service/src/main/java/com/invox/tenant/dto/AdminTenantSummaryResponse.java`
- Create: `services/tenant-service/src/main/java/com/invox/tenant/dto/AdminAuditLogResponse.java`
- Create: `services/tenant-service/src/main/java/com/invox/tenant/dto/TenantStatusChangeRequest.java`
- Create: `services/tenant-service/src/main/java/com/invox/tenant/service/AdminService.java`
- Create: `services/tenant-service/src/main/java/com/invox/tenant/controller/AdminController.java`
- Modify: `services/tenant-service/src/main/java/com/invox/tenant/entity/AuditAction.java`
- Modify: `services/tenant-service/src/main/java/com/invox/tenant/entity/AuditLog.java`
- Modify: `services/tenant-service/src/main/java/com/invox/tenant/service/AuditLogService.java`
- Modify: `services/tenant-service/src/main/java/com/invox/tenant/exception/TenantApiException.java`
- Modify: `services/tenant-service/src/main/java/com/invox/tenant/exception/TenantExceptionHandler.java`
- Modify: `services/tenant-service/src/main/java/com/invox/tenant/repository/TenantRepository.java`
- Modify: `services/tenant-service/src/main/java/com/invox/tenant/repository/MembershipRepository.java`
- Modify: `services/tenant-service/src/main/java/com/invox/tenant/repository/InvitationRepository.java`
- Modify: `services/tenant-service/src/main/java/com/invox/tenant/service/TenantService.java`
- Modify: `services/tenant-service/src/main/java/com/invox/tenant/controller/TenantController.java`
- Modify: `services/tenant-service/src/main/resources/application.yml`
- Modify: `.env.example`
- Test: `services/tenant-service/src/test/java/com/invox/tenant/AdminPortalIntegrationTest.java`

**Interfaces:**
- Consumes: Task 1 `InvoxPrincipal.superAdminEligible()`, `platform:read`, `platform:manage` authorities.
- Produces:
  - `GET /api/v1/tenants/me` → `IdentityProfileResponse(String sub, String email, boolean superAdminEligible, boolean superAdminActive)`
  - `GET /api/v1/admin/overview` → `PlatformOverviewResponse(long totalTenants, long activeTenants, long suspendedTenants, long deletedTenants, long totalActiveMemberships, long uniqueUsers, long pendingInvitations)`
  - `GET /api/v1/admin/tenants?q=&status=&page=&size=` → `Page<AdminTenantSummaryResponse>` (`size` clamped `1..100`, `ownerEmails: List<String>`, `activeMemberCount: long`)
  - `POST /api/v1/admin/tenants/{tenantId}/suspend` (body `TenantStatusChangeRequest`) → `AdminTenantSummaryResponse`
  - `POST /api/v1/admin/tenants/{tenantId}/reactivate` (body `TenantStatusChangeRequest`) → `AdminTenantSummaryResponse`
  - `GET /api/v1/admin/audit-logs?tenantId=&action=&actor=&visibility=&page=&size=` → `Page<AdminAuditLogResponse>` (`size` clamped `1..100`)
  - RFC 7807 `ProblemDetail` extension `"errorCode": "TENANT_SUSPENDED"` on suspended workspace `context-token` (member `403`) and invitation accept/decline (`409`).

- [ ] **Step 1: Write `V2__audit_log_visibility.sql` and update `AuditVisibility`, `AuditAction`, `AuditLog`, `AuditLogService`, `TenantApiException`, `TenantExceptionHandler`**

- `V2__audit_log_visibility.sql` adds `visibility VARCHAR(24) NOT NULL DEFAULT 'WORKSPACE'`, `idx_audit_logs_visibility_created_at (visibility, created_at DESC)`, and `idx_audit_logs_tenant_visibility_created_at (tenant_id, visibility, created_at DESC)`.
- `AuditLogService.findForTenant(...)` ALWAYS predicates `visibility = AuditVisibility.WORKSPACE`.
- `AuditLogService.findForPlatform(UUID tenantId, String action, String actor, AuditVisibility visibility, Pageable pageable)` matches `actor` against `LOWER(actorEmail) LIKE %q%` OR exact `actorSub`.
- `TenantApiException` adds overload `(HttpStatus status, String message, String errorCode)` and `TenantExceptionHandler` writes `body.setProperty("errorCode", ex.getErrorCode())` when non-blank.

- [ ] **Step 2: Write failing integration tests in `AdminPortalIntegrationTest.java`**

Pin every requirement from Spec §4.2, §5.2–§5.3, and Review Focus #4:
1. `identityMeReturnsEligibilityAndActiveStateWithoutLeakingAuthMetadata`: regular user gets `{ superAdminEligible: false, superAdminActive: false }` (and no `matchedBy`/`roles`/`scopes` keys); `InvoxSuperAdmin` with only `openid profile email` gets `{ superAdminEligible: true, superAdminActive: false }` and `403` on `/api/v1/admin/overview`; `InvoxSuperAdmin` with `invox:admin:read` gets `{ superAdminEligible: true, superAdminActive: true }`.
2. `regularUsersAndWorkspaceOwnersAreForbiddenFromAdminEndpoints`: `403` on `/overview`, `/tenants`, `/suspend`, `/reactivate`, `/audit-logs`; `invox:admin:read` alone gets `200` on GETs and `403` on POST `/suspend`.
3. `overviewKpisAndDirectoryBatchOwnersAndClampPageSize`: verifies counts exclude expired invites and deleted-tenant memberships; directory handles tenants with 0, 1, and 2 active owners in `ownerEmails` and clamps `size=500` to `<= 100`.
4. `suspendAndReactivateEnforceStateMachineValidationAuditIsolationAndPostSuspensionBlocks`:
   - Blank, `"   "`, `"          x"` (trimmed `< 10`), and 501-char `reason` all return `400`.
   - `ACTIVE` → `suspend` returns `200` (`SUSPENDED`); second `suspend` returns `409`; `suspend` on `DELETED` returns `409`.
   - Suspended workspace's owner calling `POST /api/v1/tenants/{slug}/context-token` gets `403` with `errorCode = "TENANT_SUSPENDED"`, while a non-member gets generic `403` without `TENANT_SUSPENDED`.
   - Accepting a pending invite for the suspended workspace fails with `409` (`errorCode = "TENANT_SUSPENDED"`).
   - `reactivate` restores `ACTIVE` (`200`); second `reactivate` returns `409`; `reactivate` on `DELETED` returns `409`.
   - After reactivation, workspace owner querying `GET /api/v1/tenants/current/audit-logs` sees **zero** `PLATFORM_ONLY` / `TENANT_SUSPENDED` / `TENANT_REACTIVATED` rows, while `/api/v1/admin/audit-logs` returns them and filters cleanly by `actor` email substring and `visibility`.

- [ ] **Step 3: Run `AdminPortalIntegrationTest` to verify failure**

Run: `Set-Location d:\dev\Invox\services; .\mvnw.cmd -pl tenant-service "-Dtest=AdminPortalIntegrationTest" test`
Expected: FAIL (missing classes/endpoints).

- [ ] **Step 4: Implement repositories, DTOs, `AdminService`, `AdminController`, `TenantController.me`, `TenantService` suspended errorCode, `application.yml`, and `.env.example`**

- `TenantStatusChangeRequest`: compact constructor trims `reason` before Bean Validation (`@NotBlank @Size(min = 10, max = 500)`).
- `TenantRepository`: extend `JpaSpecificationExecutor<Tenant>` + `long countByStatus(TenantStatus status)`.
- `MembershipRepository`: add batched `countActiveMembershipsByTenantIds(Collection<UUID>)`, batched `findActiveOwnerEmailsByTenantIds(Collection<UUID>)`, `countActiveMembershipsInNonDeletedTenants()`, `countDistinctActiveUsersInNonDeletedTenants()`.
- `InvitationRepository`: add `countActivePendingInvitations(@Param("now") Instant now)`.
- `AdminService` & `AdminController`: implement all 5 `/api/v1/admin/**` endpoints with `clampPageable(Pageable, 100)`.
- `TenantService.issueContextToken`: check active membership before revealing `TENANT_SUSPENDED` so non-members receive generic `403` only.
- `application.yml`: add `/api/v1/tenants/me` and `/api/v1/admin/**` to `identity-only-paths`, bind `invox.security.super-admin.*` properties with fail-closed defaults, mirror in `.env.example`.

- [ ] **Step 5: Run full backend test suite across all modules**

Run: `Set-Location d:\dev\Invox\services; .\mvnw.cmd test`
Expected: `BUILD SUCCESS`, all tests pass including `AdminPortalIntegrationTest` and existing `TenantServiceIntegrationTest`.

- [ ] **Step 6: Commit Task 2**

```powershell
git add services/tenant-service .env.example
git commit -m "feat(tenant-service): add Super Admin APIs, V2 audit visibility isolation, /tenants/me, and TENANT_SUSPENDED codes"
```

---

### Task 3: WSO2 APIM OpenAPI Specs, Publisher Script & Asgardeo Guide

**Files:**
- Create: `gateway/apis/admin-api.yaml`
- Modify: `gateway/apis/tenant-api.yaml`
- Modify: `scripts/publish-apim-apis.ps1`
- Modify: `docs/setup-asgardeo-and-apim.md`

**Interfaces:**
- Consumes: Task 2 paths (`/api/v1/tenants/me`, `/api/v1/admin/**`).
- Produces:
  - `InvoxAdminAPI` (`/api/v1/admin`, backend `http://localhost:8081/api/v1/admin`) enforcing `invox:admin:read` on `GET /overview`, `GET /tenants`, `GET /audit-logs` and `invox:admin:manage` on `POST /tenants/{tenantId}/suspend`, `POST /tenants/{tenantId}/reactivate` (zero scope-exempt paths).
  - Updated `InvoxTenantAPI` (`gateway/apis/tenant-api.yaml`) including `GET /me`.

- [ ] **Step 1: Create `gateway/apis/admin-api.yaml` and add `GET /me` to `gateway/apis/tenant-api.yaml`**

Define `oauth2` security scheme with `invox:admin:read` and `invox:admin:manage` scopes in `admin-api.yaml` and bind per-operation scopes explicitly on all 5 operations (no `/me` path in `admin-api.yaml`).

- [ ] **Step 2: Update `scripts/publish-apim-apis.ps1` to publish & subscribe `InvoxAdminAPI` (8 APIs total)**

Also update existing API OpenAPI definitions when `-UpdateExisting` is passed (or keep idempotent import cleanly), and validate PowerShell syntax with `[System.Management.Automation.Language.Parser]::ParseFile`.

- [ ] **Step 3: Update `docs/setup-asgardeo-and-apim.md`**

Add clear, beginner-friendly sections for:
1. Enabling **Self-Registration** + mandatory **Account Verification (Email Verification = ON)** in Asgardeo Console.
2. Creating the **`Invox Platform Admin API`** resource (`invox:admin:read`, `invox:admin:manage`), authorizing it under `React frontend → API Authorization` with RBAC ON, creating role `InvoxSuperAdmin`, and adding `roles` + `email_verified` under `Protocol → Access Token Attributes`.
3. Capturing a live `X-JWT-Assertion` from WSO2 APIM 4.7.0 to verify claim names end-to-end.

- [ ] **Step 4: Validate OpenAPI YAML & PowerShell script syntax**

Run:
```powershell
$tokens = $null; $errs = $null
[System.Management.Automation.Language.Parser]::ParseFile("d:\dev\Invox\scripts\publish-apim-apis.ps1", [ref]$tokens, [ref]$errs) | Out-Null
if ($errs.Count -gt 0) { throw "PS parse errors: $errs" } else { Write-Output "publish-apim-apis.ps1 AST OK" }
```
Expected: `publish-apim-apis.ps1 AST OK`.

- [ ] **Step 5: Commit Task 3**

```powershell
git add gateway/apis/admin-api.yaml gateway/apis/tenant-api.yaml scripts/publish-apim-apis.ps1 docs/setup-asgardeo-and-apim.md
git commit -m "feat(gateway,docs): add InvoxAdminAPI OpenAPI spec, APIM publish wiring, and Asgardeo RBAC/self-registration guide"
```

---

### Task 4: Frontend `/admin` Super Admin Portal, Dedicated Scope Elevation & Suspended Workspace UX

**Files:**
- Create: `frontend/src/app/components/AdminPortalPage.tsx`
- Modify: `frontend/src/app/config/asgardeoConfig.ts`
- Modify: `frontend/src/app/types.ts`
- Modify: `frontend/src/app/services/apiClient.ts`
- Modify: `frontend/src/app/services/invoxApi.ts`
- Modify: `frontend/src/app/context/AppContext.tsx`
- Modify: `frontend/src/app/components/AuthCallback.tsx`
- Modify: `frontend/src/app/components/Sidebar.tsx`
- Modify: `frontend/src/app/layouts/AppLayout.tsx`
- Modify: `frontend/src/app/routes.tsx`

**Interfaces:**
- Consumes: Task 2 REST contracts (`GET /api/v1/tenants/me`, `/api/v1/admin/**`, `errorCode: "TENANT_SUSPENDED"`).
- Produces:
  - `AppContext`: `superAdminEligible`, `superAdminActive`, `suspendedWorkspaceNotice`, `startAdminSignIn()` (normal `startSignIn()` untouched — strictly `openid profile email`).
  - Route `/admin` rendering `AdminPortalPage` with unauth sign-in, `Access Restricted` (`!superAdminEligible`), `Elevate Admin Session` (`superAdminEligible && !superAdminActive`), and active portal (`superAdminActive`) with header **Back to Workspace** button and 2 in-place tabs (**Overview & Workspaces**, **Platform Audit Log**).

- [ ] **Step 1: Update `asgardeoConfig.ts`, `types.ts`, `apiClient.ts`, and `invoxApi.ts`**

- Add `admin: ${API_GATEWAY_URL}/api/v1/admin` to `SERVICE_API_URLS` and export `ADMIN_ELEVATION_SCOPES = ['openid', 'profile', 'email', 'invox:admin:read', 'invox:admin:manage']`.
- Add `errorCode?: string` to `ProblemDetailPayload` and `ApiError`.
- Add `IdentityProfile`, `PlatformOverview`, `AdminTenantSummary`, `AdminAuditLog`, `AuditVisibility` to `types.ts`.
- Add `tenantApi.getMe()` and `adminApi` (`overview`, `listTenants`, `suspendTenant`, `reactivateTenant`, `listAuditLogs`, all `identityOnly: true`) to `invoxApi.ts`.

- [ ] **Step 2: Update `AppContext.tsx` and `AuthCallback.tsx`**

- In `AppContext.tsx`:
  - Call `tenantApi.getMe()` on sign-in/refresh to set `superAdminEligible` and `superAdminActive` (fails closed to `false / false`).
  - Add `startAdminSignIn()`: runs PKCE + `state` OAuth authorize using `ADMIN_ELEVATION_SCOPES` and sets `sessionStorage.setItem('invox_post_login_redirect', '/admin')`.
  - Keep `startSignIn()` strictly on `asgardeoConfig.scope` (`['openid', 'profile', 'email']`).
  - In `mintWorkspaceToken`, detect `err?.errorCode === 'TENANT_SUSPENDED'` and set `suspendedWorkspaceNotice` so `AppLayout` renders a clear suspension banner.
- In `AuthCallback.tsx`:
  - Read `const postLoginRedirect = sessionStorage.getItem('invox_post_login_redirect')`, immediately call `sessionStorage.removeItem('invox_post_login_redirect')`, and navigate to `'/admin'` **only if** `postLoginRedirect === '/admin'` (Review Focus #5 open-redirect guard).

- [ ] **Step 3: Build `AdminPortalPage.tsx` and wire `Sidebar.tsx`, `AppLayout.tsx`, and `routes.tsx`**

- `Sidebar.tsx`: show **Platform Admin** link (`ShieldCheck` icon, linking to `/admin`) strictly when `superAdminEligible === true`.
- `AppLayout.tsx`: render a clean amber/rose suspension banner when `suspendedWorkspaceNotice` is present.
- `AdminPortalPage.tsx`:
  - Matches Obsidian Dark / Archival Ivory / Burnt Amber tokens + `<AmbientBackdrop />`.
  - Handles all 4 auth states cleanly (Unauthenticated → **Sign in as Platform Admin**, `!superAdminEligible` → **Access Restricted**, `superAdminEligible && !superAdminActive` → **Elevate Admin Session**, `superAdminActive` → Portal).
  - Header bar with **Invox Platform Admin**, theme toggle, **Back to Workspace** navigation button (NOT a tab), and Sign out.
  - Tab 1 (**Overview & Workspaces**): KPI strip, search + status filter, paginated Workspace Directory displaying `ownerEmails` badges, active member counts, status dots, and **Suspend / Reactivate** modal with live character counter (`10–500` chars, disabled submit until trimmed length ≥ 10).
  - Tab 2 (**Platform Audit Log**): filterable by `action`, `actor` (email or sub), and `visibility` (`ALL` / `PLATFORM_ONLY` / `WORKSPACE`) with pagination.
- `routes.tsx`: add `{ path: 'admin', Component: AdminPortalPage }`.

- [ ] **Step 4: Run frontend typecheck and production build**

Run: `Set-Location d:\dev\Invox\frontend; npm run typecheck; if ($LASTEXITCODE -eq 0) { npm run build }`
Expected: `0` TypeScript errors and clean `vite build`.

- [ ] **Step 5: Commit Task 4**

```powershell
git add frontend
git commit -m "feat(frontend): add /admin Super Admin portal, dedicated scope elevation, and suspended workspace notice"
```

---

### Whole-Branch Verification Gate (Before Opening PR)

- [ ] Run full backend test suite (`Set-Location d:\dev\Invox\services; .\mvnw.cmd test`) — all 8 modules `BUILD SUCCESS`.
- [ ] Run frontend checks (`Set-Location d:\dev\Invox\frontend; npm run typecheck; npm run build`) — 0 errors.
- [ ] Run whole-branch code review checking all 5 Review Focus items and zero leaked secrets.
- [ ] Guide user step-by-step through Asgardeo Console setup (Self-Registration + `Invox Platform Admin API` + `InvoxSuperAdmin` role) and run `scripts/publish-apim-apis.ps1` + live smoke test (capturing a real WSO2 APIM 4.7.0 `X-JWT-Assertion` to confirm our contract test matches byte-for-byte).
