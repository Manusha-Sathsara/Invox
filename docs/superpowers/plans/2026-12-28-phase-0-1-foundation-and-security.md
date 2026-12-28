# Phase 0 & 1: Consolidation, Security Scrub, Maven Parent & Dual-Token Starter

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:subagent-driven-development` (recommended) or `superpowers:executing-plans` to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Consolidate the fragmented repo (`main` + untracked `INVOX/`) into one clean, secret-free monorepo on a fresh branch from `main`, establish the Java 21 / Spring Boot 3.4.5 multi-module Maven parent, build and fully unit-test the shared `invox-common-security` dual-token starter, and update the baseline docs/ADRs.

**Architecture:** Clean branch `chore/phase-0-consolidation-and-security` cut from `main` (which already contains PRs #32–#34). Assets (`invoice-service`, `payment-service`, `notification-pdf-service`, `invox.svg`, and project PDFs) are rescued from `INVOX/` before removing `INVOX/`. All 6 services live under a single `services/pom.xml` parent using `./mvnw` and share `invox-common-security`, a Spring Boot auto-configured starter that validates APIM's `X-JWT-Assertion` (RSA) and `tenant-service`'s `X-Workspace-Token` (RSA), enforces `sub` matching, populates `TenantContext` + Spring Security authorities (`InvoxPermission`), clears `TenantContext` in `finally`, binds Hibernate 6 `@TenantId`, propagates `X-Correlation-Id`, and emits RFC 7807 `ProblemDetail` errors.

**Tech Stack:** Git, PowerShell 5.1, Java 21 target (`--release 21`, built on local JDK 23), Maven Wrapper (`./mvnw`), Spring Boot `3.4.5`, Spring Security 6, `nimbus-jose-jwt` `9.47`, Hibernate 6 (bundled with Boot 3.4.5), JUnit 5, MockMvc, AssertJ.

**Spec:** [2026-12-28-invox-modernization-design.md](file:///d:/dev/Invox/docs/superpowers/specs/2026-12-28-invox-modernization-design.md)  
**Master Plan:** [2026-12-28-invox-master-plan.md](file:///d:/dev/Invox/docs/superpowers/plans/2026-12-28-invox-master-plan.md)

## Global Constraints
- Canonical Asgardeo org: `invox` (`https://api.asgardeo.io/t/invox`), SPA client ID `ngkzdr_MqLyTWSyjV6kh4xyB29wa`.
- Zero literal passwords, client secrets, or wildcard CORS (`*`) in any tracked file (`Manusha-Sathsara/Invox` is `PUBLIC`).
- Java `21` LTS bytecode target (`<maven.compiler.release>21</maven.compiler.release>`), Spring Boot `3.4.5`, Maven wrapper (`./mvnw` / `mvnw.cmd`).
- Regular chronological commits on focused branches; no fabricated backdated timestamps.
- Update `/docs` inside the same milestone commits.
- Windows PowerShell 5.1 shell rules: no `&&` / `||` chaining; use `;` and check `$LASTEXITCODE`.
- Do NOT modify `services/*/src` business logic beyond Phase 0 secret removal and rescuing the 3 unmerged services — full service migrations/Flyway/RBAC implementation happen in Plan 2.

## Review Focus
1. **Cross-user token splicing:** Attacker sends User A's valid `X-JWT-Assertion` paired with User B's valid `X-Workspace-Token` (different `sub`). Expected: `403 Forbidden` with RFC 7807 `ProblemDetail`, `TenantContext` stays empty.
2. **Client-supplied tenant spoofing:** Request includes `X-Tenant-Id`, `tenant` header, or `?tenant=` query param alongside valid tokens (or with missing `X-Workspace-Token`). Expected: Spoofed header/param is never read into `TenantContext`; missing `X-Workspace-Token` on a tenant-scoped route returns `401 Unauthorized`; mismatched spoof returns ignored/rejected without cross-tenant leak.
3. **Wrong issuer / expired / tampered JWT signature:** Valid base64 payload signed by an attacker key, expired `exp`, missing `tenant_id`, or `X-Workspace-Token` bearing APIM's issuer (or vice versa). Expected: `401 Unauthorized`, never falls back to `"default-tenant"`.
4. **ThreadLocal leakage across pooled Tomcat threads:** Controller throws an uncaught `RuntimeException` inside a tenant-scoped request. Expected: `TenantContext.getTenantId()` and `MDC.get("correlationId")` are `null` immediately after the filter chain completes.
5. **Non-tenant public/onboarding routes & opt-in local-dev safety:** `/actuator/health/**` and `tenant-service` onboarding routes (e.g. `POST /api/v1/tenants/register`, `POST /api/v1/tenants/{slug}/context-token`) require `X-JWT-Assertion` (except health probes) without requiring `X-Workspace-Token`. Default/prod profile with missing public key config fails fast at startup rather than silently disabling signature verification.

