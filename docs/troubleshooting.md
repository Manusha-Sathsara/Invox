# Troubleshooting Log

Real issues diagnosed during Invox consolidation and Phase 0 setup, along with root causes and fixes.

---

## 1. Asgardeo Free Tier Blocks B2B Sub-Organization APIs
- **Symptom:** Calling `POST https://api.asgardeo.io/t/{rootOrg}/api/server/v1/organizations` or `grant_type=organization_switch` fails / is gated on Asgardeo Free Tier.
- **Root Cause:** Asgardeo B2B organization management and sub-org M2M token switching require a paid / Enterprise-B2B subscription tier.
- **Fix / Decision:** Switched to **Option A (DB-Backed Multi-Tenancy)** on the Asgardeo Free Tier `invox` organization. Asgardeo handles user authentication (`openid`, `profile`, `email`) via OIDC PKCE; `tenant-service` manages workspaces, memberships, invitations, and RBAC in PostgreSQL and mints short-lived `X-Workspace-Token` JWTs (see [ADR-005](decisions.md#adr-005-db-backed-multi-tenancy-on-asgardeo-free-tier-option-a)).

## 2. `@asgardeo/react` `clientID` vs `clientId` Config Mismatch
- **Symptom:** `frontend/src/app/config/asgardeoConfig.ts` defines `clientID` and points default `baseUrl` at legacy `https://api.asgardeo.io/t/pixelaura`.
- **Root Cause:** `@asgardeo/react` `^0.25.7` uses `clientId` (camelCase) rather than legacy `clientID` from earlier SDK versions, and the org shifted from `pixelaura` to `invox`.
- **Fix:** Planned for Phase 3 — update config to use `clientId`, `baseUrl: https://api.asgardeo.io/t/invox`, exact `afterSignInUrl`/`afterSignOutUrl` (no trailing slashes, per ADR-001), and presentation scopes `["openid", "profile", "email"]`.

## 3. Java 25 / Spring Boot 4.1.x vs. Java 21 / Spring Boot 3.3.3 Split Across Services
- **Symptom:** `tenant-service` (`spring-boot-starter-parent` `4.1.0`, `java.version` `25`) and `customer-service` (`4.1.1`, `java.version` `25`) diverged from the rescued `invoice-service` (`3.3.3`, `java.version` `21`), `payment-service`, and `notification-pdf-service`.
- **Root Cause:** Services were scaffolded independently across branches and the unmerged `INVOX/` directory without a shared parent POM.
- **Fix:** Resolved in Phases 1–2 — introduced unified Maven parent `services/pom.xml` pinning **Java 21 LTS** and **Spring Boot `3.4.5`**, shared `invox-common-security`, and migrated all 6 services (`8081`–`8086`).

## 4. Local Port Collisions Across Microservices
- **Symptom:** `customer-service` (`application.yaml`) defaulted to `8085` (colliding with `payment-service`) and `product-service` (`application.yml`) defaulted to `8084` (colliding with `invoice-service`).
- **Fix:** Unified all 6 service ports in Task 3:
  - `tenant-service`: `8081`
  - `customer-service`: `8082`
  - `product-service`: `8083`
  - `invoice-service`: `8084`
  - `payment-service`: `8085`
  - `notification-pdf-service`: `8086`

## 5. Missing `apim-km-asgardeo` Dropin & Wildcard CORS in WSO2 APIM 4.7.0
- **Symptom:** Local WSO2 APIM 4.7.0 (`D:\dev\wso2am-4.7.0`) does not yet have the `apim-km-asgardeo` connector dropin installed, and `deployment.toml` uses wildcard `*` CORS.
- **Fix:** Planned for Phase 3 — configure Asgardeo JWKS / External Key Manager integration cleanly for APIM 4.7.0, restrict CORS to exact SPA origins (never `*`), and document the setup in `docs/setup-asgardeo-and-apim.md`.

## 6. `docker-compose.yml` References Deleted `authService`
- **Symptom:** Root `docker-compose.yml` attempts to build `./services/authService` on port `8083` with legacy `https://api.asgardeo.io/t/invox1/...` URIs.
- **Root Cause:** `authService` was superseded by `tenant-service` and WSO2 APIM, leaving the root compose file stale.
- **Fix:** Planned for Phase 5 — replace with `infra/docker/docker-compose.yml` orchestrating PostgreSQL, Mailpit, and all 6 services (`8081`–`8086`) with an optional WSO2 APIM profile.

## 7. Hardcoded Plaintext Secrets & Literal Password Fallbacks in Tracked Files
- **Symptom:** `reset-environment.ps1` embedded a plaintext Asgardeo M2M `clientSecret` (`pixelaura` org) and a local Postgres password; service `application.y*ml` files used literal `${DB_PASSWORD:...}` fallbacks; `tenant-service` Java code fell back to a hardcoded temporary admin password literal.
- **Fix:** Scrubbed all literal passwords/secrets from working-tree files in Task 3 and replaced them with required env vars (`${DB_PASSWORD}`) and explicit runtime checks. Because `Manusha-Sathsara/Invox` is public, follow the urgent `pixelaura` rotation and `git filter-repo` runbook in [security-and-multitenancy.md](security-and-multitenancy.md).

---

## Phase 2 Real-World Catches (Backend Microservices)

## 8. Spring Data JPA Eager `PersistenceProvider` Bootstrap Sentinel & Nil-UUID Guard
- **Symptom:** `customer-service` (the first service with a Hibernate 6 `@TenantId` entity) crashed at startup inside `JpaRepositoryFactory.<init>` with `IllegalStateException: TenantContext not set`.
- **Root Cause:** Spring Data JPA calls `PersistenceProvider.fromEntityManager(em)` during bean initialization (outside any HTTP request), opening a Hibernate `Session` and eagerly invoking `TenantIdentifierResolverImpl.resolveCurrentTenantIdentifier()`.
- **Fix:** `InvoxSecurityAutoConfiguration` instantiates `TenantIdentifierResolverImpl(false)` returning a non-root (`isRoot() == false`) sentinel `00000000-0000-0000-0000-000000000000` strictly until `ContextRefreshedEvent` calls `markReady()` (permanently fail-closed afterwards). In Phase 2 Task 8, `DualTokenAuthFilter.parseTenantId()` was hardened to reject nil UUID claims (`401`), backed by DB `CHECK (tenant_id <> '00000000-0000-0000-0000-000000000000')` constraints across `product`, `invoice`, `payment`, and `notification` schemas.

## 9. Hibernate 6 Eager `CurrentTenantIdentifierResolver` on Non-`@TenantId` Services
- **Symptom:** `tenant-service` and `notification-pdf-service` failed context startup with `IllegalStateException: TenantContext not set` even though none of their entities carry `@TenantId`.
- **Root Cause:** When `hibernate.tenant_identifier_resolver` is auto-configured on the `SessionFactory`, Hibernate 6 resolves a tenant identifier eagerly on session creation regardless of whether entities use `@TenantId`.
- **Fix:** Added `TenantServiceHibernateConfiguration` and `NotificationHibernateConfiguration`, each overriding `@Bean("invoxTenantIdentifierHibernatePropertiesCustomizer")` as a no-op bean. All tenant-scoped queries in both services enforce explicit non-null, non-nil `tenantId` parameters, while cross-tenant identity-only endpoints and background workers operate cleanly. `invox-common-security` stays strictly fail-closed for the other 4 `@TenantId` services.

## 10. HikariCP Cold-Start Connection Deadlock in `InvoiceSequenceService.isPostgres()`
- **Symptom:** Calling `jdbcTemplate.getDataSource().getConnection()` inside an open `@Transactional` invoice-issue flow risked exhausting small HikariCP pools (or deadlocking on single-connection cold starts).
- **Root Cause:** Bypassing Spring's `DataSourceUtils` checks out a **second** connection from the pool while the transaction already holds one.
- **Fix:** Rewrote `isPostgres()` (and reused the pattern in `DatabaseDialectDetector` in `notification-pdf-service`) to call `jdbcTemplate.execute((Connection conn) -> conn.getMetaData().getDatabaseProductName())`, reusing the active Spring-managed transactional connection.

## 11. `TIMESTAMPTZ` Microsecond Rounding Race in Immediate Queue Claims
- **Symptom:** `noisyNeighborBeyondScanWindowStillServesTenantB` intermittently missed a just-enqueued job during an immediate `claimNextBatch()` call.
- **Root Cause:** Java's `Instant.now()` has nanosecond precision while PostgreSQL and H2 `TIMESTAMP WITH TIME ZONE` columns store microseconds. Rounding `next_run_at` **up** by <1 µs made `next_run_at > claimNow`, hiding the row until the next poll cycle.
- **Fix:** Truncated `Instant.now()` via `.truncatedTo(ChronoUnit.MICROS)` in `PostgresPdfJobQueue`, `PostgresEmailOutboxQueue`, and `PdfJobService.retryDeadLetterJob`.

## 12. `pgjdbc` Untyped `NULL` Parameters in Optional JPQL Filters
- **Symptom:** Potential PostgreSQL runtime failure (`ERROR: could not determine data type of parameter` / `function lower(bytea) does not exist`) when optional nullable parameters are bound inside JPQL predicates like `WHERE (:active IS NULL OR c.active = :active) AND (:searchPattern IS NULL OR ...)` in `CustomerRepository`.
- **Root Cause:** H2 `MODE=PostgreSQL` accepts untyped `NULL` bind parameters leniently, whereas PostgreSQL's `pgjdbc` prepared statements require explicit parameter typing when a parameter appears only in `IS NULL` / `LOWER(...)` expressions.
- **Fix / Status:** `product-service`, `invoice-service`, and `payment-service` all use `JpaSpecificationExecutor` (emitting predicates only for non-null filters). `customer-service`'s `CustomerRepository.search(...)` is queued for live PostgreSQL smoke-testing in Phase 3 (converting to `JpaSpecificationExecutor` or explicit `CAST` if `pgjdbc` rejects null filters).

## 13. `H2 MODE=PostgreSQL` vs. PostgreSQL-Only SQL Paths (`SKIP LOCKED`, `ON CONFLICT`, `RETURNING`)
- **Symptom:** Offline Maven tests run on H2 `MODE=PostgreSQL` (Docker daemon unavailable in local sandboxes), which does not support every PostgreSQL concurrency clause identically (`FOR UPDATE SKIP LOCKED`, `ON CONFLICT DO NOTHING`, `UPDATE ... RETURNING`).
- **Fix:** Dialect-guarded PostgreSQL-native paths (`InvoiceSequenceService`, `PostgresPdfJobQueue`, `PostgresEmailOutboxQueue`) with H2 parity fallbacks (`Savepoint`-guarded `SELECT ... FOR UPDATE`, `REQUIRES_NEW` duplicate-key catch, and JVM `h2ClaimLock` held across transaction commit). Live PostgreSQL smoke verification of the native branches is tracked in Phase 3.

## 14. Spring Boot Mail Health Check `503 DOWN` Without Mailpit
- **Symptom:** `/actuator/health` returned `503 DOWN` on `tenant-service` and `notification-pdf-service` whenever local Mailpit (`localhost:1025`) was stopped.
- **Root Cause:** Spring Boot auto-enables `MailHealthIndicator` when `spring-boot-starter-mail` is on the classpath, probing SMTP on every health request.
- **Fix:** Set `management.health.mail.enabled: ${MAIL_HEALTH_ENABLED:false}` alongside `invox.mail.enabled: ${MAIL_ENABLED:false}` and Mailpit-safe defaults (`auth: false`, `starttls: false`) in both services and `.env.example`.

## 15. Zombie Worker Lease Overwrites & Expired PDF Artifact Metadata
- **Symptom:** (a) A stalled worker waking up after its lease expired could overwrite a reclaimed job's `READY`/`SENT`/retry state; (b) re-enqueueing a `READY` PDF job whose `pdf_artifacts` row had expired returned `200 OK` with stale metadata pointing to a missing binary.
- **Fix (commit `3e3f380`):** Added `locked_by = ?` fencing to `markReady`, `markSent`, `markFailedOrDeadLetter`, and `SELECT_ATTEMPTS_SQL` on both queues (returning `boolean` so workers log and exit on lost leases), and added `PdfJobQueue.resetReadyToPending(...)` triggered in `PdfJobService` whenever `pdfStoragePort.load(...)` returns empty.

## 16. WSO2 APIM `X-JWT-Assertion` Fails `SignedJWT.parse` (`encoding = "base64"`)
- **Symptom:** Microservices return `401` on valid gateway calls carrying `X-JWT-Assertion`.
- **Root Cause:** WSO2 APIM defaults `[apim.jwt].encoding` to standard `base64` (`+`, `/`, `=`), whereas RFC 7515 / Nimbus JOSE (`invox-common-security`) requires `base64url`.
- **Fix:** Set `encoding = "base64url"` under `[apim.jwt]` in `deployment.toml` (see `gateway/deployment.toml.template`).

## 17. Asgardeo SPA Access Token Rejected by APIM (`Opaque` vs `JWT`)
- **Symptom:** Browser login succeeds via Asgardeo, but WSO2 APIM rejects `Authorization: Bearer ...` with `401` when validating via JWKS.
- **Root Cause:** New SPAs in Asgardeo default to **Opaque** access tokens rather than self-contained **JWT** tokens.
- **Fix:** In Asgardeo Console → Applications → `React frontend` → **Protocol**, switch **Access Token Type** to **`JWT`**.

## 18. Browser CORS Preflight (`OPTIONS`) Fails on `X-Workspace-Token` / `Idempotency-Key`
- **Symptom:** Gateway calls work in `curl` but fail in browsers with CORS header errors.
- **Fix:** Lock `[apim.cors].allow_origins` to exact SPA origins (`["http://localhost:5173"]` locally) and list `"X-Workspace-Token"`, `"Idempotency-Key"`, `"X-Correlation-Id"`, and `"If-None-Match"` in `allow_headers`.
