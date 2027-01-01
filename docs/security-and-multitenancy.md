# Security & Multi-Tenancy Architecture

## 1. Urgent Secret Rotation & Git History Scrubbing Runbook

> [!CAUTION]
> `Manusha-Sathsara/Invox` is a **PUBLIC** GitHub repository. Historical commits on `main` contained a plaintext Asgardeo M2M `clientSecret` for the legacy `pixelaura` organization and local PostgreSQL/fallback passwords in `reset-environment.ps1`, service `application.y*ml` files, and `tenant-service`. Although those literals have been scrubbed from `HEAD`, **secrets in git history remain public until rotated and purged**.

### Immediate Rotation Checklist (Manual Actions)
1. **Asgardeo Console (`pixelaura` org):** Immediately revoke/regenerate the leaked M2M application's `clientSecret` (or delete the legacy M2M app if `pixelaura` is retired in favor of Option A on the `invox` org).
2. **PostgreSQL & SMTP:** Rotate any local, shared, or staging database/SMTP passwords that matched previously committed defaults.
3. **GitHub Repository Settings:** Enable **Secret Scanning** and **Push Protection** on `Manusha-Sathsara/Invox`.
4. **Local Hygiene:** Confirm `.env` is ignored (`git check-ignore .env`) and only store real credentials in untracked `.env` files or Azure/GitHub Actions secret stores.

### Scrubbing Git History with `git filter-repo` (Manual / Coordinated Force-Push)
> [!WARNING]
> Rewriting git history changes commit SHAs and requires a **coordinated force-push**. Do **not** run blindly if collaborators have unmerged local branches; back up the repository mirror first.