## File Structure
- Modify: `AGENTS.md` (amend §4 for Option A dual-token design)
- Modify: `reset-environment.ps1` (remove all hardcoded secrets; require env vars)
- Delete: `INVOX/` (after rescuing unique assets)
- Delete: `services/user-service/` (deprecated; absorbed into `tenant-service` in Plan 2 — keep git history intact)
- Move/Copy into tracked paths:
  - `INVOX/services/invoice-service` → `services/invoice-service`
  - `INVOX/services/payment-service` → `services/payment-service`
  - `INVOX/services/notification-pdf-service` → `services/notification-pdf-service`
  - `INVOX/Logo/invox.svg` → `frontend/public/invox.svg`
  - `INVOX/*.pdf` → `docs/archive/`
- Modify: `services/{tenant,customer,product,invoice,payment,notification-pdf}-service/src/main/resources/application.y*ml` (strip literal secrets; unify ports `8081–8086`)
- Create: `services/pom.xml`, `services/mvnw`, `services/mvnw.cmd`, `services/.mvn/` (multi-module Maven parent targeting Java 21 + Boot 3.4.5)
- Create: `services/invox-common-security/pom.xml`
- Create: `services/invox-common-security/src/main/java/com/invox/security/`:
  - `WorkspaceRole.java` — `{OWNER, ADMIN, ACCOUNTANT, VIEWER}`
  - `InvoxPermission.java` — canonical permission strings + immutable `rolePermissions(WorkspaceRole)` map
  - `TenantContext.java` — `ThreadLocal<UUID> tenantId`, `ThreadLocal<String> userId`, `ThreadLocal<String> userEmail`, `ThreadLocal<WorkspaceRole> role`, `clear()`
  - `InvoxPrincipal.java` — immutable record `(String sub, String email, UUID tenantId, WorkspaceRole role, Set<InvoxPermission> permissions, long membershipVersion)`
  - `InvoxSecurityProperties.java` — `@ConfigurationProperties("invox.security")` (issuer/public key/JWKS URIs for APIM + tenant-service, identity-only path matchers, permit-all paths, clock skew)
  - `RsaJwtVerifier.java` — Nimbus JOSE RS256 verifier supporting inline PEM, file path, or cached JWKS URL; enforces issuer, `exp` (with skew), signature, and `alg=RS256`
  - `CorrelationIdFilter.java` — `Ordered.HIGHEST_PRECEDENCE`, sanitizes/generates `X-Correlation-Id`, sets header + MDC, clears MDC in `finally`
  - `DualTokenAuthFilter.java` — validates `X-JWT-Assertion` (+ `X-Workspace-Token` on tenant-scoped routes), enforces `sub` equality, rejects tampered/missing/mismatched tokens, ignores spoofed `X-Tenant-Id`/`?tenant=`, sets `SecurityContextHolder` + `TenantContext`, clears in `finally`
  - `TenantIdentifierResolverImpl.java` — Hibernate 6 `CurrentTenantIdentifierResolver<UUID>` reading `TenantContext.getTenantId()`, throwing on unset tenant during tenant-entity access
  - `GlobalProblemDetailAdvice.java` — `@RestControllerAdvice` emitting RFC 7807 `ProblemDetail` with `correlationId` (never leaking stack traces)
  - `InvoxSecurityAutoConfiguration.java` — Spring Boot auto-config registering properties, verifiers, filters, `SecurityFilterChain`, `@EnableMethodSecurity`, registered via `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`
- Create: `services/invox-common-security/src/test/java/com/invox/security/`:
  - `TestKeyPairSupport.java`
  - `WorkspaceRolePermissionsTest.java`
  - `RsaJwtVerifierTest.java`
  - `DualTokenAuthFilterTest.java`
  - `CorrelationIdFilterTest.java`
  - `TenantIdentifierResolverImplTest.java`
  - `InvoxSecurityAutoConfigurationTest.java`
- Create/Update Docs: `docs/decisions.md` (ADRs 005–010), `docs/security-and-multitenancy.md` (`pixelaura` rotation + `git filter-repo` runbook + dual-token & RBAC matrix), `docs/roadmap.md`, `docs/troubleshooting.md`.

---

### Task 1: Sync Branch with `main` and Create Phase 0 Working Branch

