# Phase 2: Domain Microservices, Full RBAC, Flyway & Async PDF Queue

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:subagent-driven-development` (balancing token usage with quality) to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Upgrade all 6 domain microservices (`tenant`, `customer`, `product`, `invoice`, `payment`, `notification-pdf`) onto the Java 21 / Spring Boot `3.4.5` multi-module parent and `invox-common-security`, enforce Hibernate 6 `@TenantId` + Flyway per-service schemas (`ddl-auto: validate`), implement full per-org RBAC user management with RS256 `X-Workspace-Token` minting & audit logging, add interview-grade concurrency controls (atomic numbering, `@Version`, idempotency keys), build the PostgreSQL `SKIP LOCKED` async PDF/email job queue with OpenPDF 2.0.3 line-item rendering, and publish `docs/scalability-and-concurrency.md`.

**Spec:** [2026-12-28-invox-modernization-design.md](file:///d:/dev/Invox/docs/superpowers/specs/2026-12-28-invox-modernization-design.md)  
**Master Plan:** [2026-12-28-invox-master-plan.md](file:///d:/dev/Invox/docs/superpowers/plans/2026-12-28-invox-master-plan.md)

## Global Constraints
- Java `21` LTS bytecode target (`<maven.compiler.release>21</maven.compiler.release>`), Spring Boot `3.4.5` (`invox-services-parent`), `./mvnw.cmd` wrapper.
- Every service depends on `com.invox:invox-common-security:1.0.0-SNAPSHOT`; **zero** legacy `multitenancy/`, `permitAll()`, `X-Tenant-Id`, `?tenant=`, or `"default-tenant"` fallbacks remain.
- `spring.jpa.hibernate.ddl-auto: validate` everywhere; Flyway `V1__init.sql` per schema (`tenant`, `customer`, `product`, `invoice`, `payment`, `notification`); `H2` `MODE=PostgreSQL` for offline `./mvnw.cmd clean verify` (Docker daemon is offline locally; Postgres-native SQL verified via env-compatible/dialect-guarded queries).
- Zero literal secrets/passwords/wildcard CORS (`*`) in any tracked file.
- Single fixed currency per workspace in v1 (locked once first invoice is issued).
- Ports: `tenant` `8081`, `customer` `8082`, `product` `8083`, `invoice` `8084`, `payment` `8085`, `notification-pdf` `8086`.
- `springdoc-openapi-starter-webmvc-ui` `2.8.6` on all 6 services (Swagger UI disabled outside `local-dev` profile).
- `perms` claim inside `X-Workspace-Token` is informational only; `invox-common-security` derives authorities strictly from verified `role`.
- Continuous docs updated in Task 8 (same branch/PR).

## Review Focus
1. **Cross-tenant JPA isolation actually enforced at SQL layer:** Without `HibernatePropertiesCustomizer` binding `TenantIdentifierResolverImpl`, Hibernate 6 ignores the standalone bean and skips `@TenantId` filtering. Must prove with real JPA `@TenantId` tests across Tenant A and Tenant B.
2. **Last-Owner invariant under concurrent demote/suspend/remove/leave:** Two Owners concurrently leaving or suspending each other must serialize on `SELECT ... FOR UPDATE` on the tenant row so at least 1 `ACTIVE` Owner always remains.
3. **Gap-free concurrent invoice numbering & idempotent payments:** Concurrent `POST /{id}/issue` must emit unique sequential numbers; concurrent duplicate `POST /api/v1/payments` with the same `Idempotency-Key` must apply once, and `invoice-service` `5xx`/timeout must NOT persist `status = APPLIED`.
4. **Noisy-neighbor fairness & token-free background PDF rendering:** Bulk PDF jobs from Tenant A must never starve Tenant B (`maxActivePerTenant = 2`), expired `PROCESSING` leases must recover, and `notification-pdf-service` must persist an invoice snapshot on the job row at enqueue time so background workers never depend on expired 10-min user tokens.
5. **Currency lock & RBAC escalation boundaries:** `ADMIN` cannot modify an `OWNER` or promote anyone to `OWNER`; `VIEWER` gets `403` on all mutating routes; workspace currency cannot change once an invoice has been issued (`409`).

## File & Module Sequence (8 Tasks)
- **Task 1:** `invox-common-security` Hibernate 6 `HibernatePropertiesCustomizer` + optional `expectedAudience` (`aud` claim) + `UserDetailsService` warning suppression + test cleanup.
- **Task 2:** `tenant-service` (`8081`) — Boot `3.4.5`, Flyway `tenant` schema, RS256 `WorkspaceTokenService` + `/.well-known/jwks.json`, full RBAC member lifecycle (`ACTIVE`/`SUSPENDED`/`REMOVED`), hashed expiring invitations (`INVITED`/`ACCEPTED`/`DECLINED`/`REVOKED`), `FOR UPDATE` last-Owner invariant + Ownership Transfer, `audit_logs`, currency lock, Mailpit-safe SMTP defaults, legacy Asgardeo/SCIM cleanup, tests.
- **Task 3:** `customer-service` (`8082`) — Boot `3.4.5`, Flyway `customer` schema, Hibernate 6 `@TenantId` + `@Version`, soft-archive, search/pagination, `@PreAuthorize`, real JPA cross-tenant isolation tests.
- **Task 4:** `product-service` (`8083`) — Boot `3.4.5`, Flyway `product` schema, Hibernate 6 `@TenantId` + `@Version`, SKU/tax rate, workspace currency inheritance, soft-archive, search/pagination, `@PreAuthorize`, real JPA cross-tenant isolation tests.
- **Task 5:** `invoice-service` (`8084`) — Boot `3.4.5`, Flyway `invoice` schema, atomic `tenant_invoice_sequences`, `@Version`, immutable customer/product snapshots, server-side `BigDecimal` math, `idempotency_keys`, lifecycle state machine (`DRAFT→SENT→PARTIAL→PAID/OVERDUE/VOID`), duplicate, analytics summary (`30d|6m|12m`, aging buckets, top customers), concurrency + isolation tests.
- **Task 6:** `payment-service` (`8085`) — Boot `3.4.5`, Flyway `payment` schema, `@TenantId`, `Idempotency-Key` dedupe, dual-token forwarding to `invoice-service`, `PENDING_SYNC` retryable state on transient `5xx`/timeout (fixes silent `log.warn` bug), `4xx` propagation, retry endpoint + scheduled sweeper, tests.
- **Task 7:** `notification-pdf-service` (`8086`) — Boot `3.4.5`, Flyway `notification` schema, remove `sample_invoice.pdf`, PostgreSQL `SKIP LOCKED` `PdfJobQueue` (with H2 dialect test fallback), `PdfStoragePort` (`DatabasePdfStorageAdapter`), snapshot-persisted job rows, bounded worker pool, noisy-neighbor cap (`maxActivePerTenant = 2`), lease timeout/recovery, exponential backoff + jitter + `DEAD_LETTER` + manual retry, `email_outbox` + Mailpit/SMTP sender, complete OpenPDF 2.0.3 renderer (with all line items!), `ETag` / `If-None-Match` `304`, concurrency/fairness/DLQ tests.
- **Task 8:** Wire all 6 modules into `services/pom.xml`, align `.env.example` & `reset-environment.ps1`, write `docs/scalability-and-concurrency.md`, update `docs/architecture-overview.md`, `docs/roadmap.md`, `docs/troubleshooting.md`, and run full `.\mvnw.cmd clean verify` across all 7 modules.