1. Install [`git-filter-repo`](https://github.com/newren/git-filter-repo) (e.g. `pip install git-filter-repo`).
2. Clone a fresh bare mirror:
   ```powershell
   git clone --mirror https://github.com/Manusha-Sathsara/Invox.git Invox-mirror.git
   cd Invox-mirror.git
   ```
3. Create an **untracked** `replacements.txt` outside the repo containing exact leaked strings mapped to `REDACTED` (never commit `replacements.txt`):
   ```text
   REDACTED_ASGARDEO_CLIENT_SECRET==>REDACTED_SECRET
   REDACTED_DB_PASSWORD==>REDACTED_PASSWORD
   ```
4. Run `git filter-repo` to rewrite all branches and tags:
   ```powershell
   git filter-repo --replace-text ..\replacements.txt
   ```
5. Verify zero historical occurrences remain:
   ```powershell
   git log --all -p -S "REDACTED_ASGARDEO_CLIENT_SECRET"
   ```
6. Coordinate with all contributors, then force-push all branches and tags and delete `replacements.txt`:
   ```powershell
   git push --force --all
   git push --force --tags
   Remove-Item ..\replacements.txt
   ```
7. Re-clone fresh working copies (`git clone`) rather than pulling into pre-rewrite clones, and contact GitHub Support if cached PR views still retain old blobs.

---

## 2. Option A Dual-Token Zero-Trust Flow

Because Asgardeo Free Tier does not include paid B2B sub-organization APIs or sub-org tenant/role claims, Invox separates **identity verification** (`X-JWT-Assertion` from WSO2 APIM) from **workspace membership & RBAC** (`X-Workspace-Token` minted by `tenant-service`):

```text
[React SPA] (@asgardeo/react OIDC PKCE: openid, profile, email)
     │  1. Bearer Access Token (+ X-Workspace-Token for tenant-scoped routes)
     ▼
[WSO2 API Manager 4.7.0] (Port 8243)
     │  2. Validates Asgardeo token via JWKS, enforces CORS & rate limits
     │  3. Emits RSA-signed X-JWT-Assertion (verified sub, email)
     ├───────────────────────────────────────────────────────────┐
     │ (Onboarding / Workspace Switch)                           │ (Business APIs: 8082–8086)
     ▼                                                           ▼
[tenant-service :8081]                              [Downstream Microservices]
  • Verifies X-JWT-Assertion                          • invox-common-security DualTokenAuthFilter
  • Checks PostgreSQL tenant.memberships (ACTIVE)     • Verifies BOTH X-JWT-Assertion & X-Workspace-Token offline
  • Mints short-lived RS256 X-Workspace-Token         • Asserts workspaceToken.sub == apimAssertion.sub (else 403)
    (iss=invox-tenant-service, sub, tenant_id,        • Rejects/ignores client X-Tenant-Id / ?tenant= / body.tenantId
     role, perms, membership_ver, exp=5m)             • Sets TenantContext & SecurityContextHolder in try / finally
                                                      • Hibernate 6 @TenantId filters all queries by tenant_id
```

> **Note:** The `perms` claim in `X-Workspace-Token` is optional and informational only; `invox-common-security` always derives granted authorities strictly from the verified `role`.

### Anti-Patterns Prevented
- **No Client-Side Tenant Spoofing (IDOR Prevention):** Clients can never override `tenantId` via `X-Tenant-Id`, `?tenant=`, or request body fields. `TenantContext` is populated strictly from verified `X-Workspace-Token` paired with `X-JWT-Assertion`.
- **No Cross-User Token Splicing:** `DualTokenAuthFilter` asserts `workspaceToken.sub.equals(apimAssertion.sub)` on every request; mismatching tokens return `403 Forbidden`.
- **No Client-Side SCIM or M2M Secrets:** The SPA uses presentation scopes only (`openid`, `profile`, `email`) and never holds client secrets.
- **OAuth 2.0 PKCE + `state` CSRF Guard & Session-Scoped Token Storage:** The SPA generates a cryptographic PKCE S256 verifier and random `state` per login, validates `state` strictly on `/callback`, sets `<meta name="referrer" content="no-referrer">`, and stores OAuth & workspace tokens in tab-scoped `sessionStorage` (never `localStorage`).
- **Logo URL Hardening:** Workspace `logoUrl` fields accept only `https://` URLs (`^$|^https://\S+$`), blocking `javascript:` schemes and plaintext internal metadata URLs.
- **No Per-Request Hop to `tenant-service`:** Downstream services verify `X-Workspace-Token` offline using `tenant-service`'s JWKS/public key, keeping services decoupled and scale-to-zero friendly.
- **Internal Service-to-Service Forwarding:** Calls such as `payment-service → invoice-service` or `notification-pdf-service → invoice-service` forward both `X-JWT-Assertion` and `X-Workspace-Token` over private internal ingress — no static shared internal secrets.

---

## 3. Spring Boot Request Ingress & Hibernate 6 `@TenantId` Isolation

1. `CorrelationIdFilter` validates or generates `X-Correlation-Id`, binds it to SLF4J MDC, and clears MDC in `finally`.
2. `DualTokenAuthFilter` (`invox-common-security`):
   - Permits configured health/info routes (`/actuator/health/**`, `/actuator/info`).
   - Validates `X-JWT-Assertion` RS256 signature, issuer, expiration, and `sub` (returns `401` `ProblemDetail` on failure).
   - For identity-only onboarding routes (e.g. `POST /api/v1/tenants/register`, pending invites inbox), populates `InvoxPrincipal` with `tenantId = null`.
   - For all tenant-scoped routes, validates `X-Workspace-Token` RS256 signature, issuer (`invox-tenant-service`), expiration, UUID `tenant_id`, and `WorkspaceRole`, then verifies `workspaceToken.sub.equals(apimAssertion.sub)` (`403` on mismatch).
   - Populates `TenantContext` and `SecurityContextHolder` (with `InvoxPermission` authorities and `ROLE_<ROLE>`), guaranteeing cleanup in `finally`:
   ```java
   try {
       TenantContext.set(tenantId, sub, email, role);
       SecurityContextHolder.getContext().setAuthentication(auth);
       filterChain.doFilter(request, response);
   } finally {
       TenantContext.clear();
       SecurityContextHolder.clearContext();
   }
   ```
3. `TenantIdentifierResolverImpl` (`CurrentTenantIdentifierResolver<UUID>`) bridges Hibernate 6 `@TenantId` (`UUID tenant_id NOT NULL`) to `TenantContext.getTenantId()`, failing closed with `IllegalStateException` if unset during tenant-scoped persistence.
4. Every service owns its own PostgreSQL schema (`tenant`, `customer`, `product`, `invoice`, `payment`, `notification`) with Flyway migrations and `spring.jpa.hibernate.ddl-auto: validate`.

---

## 4. Workspace Membership Lifecycle & RBAC Matrix

One Asgardeo user can belong to **multiple workspaces** with a different role in each. All membership state lives in `tenant-service` (`tenant.memberships`, `tenant.invitations`, `tenant.audit_logs`).

### Member Lifecycle States
- **`INVITED`:** Cryptographically random single-use token with 7-day expiry; resendable/revocable; appears in the invitee's **Pending Invites** inbox once signed in with that verified email.
- **`ACTIVE`:** Full workspace access governed by the role permission matrix below.
- **`SUSPENDED`:** Immediately blocked from minting or refreshing `X-Workspace-Token` (existing short-lived tokens expire within 5 min); historical invoices and audit attribution remain intact and the member can be reactivated.
- **`REMOVED`:** Soft-removed; preserves historical `created_by` attribution across invoices, payments, and audit logs.

### Role → Permission Matrix (Enforced via `@PreAuthorize`)

| Permission | Owner | Admin | Accountant | Viewer |
|---|:---:|:---:|:---:|:---:|
| `workspace:delete` / `ownership:transfer` | ✓ | — | — | — |
| `settings:manage` (branding, tax, prefix, currency*) | ✓ | ✓ | — | — |
| `members:manage` (role changes, suspend, remove) | ✓ | ✓ (not Owners) | — | — |
| `members:invite` (invite, resend, revoke) | ✓ | ✓ | — | — |
| `members:read` | ✓ | ✓ | ✓ | ✓ |
| `audit:read` | ✓ | ✓ | — | — |
| `customers:read` / `products:read` / `invoices:read` / `pdf:download` | ✓ | ✓ | ✓ | ✓ |
| `customers:write` / `products:write` | ✓ | ✓ | ✓ | — |
| `invoices:write` / `invoices:issue` / `invoices:void` | ✓ | ✓ | ✓ | — |
| `payments:record` / `payments:read` | ✓ | ✓ | ✓ | `read` only |

*\*Workspace currency is only changeable before the first issued invoice.*

### Membership Safety Invariants
- **Always ≥ 1 Active Owner:** Enforced inside a database transaction locking the tenant row (`SELECT ... FOR UPDATE`) before any demote, suspend, remove, or leave operation.
- **Atomic Ownership Transfer:** Owner transfers ownership to another `ACTIVE` member with confirmation, atomically promoting the target to `OWNER` and demoting the former owner to `ADMIN`.
- **Self-Service Leave:** Any member except the last `OWNER` can leave a workspace.
- **Versioned Revocation & Audit Log:** Role changes, suspensions, and removals increment `membership_ver` and append an immutable entry to `tenant.audit_logs` (`actor_user_id`, `action`, `target_type`, `target_id`, `before_json`, `after_json`, `correlation_id`, `created_at`).