**Files:**
- Modify: git branch state only (discard the trailing-newline unstaged diff in `TenantUserRepository.java`)

- [ ] **Step 1: Verify unstaged diff is only the trailing blank line and switch to `main`**

Run:
```powershell
git -C d:\dev\Invox diff --stat
git -C d:\dev\Invox checkout -- services/tenant-service/src/main/java/com/invox/tenant/repository/TenantUserRepository.java
git -C d:\dev\Invox checkout main
git -C d:\dev\Invox status -s
```
Expected: On `main` (`34ae65f`), only untracked `?? INVOX/` appears.

- [ ] **Step 2: Create focused branch from `main`**

Run:
```powershell
git -C d:\dev\Invox checkout -b chore/phase-0-consolidation-and-security
git -C d:\dev\Invox branch --show-current
```
Expected: `chore/phase-0-consolidation-and-security`

---

### Task 2: Rescue `INVOX/` Assets, Remove Duplicate Folder & Deprecate `user-service`

**Files:**
- Create (copied): `services/invoice-service/`, `services/payment-service/`, `services/notification-pdf-service/` (excluding `target/`)
- Create (copied): `frontend/public/invox.svg`
- Create (copied): `docs/archive/*.pdf`
- Delete: `INVOX/`
- Delete: `services/user-service/` (git rm — preserved in git history)

- [ ] **Step 1: Verify the 3 target services do not yet exist in `services/` and copy them without `target/` build output**

Run:
```powershell
foreach ($svc in @("invoice-service","payment-service","notification-pdf-service")) {
  $src = "d:\dev\Invox\INVOX\services\$svc"
  $dst = "d:\dev\Invox\services\$svc"
  robocopy $src $dst /E /XD target node_modules .git /NFL /NDL /NJH /NJS /NC /NS
  if ($LASTEXITCODE -ge 8) { throw "robocopy failed for $svc ($LASTEXITCODE)" }
}
New-Item -ItemType Directory -Force d:\dev\Invox\frontend\public | Out-Null
Copy-Item d:\dev\Invox\INVOX\Logo\invox.svg d:\dev\Invox\frontend\public\invox.svg -Force
New-Item -ItemType Directory -Force d:\dev\Invox\docs\archive | Out-Null
Get-ChildItem d:\dev\Invox\INVOX -Filter "*.pdf" | Copy-Item -Destination d:\dev\Invox\docs\archive -Force
```
Expected: Exit code 0; `services/` now has `tenant-service`, `customer-service`, `product-service`, `invoice-service`, `payment-service`, `notification-pdf-service`, and `user-service`.

- [ ] **Step 2: Double-check no unique Java files exist in `INVOX/services/{customer,product,tenant}-service` vs `main`, then remove `INVOX/` and `git rm -r services/user-service`**

Run:
```powershell
foreach ($svc in @("customer-service","product-service","tenant-service")) {
  $inFiles = Get-ChildItem "d:\dev\Invox\INVOX\services\$svc\src" -Recurse -File -Filter *.java | ForEach-Object { $_.Name }
  $mainFiles = Get-ChildItem "d:\dev\Invox\services\$svc\src" -Recurse -File -Filter *.java | ForEach-Object { $_.Name }
  $diff = Compare-Object $mainFiles $inFiles | Where-Object { $_.SideIndicator -eq '=>' }
  Write-Host "$svc INVOX-only files: $($diff.InputObject -join ', ')"
}
```
Expected: Verify any listed file is genuinely obsolete before deleting `INVOX/` (if a file appears, inspect it first!). Once verified:
```powershell
Remove-Item -Recurse -Force d:\dev\Invox\INVOX
git -C d:\dev\Invox rm -r services/user-service
```

- [ ] **Step 3: Add `docs/archive/` ignore? No — PDFs total ~1.1 MB, safe to keep or check size**

Run:
```powershell
(Get-ChildItem d:\dev\Invox\docs\archive -File | Measure-Object -Property Length -Sum).Sum / 1MB
```
Expected: `< 2` MB.

- [ ] **Step 4: Commit**

```powershell
git -C d:\dev\Invox add services/invoice-service services/payment-service services/notification-pdf-service frontend/public/invox.svg docs/archive
git -C d:\dev\Invox commit -m "chore: rescue unmerged services and brand assets from INVOX folder and remove duplicate"
```

---

### Task 3: Scrub Literal Secrets, Unify Ports & Update Core Docs

