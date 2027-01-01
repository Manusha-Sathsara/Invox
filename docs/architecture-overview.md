# Invox Architectural Specification & System Overview

## 1. Executive Summary
Invox is a multi-tenant B2B Invoicing SaaS platform engineered with **Option A dual-token zero-trust security**, DB-backed workspace RBAC (Asgardeo Free Tier compatible — no paid B2B sub-organizations or SCIM M2M secrets), strict per-service PostgreSQL schema isolation, and production-grade concurrency controls (see [scalability-and-concurrency.md](scalability-and-concurrency.md)).

## 2. High-Level Architecture Topology (Option A — Dual-Token Zero-Trust)
- **Presentation Tier:** React Single Page Application (Vite + Tailwind CSS + TypeScript) using `@asgardeo/react` OIDC PKCE with presentation scopes only (`openid`, `profile`, `email`).
- **Identity Provider (IDP):** Asgardeo by WSO2 (Free Tier, org `invox`) authenticating users only. No SCIM 2.0 or M2M organization credentials are used.
- **API Gateway & Ingress Tier:** WSO2 API Manager 4.7.0 validating Asgardeo Bearer tokens against Asgardeo JWKS, enforcing rate limits and strict CORS, and emitting an RSA-signed `X-JWT-Assertion` (`sub`, `email`).
- **Shared Security Starter (`invox-common-security`):** Verifies **both** `X-JWT-Assertion` and `X-Workspace-Token` offline via RS256 public keys/JWKS, asserts `workspaceToken.sub.equals(apimAssertion.sub)`, rejects missing/non-canonical/nil (`00000000-0000-0000-0000-000000000000`) `tenant_id` claims (`401`/`403` RFC 7807 `ProblemDetail`), ignores client-supplied `X-Tenant-Id` / `?tenant=` / body `tenantId`, derives granted authorities strictly from `WorkspaceRole` (ignoring token `perms`), propagates `X-Correlation-Id`, clears `TenantContext` and `SecurityContextHolder` in `finally`, and supplies a fail-closed Hibernate 6 `CurrentTenantIdentifierResolver` (`TenantIdentifierResolverImpl`).
- **Microservices Tier (Java 21 LTS, Spring Boot `3.4.5`, unified `services/pom.xml`):** Six domain services running behind WSO2 APIM with OpenAPI 3 (`springdoc-openapi`, enabled only in `local-dev` profile), Actuator liveness/readiness probes, `open-in-view: false`, and Flyway-managed schemas (`ddl-auto: validate`).
- **Persistence Tier:** PostgreSQL with **6 dedicated per-service schemas** (`tenant`, `customer`, `product`, `invoice`, `payment`, `notification`), independent `flyway_schema_history` tables, Hibernate 6 `@TenantId` (`UUID tenant_id NOT NULL`) on tenant-scoped domain services, and explicit non-nil `tenantId` guards + `CHECK` constraints on cross-tenant control-plane/worker services.

```text
[React SPA]
     │  OIDC / PKCE Bearer Token (openid, profile, email)
     ▼
[WSO2 API Manager 4.7.0]
     │  Validates token via Asgardeo JWKS, enforces CORS & rate limits
     │  Emits RSA-signed X-JWT-Assertion (sub, email)
     ▼
┌────────────────────────────────────────────────────────────────────────────┐
│ 1. Auth & Workspace Context                                                │
│    SPA ──► tenant-service (8081) [schema: tenant]                          │
│            - Identity-only routes mint 10-min RS256 X-Workspace-Token      │
│            - Publishes public key at GET /.well-known/jwks.json            │
│                                                                            │
│ 2. Domain Requests (Dual-Token: X-JWT-Assertion + X-Workspace-Token)       │
│    ├── customer-service         (8082) [schema: customer, @TenantId]       │
│    ├── product-service          (8083) [schema: product, @TenantId]        │
│    ├── invoice-service          (8084) [schema: invoice, @TenantId]        │
│    ├── payment-service          (8085) [schema: payment, @TenantId]        │
│    └── notification-pdf-service (8086) [schema: notification, workers]     │
└────────────────────────────────────────────────────────────────────────────┘
     │
     ▼
[PostgreSQL 16+] (6 isolated schemas + Flyway migrations + ddl-auto: validate)
```

## 3. Microservice Inventory & Responsibilities

