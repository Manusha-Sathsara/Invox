# Invox Super Admin Portal — Design Specification (Approach A, Rev 3)

**Date:** 2026-12-31
**Status:** Approved (Ready for Implementation Plan)
**Target Branch:** `feat/super-admin-portal` (stacked on `feat/ui-v2-scroll-3d`, targeting `main` after PR #38)

---

## 1. Intent & Why

Invox currently supports workspace-level multi-tenancy (`OWNER`, `ADMIN`, `ACCOUNTANT`, `VIEWER`) where each customer business isolates and manages its own data. Invox company operators also need a dedicated **Platform Super Admin Portal (`/admin`)** to monitor registered workspaces, view platform-wide growth/health metrics, suspend or reactivate abusive workspaces, and audit platform activity.

This feature implements **2-Layer WSO2 RBAC** on Asgardeo Free Tier:
- **Layer 1 — Platform-Level RBAC (Asgardeo + WSO2 APIM):** Global Invox staff role (`InvoxSuperAdmin`) backed by an Asgardeo API Resource (`Invox Platform Admin API`) and OAuth2 scopes (`invox:admin:read`, `invox:admin:manage`), enforced at both WSO2 APIM (`InvoxAdminAPI`) and Spring Boot (`@PreAuthorize`).
- **Layer 2 — Workspace-Level RBAC (`tenant-service` PostgreSQL + `X-Workspace-Token`):** Per-workspace roles (`OWNER`, `ADMIN`, `ACCOUNTANT`, `VIEWER`) minted into short-lived 5-minute `X-Workspace-Token` JWTs (unchanged).

---

## 2. Goals, Non-Goals & Anti-Goals

### Goals
- Dedicated `/admin` executive portal for Invox platform operators (completely separate from customer workspaces).
- Platform overview KPIs: total workspaces, active/suspended/deleted counts, unique users, total active memberships, and non-expired pending invitations for active workspaces.
- Searchable, filterable Workspace Directory (hard page-size cap of `100`) displaying business name, slug, active owner email(s), currency, active member count, status, and creation date — loaded with batched queries (zero N+1).
- Strict **Suspend** and **Reactivate** workspace controls (with validated operator reason `10–500` chars) that:
  - Immediately block new `X-Workspace-Token` minting, `/current/**` tenant-service calls, and pending invitation acceptance for that workspace.
  - Bound residual downstream access on already-minted `X-Workspace-Token` JWTs to their **≤ 5-minute (`300s`) TTL window** (explicit stateless trade-off; see §4.2).
  - Record internal operator reasons in `PLATFORM_ONLY` audit entries so internal compliance/fraud notes never leak to customer workspace owners.
- Platform-wide Audit Log viewer filterable by workspace, action, visibility, and actor (`actorEmail` substring or `actorSub`).
- Step-by-step Asgardeo Console + WSO2 APIM setup guide (Self-Registration with mandatory Email Verification, API Resource, custom `InvoxSuperAdmin` role, and token attribute claims).

### Non-Goals
- Reading or editing private customer invoices, customer contacts, products, or payment records from `/admin` (zero-trust privacy guardrail: platform operators see tenant operational metadata only and never bypass Hibernate `@TenantId` isolation in downstream services).
- Billing/subscription payment gateway (Stripe) or user impersonation.

### Anti-Goals
- Never trust client-supplied admin headers (e.g., `X-Is-Admin`), loose Asgardeo `groups` claims, or hardcoded admin passwords.
- Never silently fall back to full `platform:manage` when OAuth2 admin scopes are absent in production.
- Never allow regular workspace `OWNER` or `ADMIN` users to reach `/api/v1/admin/**`.

---

## 3. Approaches Considered

| Approach | Summary | Trade-offs | Decision |
|---|---|---|---|
| **Approach A: Asgardeo Role + APIM Scope Enforcement** | Define `Invox Platform Admin API` scopes (`invox:admin:read`, `invox:admin:manage`) + `InvoxSuperAdmin` role in Asgardeo Console; enforce scopes at WSO2 APIM (`InvoxAdminAPI`) and verify role **AND** scopes in `invox-common-security` + `tenant-service` (with strictly opt-in, non-prod-only email bootstrap for local dev). | ~5 min one-time Asgardeo Console setup; demonstrates authentic WSO2 IdP + APIM RBAC end-to-end. | **Selected** |
| **Approach B: DB-Only Super Admin Flag** | Store `is_super_admin` in a PostgreSQL table in `tenant-service` without Asgardeo roles/scopes. | Zero Asgardeo setup, but skips Asgardeo custom roles, API resources, and APIM scope enforcement. | Rejected |

---

## 4. Technical Design

### 4.1 Security Library (`invox-common-security`)

#### Verified WSO2 APIM 4.7.0 Backend JWT Behavior
Bytecode inspection of local `D:\dev\wso2am-4.7.0\...\org.wso2.carbon.apimgt.common.gateway_9.33.122.jar` (`APIMgtGatewayJWTGeneratorImpl.populateCustomClaims`) confirms that WSO2 APIM's `restrictedClaims` set contains only `{iss, sub, aud, exp, nbf, iat, jti, application, tierInfo, subscribedAPIs, aut}`. Every other claim from the validated Asgardeo JWT access token — including `roles`, `scope`, `email`, and `email_verified` — is copied verbatim into `X-JWT-Assertion` unless excluded in `deployment.toml`. We will also capture an actual live APIM 4.7.0 `X-JWT-Assertion` payload during setup and lock it into a contract unit test (§5).

#### Principal & Properties
1. **`InvoxPrincipal`:** Add `Set<String> platformRoles` and `Set<String> platformScopes` (keeping a backward-compatible 6-arg constructor overload for existing callers/tests).
2. **`InvoxSecurityProperties.SuperAdminProperties`:**
   - `invox.security.super-admin.required-role`: default `InvoxSuperAdmin`
   - `invox.security.super-admin.read-scope`: default `invox:admin:read`
   - `invox.security.super-admin.manage-scope`: default `invox:admin:manage`
   - `invox.security.super-admin.require-scopes-with-role`: default **`true`** (fail-closed)
   - `invox.security.super-admin.allow-email-bootstrap`: default **`false`** (fail-closed; **auto-configuration throws `IllegalStateException` at startup if `true` unless an explicit dev profile — `local`, `dev`, or `test` — is active**. Allowlist-based so deployments with no active profile, `azure`, `staging`, or `prod` all fail closed!)
   - `invox.security.super-admin.require-email-verified-for-bootstrap`: default **`true`**
   - `invox.security.super-admin.bootstrap-emails`: default empty list (`INVOX_SUPER_ADMIN_EMAILS`)

#### Deterministic, Fail-Closed Authority Logic in `DualTokenAuthFilter`
- **Explicit Role Extraction Only (No `groups`):** Extract `platformRoles` strictly from explicit role claims: `roles` (Asgardeo standard) and singular `http://wso2.org/claims/role` (WSO2 legacy/mapped claim), supporting JSON arrays or comma-delimited strings. **`groups` is explicitly NOT read.**
- **Scope Extraction:** Extract `platformScopes` from `scope` (space-delimited string or JSON array) and `scp`.
- **Two Explicit, Non-Overlapping Authorization Modes:**
  1. **Production Role + Scope Mode (Default):**
     - Requires `platformRoles.contains(requiredRole)`.
     - When `requireScopesWithRole == true` (default):
       - Grant `platform:read` **ONLY IF** `platformScopes.contains(readScope)` (or `platformScopes.contains(manageScope)`).
       - Grant `platform:manage` **ONLY IF** `platformScopes.contains(manageScope)`.
       - Grant `ROLE_PLATFORM_ADMIN` **ONLY IF** at least one `platform:*` authority was granted.
       - *Result:* A token holding `InvoxSuperAdmin` with only `scope: "openid profile email"` receives **zero** `platform:*` authorities (`403 Forbidden`). No silent escalation.
     - When `requireScopesWithRole == false` (explicitly configured only if a gateway strips `scope` and enforces scopes solely at APIM):
       - Requires `platformRoles.contains(requiredRole)` → grants `ROLE_PLATFORM_ADMIN`, `platform:read`, `platform:manage`.
  2. **Local-Dev Email Bootstrap Mode (Strictly Opt-In, Allowlisted Dev Profiles Only):**
     - Evaluated **only** when `allowEmailBootstrap == true` AND `bootstrapEmails` is non-empty AND at least one active Spring profile is in `{local, dev, test}` (startup fails closed with `IllegalStateException` otherwise).
     - Requires `email` matches `bootstrapEmails` (case-insensitive) **AND** (`!requireEmailVerifiedForBootstrap` OR verified `email_verified` claim is `true` / `"true"`).
     - Logs `WARN` on every matched request (`correlationId`, `sub`, `email`) and grants `ROLE_PLATFORM_ADMIN`, `platform:read`, `platform:manage`.
- Non-admin users receive **zero** `platform:*` authorities on every route.
- `InvoxPrincipal` also carries `boolean superAdminEligible` (`true` when `platformRoles.contains(requiredRole)` OR valid local-dev email bootstrap matched) so `/api/v1/tenants/me` can distinguish **eligibility** (role present, needs scope elevation) from **active admin session** (`platform:read` granted).

---

### 4.2 Backend (`tenant-service`)

#### Hibernate `@TenantId` Verification
Verified in `TenantServiceHibernateConfiguration.java`: `tenant-service` intentionally omits `@TenantId` on all four entities (`Tenant`, `Membership`, `Invitation`, `AuditLog`) and binds a no-op Hibernate customizer because `tenant-service` handles cross-tenant identity-only endpoints alongside explicitly `tenantId`-scoped `/current/**` queries. Therefore `/api/v1/admin/**` queries work safely without bypassing any `@TenantId` filter, while all downstream business microservices (`customer`, `product`, `invoice`, `payment`, `notification-pdf`) keep strict fail-closed `@TenantId` enforcement untouched.

#### Flyway Migration: `V2__audit_log_visibility.sql`
To prevent internal operator compliance/fraud notes from leaking to customer workspace owners:
```sql
ALTER TABLE tenant.audit_logs
    ADD COLUMN IF NOT EXISTS visibility VARCHAR(24) NOT NULL DEFAULT 'WORKSPACE';

CREATE INDEX IF NOT EXISTS idx_audit_logs_visibility_created_at
    ON tenant.audit_logs (visibility, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_audit_logs_tenant_visibility_created_at
    ON tenant.audit_logs (tenant_id, visibility, created_at DESC);
```
- Enum `AuditVisibility`: `WORKSPACE` (default for all workspace-initiated actions) and `PLATFORM_ONLY` (used for Super Admin actions containing internal operator reasons).
- **`AuditLogService.findForTenant(...)` ALWAYS adds `visibility = WORKSPACE`**, guaranteeing workspace `OWNER`/`ADMIN` users never see `PLATFORM_ONLY` notes even if a suspended workspace is later reactivated.
- Add `TENANT_SUSPENDED` and `TENANT_REACTIVATED` to `AuditAction`.

#### Revocation Semantics & Suspended Workspace Behavior
- **Immediate enforcement in `tenant-service`:**
  - `POST /api/v1/tenants/{slug}/context-token`: when the authenticated user is an active member of a `SUSPENDED` tenant, returns `403 Forbidden` with RFC 7807 `ProblemDetail` extension `"errorCode": "TENANT_SUSPENDED"` and detail `"Workspace is suspended"`. (Non-members still receive a generic `403` to prevent tenant slug enumeration.)
  - `POST /api/v1/tenants/invitations/accept` and `POST /api/v1/tenants/invitations/{id}/decline`: `requireActiveTenantForUpdate` rejects suspended tenants with `409 Conflict` and `"errorCode": "TENANT_SUSPENDED"`. `GET /api/v1/tenants/invitations/me` already excludes non-`ACTIVE` tenants.
  - All `/api/v1/tenants/current/**` routes reject `SUSPENDED` tenants (`409 Conflict`).
- **Residual TTL window on downstream services (accepted Option A trade-off):**
  - Downstream microservices (`8082`–`8086`) verify `X-Workspace-Token` offline for zero-hop scale-to-zero operation. An already-minted `X-Workspace-Token` remains valid on downstream services until its **5-minute (`WORKSPACE_TOKEN_TTL_SECONDS=300`) expiration**, after which token refresh is blocked by `tenant-service`.
  - *(Future high-compliance upgrade path: short-TTL Redis/Upstash suspended-tenant blocklist checked inside `DualTokenAuthFilter`.)*

#### Identity Profile Endpoint (Zero APIM Scope Collision & Explicit Eligibility vs. Active State)
- Add **`GET /api/v1/tenants/me`** inside `TenantController` (covered by existing `InvoxTenantAPI` — requires **no** admin scopes at WSO2 APIM, added to `identity-only-paths`):
  - Returns `{ "sub": "...", "email": "...", "superAdminEligible": boolean, "superAdminActive": boolean }` (`200 OK` for every authenticated user).
  - **`superAdminEligible`**: `true` when `platformRoles` contains `InvoxSuperAdmin` (or valid local-dev bootstrap matched). Controls showing the **Platform Admin** link in `Sidebar.tsx` and the **Elevate Admin Session** CTA on `/admin`.
  - **`superAdminActive`**: `true` when the current token holds `platform:read`. Controls rendering the Admin Portal directly vs. prompting for scope elevation.
  - Regular users receive `false / false` — zero sidebar link, and visiting `/admin` renders `Access Restricted` directly without bouncing them through OAuth elevation.
  - Never returns `matchedBy`, `roles`, or `scopes` to the browser (logged server-side only).
  - Regular customer logins trigger **zero** `403` errors at WSO2 APIM.

#### Platform Admin Endpoints (`AdminController`, `/api/v1/admin`)
Add `/api/v1/admin/**` to `tenant-service` `identity-only-paths` (every endpoint additionally enforces `@PreAuthorize`). Enforce a hard page-size cap (`MAX_PAGE_SIZE = 100`) on all paginated admin endpoints.

1. **`GET /api/v1/admin/overview`** (`@PreAuthorize("hasAuthority('platform:read')")`)
   - Returns `PlatformOverviewResponse`:
     - `totalTenants`, `activeTenants`, `suspendedTenants`, `deletedTenants`
     - `totalActiveMemberships` (where `membership.status = ACTIVE` and `tenant.status <> DELETED`)
     - `uniqueUsers` (`COUNT(DISTINCT user_sub)` across active non-deleted memberships)
     - `pendingInvitations` (`status = INVITED AND expires_at > :now AND tenant.status = ACTIVE` — excludes expired and inactive-tenant invites)
2. **`GET /api/v1/admin/tenants`** (`@PreAuthorize("hasAuthority('platform:read')")`)
   - Params: `q` (matches name/slug case-insensitively), `status` (`ACTIVE`/`SUSPENDED`/`DELETED`), `page`, `size` (clamped `1..100`).
   - Uses `TenantRepository` (`JpaSpecificationExecutor<Tenant>`) + **2 batched queries per page** (zero N+1):
     - `countActiveMembershipsByTenantIds(List<UUID>)`
     - `findActiveOwnerEmailsByTenantIds(List<UUID>)` → returns `List<String> ownerEmails` (cleanly handles 0, 1, or multiple active `OWNER`s).
3. **`POST /api/v1/admin/tenants/{tenantId}/suspend`** (`@PreAuthorize("hasAuthority('platform:manage')")`)
   - Request body `TenantStatusChangeRequest`: trims `reason` inside the record's compact constructor **before** Bean Validation runs so `"          x"` is normalized to `"x"` and rejected by `@NotBlank @Size(min = 10, max = 500)`:
     ```java
     public record TenantStatusChangeRequest(
         @NotBlank @Size(min = 10, max = 500) String reason
     ) {
         public TenantStatusChangeRequest {
             reason = reason == null ? null : reason.trim();
         }
     }
     ```
   - Acquires `findByIdForUpdate(tenantId)`.
   - State machine:
     - `DELETED` → `409 Conflict` ("Cannot suspend a deleted workspace")
     - Already `SUSPENDED` → `409 Conflict` ("Workspace is already suspended")
     - `ACTIVE` → sets `SUSPENDED`, writes `AuditAction.TENANT_SUSPENDED` with `AuditVisibility.PLATFORM_ONLY`, storing actor, before/after status, and `reason`.
4. **`POST /api/v1/admin/tenants/{tenantId}/reactivate`** (`@PreAuthorize("hasAuthority('platform:manage')")`)
   - Same `TenantStatusChangeRequest` (`reason` 10–500 chars).
   - Acquires `findByIdForUpdate(tenantId)`.
   - State machine:
     - `ACTIVE` → `409 Conflict` ("Workspace is already active")
     - `DELETED` → `409 Conflict` ("Deleted workspaces cannot be reactivated")
     - `SUSPENDED` → sets `ACTIVE`, writes `AuditAction.TENANT_REACTIVATED` with `AuditVisibility.PLATFORM_ONLY`.
5. **`GET /api/v1/admin/audit-logs`** (`@PreAuthorize("hasAuthority('platform:read')")`)
   - Params: `tenantId`, `action`, `actor` (matches `LOWER(actorEmail) LIKE %q%` OR exact `actorSub`), `visibility` (`ALL` / `PLATFORM_ONLY` / `WORKSPACE`), `page`, `size` (clamped `1..100`).

---

### 4.3 Gateway (`WSO2 APIM 4.7.0` & Asgardeo)

- **New OpenAPI spec `gateway/apis/admin-api.yaml` (`InvoxAdminAPI`, context `/api/v1/admin`, backend `http://localhost:8081/api/v1/admin`):**
  - **Zero exempted paths** (since `/me` lives under `InvoxTenantAPI` at `/api/v1/tenants/me`).
  - `GET /overview`, `GET /tenants`, `GET /audit-logs` → require OAuth2 scope **`invox:admin:read`**.
  - `POST /tenants/{tenantId}/suspend`, `POST /tenants/{tenantId}/reactivate` → require OAuth2 scope **`invox:admin:manage`**.
- Update **`gateway/apis/tenant-api.yaml`** to include `GET /me`.
- Update **`scripts/publish-apim-apis.ps1`** to publish and subscribe `InvoxAdminAPI` (8 APIs total).
- Update **`docs/setup-asgardeo-and-apim.md`** with exact step-by-step console instructions:
  1. Enable **Self-Registration** + mandatory **Account Verification (Email Verification = ON)**.
  2. Create API Resource `Invox Platform Admin API` with scopes `invox:admin:read` and `invox:admin:manage`.
  3. Authorize it under `React frontend → API Authorization` with **RBAC enabled**.
  4. Create role `InvoxSuperAdmin` with both scopes and assign Invox operator accounts.
  5. Under `React frontend → Protocol → Access Token Attributes`, add `roles` and `email_verified` alongside `email`, `given_name`, `family_name`.

---

### 4.4 Frontend (`/admin` Portal & Dedicated Admin Scope Elevation)

- **Zero Regression for Regular Customers:**
  - Standard customer login (`startSignIn()`) continues requesting **strictly** `openid profile email`. Regular users never see admin scope consent prompts or OAuth errors.
  - After sign-in, `AppContext` calls `GET /api/v1/tenants/me` (`200 OK` for all users) to set `superAdminEligible` and `superAdminActive`.
- **Dedicated Admin Scope Elevation (`/admin`):**
  - `AppContext` exposes `startAdminSignIn()` which runs the same PKCE + `state` OAuth flow requesting `openid profile email invox:admin:read invox:admin:manage` and stores `invox_post_login_redirect = '/admin'` in `sessionStorage`.
  - In `AuthCallback.tsx`, read and **immediately remove** `invox_post_login_redirect` from `sessionStorage`, and allow navigation **only** for strictly allowlisted internal paths (`redirect === '/admin'`).
  - When a user visits `/admin`:
    - Unauthenticated → clean **Platform Admin Sign In** card calling `startAdminSignIn()`.
    - Authenticated with `superAdminEligible === false` → directly renders `Access Restricted` (no elevation button).
    - Authenticated with `superAdminEligible === true && superAdminActive === false` → renders **Elevate Admin Session** CTA calling `startAdminSignIn()`.
    - Authenticated with `superAdminActive === true` → full `/admin` portal.
- **Navigation & UX (`Sidebar.tsx` + `AdminPortalPage.tsx`):**
  - `Sidebar.tsx` shows a **Platform Admin** link (`ShieldCheck`) strictly when `superAdminEligible === true`.
  - `AdminPortalPage.tsx` (matching Obsidian Dark / Archival Ivory / Burnt Amber + `<AmbientBackdrop />`):
    - **Header bar:** Invox Platform Admin title, theme toggle, **Back to Workspace** header navigation button (NOT a tab), and Sign out.
    - **Two in-place tabs:**
      1. **Overview & Workspaces:** KPI strip + search input + status filter + Workspace Directory table (showing `ownerEmails`, active members, status) + **Suspend / Reactivate** modal with live character counter (`10–500` chars).
      2. **Platform Audit Log:** Filterable by action, visibility (`All` / `Platform only` / `Workspace`), and actor (`email` or `sub`).
- **Suspended Workspace Customer UX (`AppContext.tsx` / `AppLayout.tsx`):**
  - If `issueContextToken` returns `errorCode: "TENANT_SUSPENDED"`, display a clear *"This workspace has been suspended. Contact support for assistance."* notice instead of a generic error.

---

## 5. Verification Plan

1. **Real WSO2 APIM 4.7.0 Token Contract Test (`DualTokenAuthFilterTest`):**
   - Feed an exact captured WSO2 APIM 4.7.0 `X-JWT-Assertion` payload into `DualTokenAuthFilter` unit tests verifying `roles` / `http://wso2.org/claims/role`, `scope`, and `email_verified` parsing.
   - Verify `groups` is ignored, `InvoxSuperAdmin` without admin scopes gets `superAdminEligible=true` + **zero** `platform:*` authorities in default mode, and `allowEmailBootstrap=true` throws `IllegalStateException` unless an allowlisted dev profile (`local`, `dev`, or `test`) is active and rejects `email_verified != true`.
2. **State Machine, Validation & Audit Isolation Integration Tests (`AdminPortalIntegrationTest`):**
   - Regular user and workspace `OWNER` receive `403` on `/api/v1/admin/**`, while `GET /api/v1/tenants/me` returns `200 { superAdminEligible: false, superAdminActive: false }` with no internal auth metadata.
   - `InvoxSuperAdmin` with only `openid profile email` receives `200 { superAdminEligible: true, superAdminActive: false }` on `/tenants/me` and `403` on `/api/v1/admin/overview`.
   - Suspending an already-`SUSPENDED` tenant → `409`; suspending a `DELETED` tenant → `409`; reactivating an `ACTIVE` or `DELETED` tenant → `409`; empty/whitespace/padded-short (`"          x"`)/oversized `reason` → `400`.
   - `overview` KPIs exclude expired invitations and deleted-tenant memberships; directory batches owners (0, 1, multiple) and clamps `size > 100`.
   - `PLATFORM_ONLY` suspension reasons are visible on `/api/v1/admin/audit-logs` and **completely hidden** from `/api/v1/tenants/current/audit-logs` even after reactivation.
3. **Post-Suspension Access Check:**
   - Verify `POST /api/v1/tenants/{slug}/context-token` for a suspended workspace returns `403` with `errorCode: "TENANT_SUSPENDED"` for a member (generic `403` for non-member).
   - Verify accepting a pending invitation for a suspended workspace fails with `409` (`TENANT_SUSPENDED`).
   - Document and assert the bounded 5-minute (`300s`) residual TTL on already-minted downstream `X-Workspace-Token`s.
4. **Regular-User SPA Login Regression & Build Verification:**
   - `.\mvnw.cmd test` passes across all 8 Maven modules; `npm run typecheck` + `npm run build` pass with 0 errors.
   - Verify normal customer login uses strictly `openid profile email`, calls `GET /api/v1/tenants/me` (`200 { superAdminEligible: false, superAdminActive: false }`), and triggers **zero** `403` errors at WSO2 APIM.