**Files:**
- Modify: `reset-environment.ps1`
- Modify: `services/tenant-service/src/main/resources/application.yml`
- Modify: `services/customer-service/src/main/resources/application.yaml`
- Modify: `services/product-service/src/main/resources/application.yml`
- Modify: `services/invoice-service/src/main/resources/application.yml` (check exact extension `.yml`/`.yaml`)
- Modify: `services/payment-service/src/main/resources/application.yml`
- Modify: `services/notification-pdf-service/src/main/resources/application.yml`
- Modify: `AGENTS.md` (amend §4 to reflect Option A dual-token architecture)
- Modify: `docs/decisions.md` (append ADR-005 through ADR-010)
- Modify: `docs/security-and-multitenancy.md` (add `pixelaura` secret rotation + `git filter-repo` runbook + dual-token & RBAC matrix)
- Modify: `docs/roadmap.md` (sync to 6-phase plan)
- Create: `docs/troubleshooting.md` (seed with real issues uncovered so far)
- Create: `.env.example` (root, env variable names only — no real values)

- [ ] **Step 1: Replace hardcoded secrets in `reset-environment.ps1` with required env vars**

Read `DB_URL`/`DB_PASSWORD` from `$env:DB_PASSWORD` and fail with a clear error message if unset; drop the leaked `pixelaura` Asgardeo M2M credentials completely (Option A does not use sub-org M2M deletion).

- [ ] **Step 2: Scrub all literal secrets & unify ports across all 6 service YAML files**

Ports: `tenant-service` `8081`, `customer-service` `8082`, `product-service` `8083`, `invoice-service` `8084`, `payment-service` `8085`, `notification-pdf-service` `8086`.
Every secret/password uses `${DB_PASSWORD}` / `${SMTP_PASSWORD:}` / `${ASGARDEO_CLIENT_SECRET:}` with **zero literal fallback values**. Change default Asgardeo org placeholder from `pixelaura`/`invox1` to `${ASGARDEO_ORG:invox}`. Ensure root `.env.example` documents every variable with dummy placeholders (`change_me`).

- [ ] **Step 3: Run secret scan check across the working tree**

Run:
```powershell
git -C d:\dev\Invox grep -n -E '(NU5gIvqd|PGPASSWORD\s*=\s*"1221"|password:\s*["'\'']?[A-Za-z0-9!@#$%^&*_-]{3,}["'\'']?$)' -- ':!*.md' ':!*.pdf' ':!package-lock.json'
```
Expected: Zero matches.

- [ ] **Step 4: Amend `AGENTS.md` §4 and update `docs/decisions.md`, `docs/security-and-multitenancy.md`, `docs/roadmap.md`, `docs/troubleshooting.md`**

- `AGENTS.md` §4: document dual-token zero-trust (`X-JWT-Assertion` from WSO2 APIM + `X-Workspace-Token` from `tenant-service`) replacing B2B sub-org claims on Asgardeo Free Tier.
- `docs/decisions.md`: add ADR-005 (DB-backed multi-tenancy on Asgardeo Free), ADR-006 (Dual-token `X-JWT-Assertion` + `X-Workspace-Token` & per-service schemas), ADR-007 (Merging `user-service` into `tenant-service`), ADR-008 (ACA scale-to-zero + immutable APIM 4.7.0 gateway vs AKS on $100 Edu budget), ADR-009 (Ivory/Obsidian/Amber design system), ADR-010 (PostgreSQL `SKIP LOCKED` PDF/email job queue vs RabbitMQ/Service Bus/Kafka).
- `docs/security-and-multitenancy.md`: add urgent `pixelaura` secret rotation checklist, exact `git filter-repo` commands (labeled manual/coordinated force-push), Option A dual-token diagram, and RBAC permission matrix from Spec §5.3.
- `docs/troubleshooting.md`: record real bugs diagnosed in Phase 0 (Java 25/Boot 4.1 vs Java 21/Boot 3.3 split, Asgardeo free-tier sub-org API 403/paid gate, `@asgardeo/react` `clientId` vs `clientID`, missing `apim-km-asgardeo` dropin, port collisions).

- [ ] **Step 5: Commit**

```powershell
git -C d:\dev\Invox add AGENTS.md .env.example reset-environment.ps1 services/ docs/
git -C d:\dev\Invox commit -m "chore(security): scrub hardcoded secrets, unify ports, and update ADRs and security docs"
```

---

### Task 4: Multi-Module Maven Parent (`services/pom.xml`) & `invox-common-security` Skeleton