| Service | Port | Schema | Multi-Tenancy Mode | Key Tables | Primary Responsibilities |
|---|---:|---|---|---|---|
| `invox-common-security` | lib | — | Starter | — | Offline dual-token RS256 verification, `DualTokenAuthFilter`, `CorrelationIdFilter`, `WorkspaceRole` / `InvoxPermission`, `TenantContext`, fail-closed `TenantIdentifierResolverImpl`, RFC 7807 `ProblemDetail` advices |
| `tenant-service` | `8081` | `tenant` | Explicit `tenantId` (no `@TenantId` — serves cross-tenant identity-only & `/admin` routes; no-op Hibernate customizer override) | `tenants`, `memberships`, `invitations`, `audit_logs` | Workspace CRUD, `X-Workspace-Token` RS256 minting (`300s` TTL), `/.well-known/jwks.json`, RBAC member lifecycle, `FOR UPDATE` last-Owner guard, ownership transfer, hashed-token invitations + SMTP mail, currency lock, immutable audit logs (`WORKSPACE_VISIBLE` / `PLATFORM_ONLY`), 2-layer Platform Super Admin APIs + strict operator isolation |
| `customer-service` | `8082` | `customer` | Hibernate 6 `@TenantId` | `customers` | Customer directory, soft archive/restore, escaped search & pagination, `@Version` optimistic locking |
| `product-service` | `8083` | `product` | Hibernate 6 `@TenantId` | `products` | Product/service catalog, per-tenant unique SKU, `unit_price`/`tax_rate` `CHECK` constraints, `JpaSpecificationExecutor` filtering, soft archive/restore, `@Version` |
| `invoice-service` | `8084` | `invoice` | Hibernate 6 `@TenantId` | `tenant_invoice_sequences`, `invoices`, `invoice_items`, `idempotency_keys` | Draft/Sent/Partial/Paid/Overdue/Void lifecycle, server-side `BigDecimal` totals, immutable snapshots, atomic gap-free numbering, single-currency workspace guard, idempotent `record-payment`, `30d`/`6m`/`12m` analytics summary |
| `payment-service` | `8085` | `payment` | Hibernate 6 `@TenantId` | `payments` | Idempotent payment capture (`Idempotency-Key` + SHA-256 hash), `PENDING_SYNC` retry state machine with terminal `APPLIED`/`FAILED` guards, filtered pagination |
| `notification-pdf-service` | `8086` | `notification` | Explicit `tenantId` on user routes (no `@TenantId` — cross-tenant queue workers; no-op Hibernate customizer override) | `pdf_jobs`, `pdf_artifacts`, `email_outbox` | Durable `SKIP LOCKED` PDF & email queues (`PdfJobQueue`, `EmailOutboxQueue`), OpenPDF 2.0.3 corporate invoice renderer, `PdfStoragePort` (`BYTEA` default), `locked_by` fencing, expired-artifact recovery, backoff + jitter + DLQ, `ETag` `304`, Mailpit-safe SMTP outbox |

## 4. Cross-Service HTTP Flows
Every internal HTTP call uses `RestClient` with explicit connect/read timeouts and forwards **`X-JWT-Assertion`**, **`X-Workspace-Token`**, and **`X-Correlation-Id`** — never `X-Tenant-Id`.

1. **`invoice-service` → `tenant-service`** (`POST /api/v1/tenants/current/currency-lock`):
   - Triggered **best-effort post-commit** when issuing an invoice (`1500ms` connect / `2000ms` read timeout). Downstream failure logs a `WARN` and never rolls back the issued invoice.
2. **`payment-service` → `invoice-service`** (`POST /api/v1/invoices/{invoiceId}/record-payment`):
   - Forwards `Idempotency-Key` alongside dual tokens and correlation ID (`3000ms` connect / `5000ms` read timeout). Executed **outside** DB transactions.
   - Maps `2xx` → `APPLIED`, fresh non-retryable `4xx` → propagated `ProblemDetail` (no row saved), `408`/`429`/`5xx`/network → `PENDING_SYNC` (`202 Accepted`), retry `401`/`403` → remains `PENDING_SYNC`, retry other `4xx` → `FAILED`.
3. **`notification-pdf-service` → `invoice-service` & `tenant-service`** (`GET /api/v1/invoices/{invoiceId}` and `GET /api/v1/tenants/current`):
   - Called synchronously during `POST /api/v1/invoices/{invoiceId}/pdf/jobs` and `POST /api/v1/notifications/emails/invoice-issued` (`3000ms`/`5000ms` timeouts for invoice; `1000ms`/`2000ms` fail-soft timeouts for tenant display name). Validates that the returned `tenantId` matches `TenantContext.getTenantId()` (failing closed on mismatch), enforces strict recipient lock against the authoritative invoice customer email, and snapshots the invoice into `notification.pdf_jobs` / `notification.email_outbox` so background workers never depend on expiring user JWTs.

## 5. Async Queues & Swappable Ports (`notification-pdf-service`)
- **`PdfJobQueue` (`PostgresPdfJobQueue`) & `EmailOutboxQueue` (`PostgresEmailOutboxQueue`):** PostgreSQL `FOR UPDATE SKIP LOCKED` job queues with idempotent enqueue, `maxPerTenant = 2` iterative noisy-neighbor exclusion, `locked_by` worker fencing, lease expiration recovery, `ChronoUnit.MICROS` timestamp truncation, exponential backoff + jitter, and `DEAD_LETTER` retry endpoints.
- **`PdfStoragePort` (`DatabasePdfStorageAdapter`):** Stores rendered PDFs in `notification.pdf_artifacts` (`BYTEA`) with SHA-256 `etag` and configurable TTL (`invox.pdf.artifact-ttl-hours: 24`). Re-enqueueing a `READY` job whose artifact is missing/expired resets it to `PENDING`. Designed to swap cleanly to Azure Blob Storage SAS URLs at scale.
- **Email Delivery (`notification.email_outbox`):** Mailpit-safe defaults (`localhost:1025`, `MAIL_ENABLED=false`, `MAIL_HEALTH_ENABLED=false`, no auth/STARTTLS) with Gmail STARTTLS production support, table-based Obsidian/Ivory/Amber HTML invoice rendering, dynamic status badges (`SENT`, `PARTIAL`, `OVERDUE`, `PAID`), sanitized OpenPDF attachment rendering, and CRLF header stripping.

## 6. Container, Kubernetes & Azure Deployment Topology (Phase 5)
- **Containers:** One multi-module non-root Java 21 `services/Dockerfile` (`UID 10001`, `MANAGEMENT_ENDPOINT_HEALTH_PROBES_ENABLED=true`, read-only rootfs ready), unprivileged Nginx `frontend/Dockerfile` (`UID 101`, `/tmp` temp paths), and `gateway/Dockerfile` (`wso2/wso2am:4.7.0`, non-recursive `invox-entrypoint.sh`, dynamic OpenAPI backend URL rewriting in `bootstrap-apim.sh`).
- **Local Orchestration:** `infra/docker/docker-compose.yml` (PostgreSQL 16 + 6 schemas, Mailpit `:8025`, 6 services, optional `frontend` and `gateway` profiles) and `infra/k8s/overlays/local` (`restricted` PodSecurity + default-deny `NetworkPolicy`).
- **Cloud Production (`$100` Azure Edu Budget):** Vercel Free SPA (`https://invox-orpin.vercel.app`) → Azure Container Apps `ca-wso2-apim` (`1.5 vCPU / 3.0 GiB`, `minReplicas: 0`, public port `8280` behind ACA TLS, `:9443` private) → 6 internal scale-to-zero backend Container Apps (PEM certs mounted via ACA Secret volumes at `/run/secrets/certs/`) → Azure PostgreSQL Flexible Server (`Standard_B1ms`, TLS `sslmode=require`, stoppable via `hibernate.ps1`).

## 7. Related Documentation
- [local-development.md](local-development.md) — Native, Docker Compose, and local Kubernetes setup.
- [azure-deployment-and-cost.md](azure-deployment-and-cost.md) — `$100` Edu cost breakdown, OIDC CI/CD, hibernate/warmup/teardown.
- [scalability-and-concurrency.md](scalability-and-concurrency.md) — Concurrency invariants, broker trade-off matrix, capacity triggers, and interview pitch.
- [security-and-multitenancy.md](security-and-multitenancy.md) — Zero-trust guardrails and secret-rotation runbook.
- [decisions.md](decisions.md) — Architectural Decision Records (`ADR-001`–`ADR-010`).
- [roadmap.md](roadmap.md) — Modernization phase tracker.
- [troubleshooting.md](troubleshooting.md) — Real engineering issues diagnosed and resolved.