**Files:**
- Create: `services/pom.xml`
- Copy: `services/mvnw`, `services/mvnw.cmd`, `services/.mvn/` (from `services/tenant-service/`)
- Create: `services/invox-common-security/pom.xml`
- Create: `services/invox-common-security/src/main/java/com/invox/security/WorkspaceRole.java`
- Create: `services/invox-common-security/src/main/java/com/invox/security/InvoxPermission.java`
- Create: `services/invox-common-security/src/main/java/com/invox/security/TenantContext.java`
- Create: `services/invox-common-security/src/main/java/com/invox/security/InvoxPrincipal.java`
- Test: `services/invox-common-security/src/test/java/com/invox/security/WorkspaceRolePermissionsTest.java`

**Interfaces:**
- Produces:
  - `enum WorkspaceRole { OWNER, ADMIN, ACCOUNTANT, VIEWER }`
  - `enum InvoxPermission` with `String authority()` values: `workspace:delete`, `ownership:transfer`, `settings:manage`, `members:manage`, `members:invite`, `members:read`, `audit:read`, `customers:read`, `customers:write`, `products:read`, `products:write`, `invoices:read`, `invoices:write`, `invoices:issue`, `invoices:void`, `payments:read`, `payments:record`, `pdf:download`
  - `static Set<InvoxPermission> InvoxPermission.forRole(WorkspaceRole role)`
  - `static Set<String> InvoxPermission.authoritiesForRole(WorkspaceRole role)`
  - `record InvoxPrincipal(String sub, String email, UUID tenantId, WorkspaceRole role, Set<InvoxPermission> permissions, long membershipVersion)` (nullable `tenantId`/`role` on identity-only onboarding routes)
  - `TenantContext` with `set(UUID tenantId, String userId, String userEmail, WorkspaceRole role)`, `getTenantId()`, `getUserId()`, `getUserEmail()`, `getRole()`, `clear()`

- [ ] **Step 1: Set up `services/pom.xml` (Spring Boot `3.4.5` parent, `<maven.compiler.release>21</maven.compiler.release>`, `<nimbus-jose-jwt.version>9.47</nimbus-jose-jwt.version>`, `<springdoc.version>2.8.6</springdoc.version>`) listing initially `<module>invox-common-security</module>` (the 6 service modules join in Plan 2 as each is upgraded to Boot 3.4.5). Copy Maven wrapper from `services/tenant-service/`.**

- [ ] **Step 2: Write failing `WorkspaceRolePermissionsTest`**

Test assertions:
- `InvoxPermission.forRole(OWNER)` contains `workspace:delete`, `ownership:transfer`, `settings:manage`, `members:manage`, `audit:read`, `invoices:issue`, `payments:record`, `pdf:download`.
- `InvoxPermission.forRole(ADMIN)` contains `settings:manage`, `members:manage`, `members:invite`, `audit:read`, and does **NOT** contain `workspace:delete` or `ownership:transfer`.
- `InvoxPermission.forRole(ACCOUNTANT)` contains `customers:write`, `products:write`, `invoices:write`, `invoices:issue`, `invoices:void`, `payments:record`, `members:read`, and does **NOT** contain `members:invite`, `members:manage`, `settings:manage`, `audit:read`.
- `InvoxPermission.forRole(VIEWER)` contains only `members:read`, `customers:read`, `products:read`, `invoices:read`, `payments:read`, `pdf:download` (no write/issue/void/record/manage permissions).
- `TenantContext.clear()` resets all 4 ThreadLocal fields to `null`.

- [ ] **Step 3: Run test to verify failure**

Run: `Push-Location d:\dev\Invox\services; .\mvnw.cmd -pl invox-common-security test; Pop-Location`
Expected: FAIL (missing classes).

- [ ] **Step 4: Implement `WorkspaceRole`, `InvoxPermission`, `TenantContext`, `InvoxPrincipal`**

Use unmodifiable `EnumSet` maps inside `InvoxPermission`, and plain `ThreadLocal` fields inside `TenantContext` with `clear()` calling `.remove()` on every field.

- [ ] **Step 5: Run test to verify pass**

Run: `Push-Location d:\dev\Invox\services; .\mvnw.cmd -pl invox-common-security test; Pop-Location`
Expected: PASS (`BUILD SUCCESS`, Java 21 release target).

- [ ] **Step 6: Commit**

```powershell
git -C d:\dev\Invox add services/pom.xml services/mvnw services/mvnw.cmd services/.mvn services/invox-common-security
git -C d:\dev\Invox commit -m "feat(security): add Java 21 Maven parent and RBAC role/permission model"
```

---

### Task 5: `RsaJwtVerifier` & `InvoxSecurityProperties` (RS256 Verification with Fail-Closed Startup)

**Files:**
- Create: `services/invox-common-security/src/main/java/com/invox/security/InvoxSecurityProperties.java`
- Create: `services/invox-common-security/src/main/java/com/invox/security/JwtVerificationException.java`
- Create: `services/invox-common-security/src/main/java/com/invox/security/RsaJwtVerifier.java`
- Test: `services/invox-common-security/src/test/java/com/invox/security/TestKeyPairSupport.java`
- Test: `services/invox-common-security/src/test/java/com/invox/security/RsaJwtVerifierTest.java`

**Interfaces:**
- Consumes: `nimbus-jose-jwt` `SignedJWT`, `RSASSAVerifier`, `JWKSet`
- Produces:
  - `InvoxSecurityProperties` (`prefix = "invox.security"`):
    - `TokenSource apimAssertion` (`issuer`, `publicKeyPem`, `publicKeyPath`, `jwksUri`, `headerName = "X-JWT-Assertion"`)
    - `TokenSource workspaceToken` (`issuer = "invox-tenant-service"`, `publicKeyPem`, `publicKeyPath`, `jwksUri`, `headerName = "X-Workspace-Token"`)
    - `long clockSkewSeconds = 30`
    - `List<String> permitAllPaths = ["/actuator/health/**", "/actuator/info"]`
    - `List<String> identityOnlyPaths = []`
    - `boolean requireWorkspaceTokenByDefault = true`
  - `JWTClaimsSet RsaJwtVerifier.verify(String rawJwt)` — throws `JwtVerificationException` on null/blank, non-RS256 `alg`, bad signature, wrong `iss`, expired `exp` beyond clock skew, or missing `sub`.

- [ ] **Step 1: Write failing `RsaJwtVerifierTest`**

Assertions:
- Valid RS256 token signed by matching private key with expected `iss`, future `exp`, and `sub` returns `JWTClaimsSet` matching `sub`/`email`.
- Token signed by a **different** RSA key throws `JwtVerificationException`.
- Token with wrong `iss` throws `JwtVerificationException`.
- Expired token (`exp` 120s in the past with 30s skew) throws `JwtVerificationException`.
- Token with `alg=none` or `HS256` throws `JwtVerificationException`.
- Constructing `RsaJwtVerifier` with no `publicKeyPem`, `publicKeyPath`, or `jwksUri` throws `IllegalStateException` (fail closed!).
- Token with valid signature and `exp` 10s in the past succeeds within `clockSkewSeconds = 30`.

- [ ] **Step 2: Run test to verify failure**

Run: `Push-Location d:\dev\Invox\services; .\mvnw.cmd -pl invox-common-security test -Dtest=RsaJwtVerifierTest; Pop-Location`
Expected: FAIL.

- [ ] **Step 3: Implement `InvoxSecurityProperties`, `JwtVerificationException`, and `RsaJwtVerifier`**

Use Nimbus `SignedJWT.parse`, reject any `JWSAlgorithm` other than `RS256`, verify against cached RSA public key(s) (supporting PEM string, PEM/X.509 cert file path — WSO2 APIM emits `.crt`/`.pem`! — or remote JWKS refreshed on unknown `kid` with simple TTL), validate `iss`, `sub` non-blank, and `exp` with `clockSkewSeconds`.

- [ ] **Step 4: Run test to verify pass**

Run: `Push-Location d:\dev\Invox\services; .\mvnw.cmd -pl invox-common-security test -Dtest=RsaJwtVerifierTest; Pop-Location`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git -C d:\dev\Invox add services/invox-common-security
git -C d:\dev\Invox commit -m "feat(security): add fail-closed RS256 JWT verifier for APIM and workspace tokens"
```

---

### Task 6: `CorrelationIdFilter`, `DualTokenAuthFilter`, `TenantIdentifierResolverImpl` & `GlobalProblemDetailAdvice`

**Files:**
- Create: `services/invox-common-security/src/main/java/com/invox/security/CorrelationIdFilter.java`
- Create: `services/invox-common-security/src/main/java/com/invox/security/DualTokenAuthFilter.java`
- Create: `services/invox-common-security/src/main/java/com/invox/security/TenantIdentifierResolverImpl.java`
- Create: `services/invox-common-security/src/main/java/com/invox/security/GlobalProblemDetailAdvice.java`
- Test: `services/invox-common-security/src/test/java/com/invox/security/CorrelationIdFilterTest.java`
- Test: `services/invox-common-security/src/test/java/com/invox/security/DualTokenAuthFilterTest.java`
- Test: `services/invox-common-security/src/test/java/com/invox/security/TenantIdentifierResolverImplTest.java`

**Interfaces:**
- Consumes: `RsaJwtVerifier`, `InvoxSecurityProperties`, `TenantContext`, `InvoxPrincipal`, `WorkspaceRole`, `InvoxPermission`
- Produces:
  - `CorrelationIdFilter` (constant `HEADER = "X-Correlation-Id"`, `MDC_KEY = "correlationId"`): accepts safe client header (`^[a-zA-Z0-9._-]{1,64}$`) or generates `UUID.randomUUID()`, sets response header & MDC, clears MDC in `finally`.
  - `DualTokenAuthFilter`:
    - Skips `permitAllPaths` (AntPathMatcher).
    - Requires valid `X-JWT-Assertion` (else `401` JSON `ProblemDetail`).
    - On `identityOnlyPaths`: sets `InvoxPrincipal` with `tenantId = null`, `role = null`, empty permissions.
    - On all other routes: requires valid `X-Workspace-Token` (else `401`), requires non-blank valid UUID `tenant_id` & valid `WorkspaceRole` (else `401`), asserts `workspaceSub.equals(apimSub)` (else `403`), **never** reads `X-Tenant-Id`, `tenant`, or `?tenant=`, sets `TenantContext` + `SecurityContextHolder` (authorities = `InvoxPermission.authoritiesForRole(role)` + `"ROLE_" + role.name()`), clears BOTH in `finally`.
  - `TenantIdentifierResolverImpl implements CurrentTenantIdentifierResolver<UUID>`: returns `TenantContext.getTenantId()` or throws `IllegalStateException("TenantContext not set")` when `tenantId == null` (`validateExistingCurrentSessions() == true`).
  - `GlobalProblemDetailAdvice`: handles `AccessDeniedException` (`403`), `MethodArgumentNotValidException` (`400` with field errors), `IllegalArgumentException` (`400`), `ObjectOptimisticLockingFailureException` (`409 Conflict`), and fallback `Exception` (`500` generic message, logs detail with `correlationId`, zero stack trace in response).

- [ ] **Step 1: Write failing tests covering all 5 Review Focus items**

Include assertions for:
1. Valid APIM assertion (`sub=user-a`) + valid workspace token (`sub=user-a`, `tenant_id=uuid1`, `role=ACCOUNTANT`) → `200`, `TenantContext` holds `uuid1` inside chain, `SecurityContext` has `invoices:issue` and `ROLE_ACCOUNTANT`, and `TenantContext` is `null` after chain returns.
2. **Cross-user splicing:** APIM `sub=user-a` + workspace `sub=user-b` → `403` `ProblemDetail`, `TenantContext` stays `null`.
3. **Spoofed tenant headers/params:** Valid APIM `sub=user-a` + missing `X-Workspace-Token` + `X-Tenant-Id: evil` + `?tenant=evil` → `401`, `TenantContext` is `null`. Also valid both tokens (`uuid1`) + spoofed `X-Tenant-Id: evil` → inside chain `TenantContext.getTenantId()` is strictly `uuid1`.
4. **Tampered/expired/wrong-issuer tokens:** → `401` `ProblemDetail` (`Content-Type: application/problem+json`).
5. **ThreadLocal cleanup on exception:** Filter chain throws `RuntimeException` → `TenantContext.getTenantId()`, `TenantContext.getUserId()`, `MDC.get("correlationId")` are all `null` afterward.
6. **Identity-only route:** `POST /api/v1/tenants/register` with valid `X-JWT-Assertion` and no `X-Workspace-Token` → proceeds with `InvoxPrincipal.tenantId() == null`.
7. **Permit-all route:** `GET /actuator/health/readiness` with no headers → proceeds without `401`.
8. **`TenantIdentifierResolverImpl`:** returns UUID when set; throws `IllegalStateException` when unset.
9. **`CorrelationIdFilter`:** echoes valid `X-Correlation-Id`, replaces invalid/newline-injected header with a fresh UUID, clears MDC in `finally`.

- [ ] **Step 2: Run tests to verify failure**

Run: `Push-Location d:\dev\Invox\services; .\mvnw.cmd -pl invox-common-security test -Dtest=CorrelationIdFilterTest,DualTokenAuthFilterTest,TenantIdentifierResolverImplTest; Pop-Location`
Expected: FAIL.

- [ ] **Step 3: Implement the 4 classes**

Write RFC 7807 JSON directly with Jackson `ObjectMapper` inside `DualTokenAuthFilter` when rejecting `401`/`403` (including `instance` and `correlationId`).

- [ ] **Step 4: Run tests to verify pass**

Run: `Push-Location d:\dev\Invox\services; .\mvnw.cmd -pl invox-common-security test -Dtest=CorrelationIdFilterTest,DualTokenAuthFilterTest,TenantIdentifierResolverImplTest; Pop-Location`
Expected: PASS.

- [ ] **Step 5: Commit**

```powershell
git -C d:\dev\Invox add services/invox-common-security
git -C d:\dev\Invox commit -m "feat(security): add dual-token auth filter, correlation ID MDC, tenant resolver, and ProblemDetail advice"
```

---

### Task 7: Spring Boot Auto-Configuration Wiring & Integration Smoke Test

**Files:**
- Create: `services/invox-common-security/src/main/java/com/invox/security/InvoxSecurityAutoConfiguration.java`
- Create: `services/invox-common-security/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`
- Test: `services/invox-common-security/src/test/java/com/invox/security/InvoxSecurityAutoConfigurationTest.java`

**Interfaces:**
- Consumes: all classes from Tasks 4–6
- Produces: drop-in starter — any service adding `invox-common-security` + `invox.security.*` YAML automatically gets stateless `SecurityFilterChain`, `@EnableMethodSecurity`, `CorrelationIdFilter`, `DualTokenAuthFilter`, `TenantIdentifierResolverImpl` (`@ConditionalOnClass(CurrentTenantIdentifierResolver.class)`), and `GlobalProblemDetailAdvice`.

- [ ] **Step 1: Write failing `InvoxSecurityAutoConfigurationTest`**

Use `WebApplicationContextRunner` with:
- Case A: valid inline RSA PEM keys configured → context starts, `SecurityFilterChain`, `CorrelationIdFilter`, `DualTokenAuthFilter`, `GlobalProblemDetailAdvice` beans exist, and a `@PreAuthorize("hasAuthority('invoices:issue')")` test endpoint allows `ACCOUNTANT` and returns `403` for `VIEWER`.
- Case B: missing key config (no PEM, path, or JWKS URI) → context **fails to start** (fail-closed guardrail verified!).

- [ ] **Step 2: Run test to verify failure**

Run: `Push-Location d:\dev\Invox\services; .\mvnw.cmd -pl invox-common-security test -Dtest=InvoxSecurityAutoConfigurationTest; Pop-Location`
Expected: FAIL.

- [ ] **Step 3: Implement `InvoxSecurityAutoConfiguration` and `AutoConfiguration.imports`**

Configure stateless session policy, disable CSRF (stateless header tokens), disable formLogin/httpBasic, register `DualTokenAuthFilter` before `UsernamePasswordAuthenticationFilter`, configure JSON `401`/`403` entry points, register `@EnableMethodSecurity`.

- [ ] **Step 4: Run full starter build & tests**

Run: `Push-Location d:\dev\Invox\services; .\mvnw.cmd clean verify; Pop-Location`
Expected: `BUILD SUCCESS`, all tests pass.

- [ ] **Step 5: Commit & update `docs/roadmap.md`**

Mark Phase 0 & Phase 1 complete in `docs/roadmap.md` and commit:
```powershell
git -C d:\dev\Invox add services/invox-common-security docs/roadmap.md
git -C d:\dev\Invox commit -m "feat(security): auto-configure invox-common-security starter with fail-closed tests"
```

---

## Self-Review Check
- **Spec coverage:** Phase 0 (sync `main`, rescue `INVOX/`, scrub secrets, amend `AGENTS.md` §4, ADRs 005–010, rotation + `git filter-repo` runbook, troubleshooting log) + Phase 1 (Java 21/Boot 3.4.5 parent, `invox-common-security` with RS256 dual-token verification, RBAC permission matrix, `TenantContext` cleanup, Hibernate 6 `CurrentTenantIdentifierResolver`, `X-Correlation-Id`, RFC 7807 `ProblemDetail`) — 100% covered. Phases 2–5 get their own grounded plans sequentially after Plan 1 ships.
- **Type consistency:** `WorkspaceRole`, `InvoxPermission`, `InvoxPrincipal`, `TenantContext`, `InvoxSecurityProperties`, `RsaJwtVerifier`, `JwtVerificationException`, `DualTokenAuthFilter`, `CorrelationIdFilter`, `TenantIdentifierResolverImpl`, `GlobalProblemDetailAdvice`, `InvoxSecurityAutoConfiguration` match identically across every task.
- **Review Focus coverage:** All 5 failure modes have explicit assertions in Task 5/6/7.
- **Proportion:** Concise task definitions — signatures, exact assertions, verification commands, zero bloated code transcripts.
