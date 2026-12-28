# Project Invox - Modernization Roadmap & Phase Status

Invox follows a 6-phase consolidation, security-hardening, UI redesign, and cloud-readiness plan (see [2026-12-28-invox-modernization-design.md](superpowers/specs/2026-12-28-invox-modernization-design.md)).

## Phase 0: Sync, Secrets & Consolidation (Complete ✅)
- **Branch Consolidation & Rescue:** Rescued `invoice-service`, `payment-service`, `notification-pdf-service`, `invox.svg`, and archive PDFs from the untracked `INVOX/` folder into `services/`, `frontend/public/`, and `docs/archive/`, and removed duplicate folders.
- **Secret Scrubbing:** Removed plaintext Asgardeo `pixelaura` M2M credentials, literal DB password fallbacks, and hardcoded temporary admin password defaults from `reset-environment.ps1`, service `application.y*ml` files, and Java defaults; added root `.env.example`.
- **Port Unification:** Standardized local service ports (`8081`–`8086`).
- **Core Documentation & Governance:** Amended `AGENTS.md` §4 for Option A dual-token zero-trust, appended `ADR-005`–`ADR-010` in `docs/decisions.md`, added the `pixelaura` rotation & `git filter-repo` runbook in `docs/security-and-multitenancy.md`, and seeded `docs/troubleshooting.md`.

---

## Phase 1: Backend Foundation & Security Starter (Complete ✅)
- Create multi-module `services/pom.xml` targeting **Java 21 LTS** and **Spring Boot 3.4.x**.
- Build `services/invox-common-security`:
  - `WorkspaceRole`, `InvoxPermission`, `InvoxPrincipal`, `TenantContext`
  - Fail-closed `RsaJwtVerifier` (RS256 verification for `X-JWT-Assertion` and `X-Workspace-Token`)
  - `DualTokenAuthFilter`, `CorrelationIdFilter`, `TenantIdentifierResolverImpl`, `GlobalProblemDetailAdvice` & `OptimisticLockingProblemDetailAdvice` (`ProblemDetail`)
  - `InvoxSecurityAutoConfiguration` (`AutoConfiguration.imports`) verified with fail-closed startup and end-to-end MockMvc authorization tests

---

## Phase 2: Complete Domain Microservices & Tests (Complete ✅)
- All 7 Maven modules registered in `services/pom.xml` (`invox-common-security` + all 6 domain services `8081`–`8086`), Java 21 LTS, Spring Boot `3.4.5`, OpenAPI 3 (`springdoc-openapi` enabled in `local-dev` only), Actuator probes, and `ddl-auto: validate`.
- Dedicated per-service PostgreSQL schemas (`tenant`, `customer`, `product`, `invoice`, `payment`, `notification`) with Flyway `V1__init.sql` and non-nil `tenant_id` defense-in-depth (`DualTokenAuthFilter.parseTenantId()` + DB `CHECK` constraints).
- `tenant-service` (`8081`): Option A DB-backed workspaces, RS256 `X-Workspace-Token` minting & `/.well-known/jwks.json`, `SELECT ... FOR UPDATE` last-Owner invariant, TOCTOU-refreshed invitations, ownership transfer, currency lock, and `tenant.audit_logs`.
- `customer-service` (`8082`) & `product-service` (`8083`): Hibernate 6 `@TenantId`, `@Version`, soft archive/restore, escaped search / `JpaSpecificationExecutor` filtering, and unique per-tenant SKU.
- `invoice-service` (`8084`): atomic gap-free numbering (`ON CONFLICT DO NOTHING` + `UPDATE ... RETURNING`), server-side `BigDecimal` math, single-currency workspace guard, idempotent `record-payment`, best-effort post-commit currency-lock, and `30d`/`6m`/`12m` analytics.
- `payment-service` (`8085`): length-prefixed SHA-256 `Idempotency-Key` protection, `PENDING_SYNC` state machine with terminal `APPLIED`/`FAILED` guards, retryable `401`/`403`/`408`/`429`, and dual-token + correlation ID forwarding.
- `notification-pdf-service` (`8086`): PostgreSQL `SKIP LOCKED` `PdfJobQueue` & `EmailOutboxQueue`, snapshot decoupling, `maxPerTenant = 2` iterative fairness, `locked_by` worker fencing, expired-artifact `READY -> PENDING` recovery, `ChronoUnit.MICROS` truncation, backoff + jitter + DLQ, `ETag` `304`, full OpenPDF 2.0.3 renderer, `PdfStoragePort`, and Mailpit-safe SMTP defaults.
- Reconciled `.env.example`, updated `reset-environment.ps1` (6-schema truncate preserving `flyway_schema_history`, plus `-DropSchemas`), updated `docs/architecture-overview.md` & `docs/troubleshooting.md`, and added [scalability-and-concurrency.md](scalability-and-concurrency.md).
- Verified offline via `.\mvnw.cmd clean verify` across all 7 modules (unit, RBAC, cross-tenant isolation, and concurrency tests).

---

## Phase 3: Asgardeo Free + WSO2 APIM 4.7.0 Integration (Config & Guides Ready 🟡)
- [x] Fix `@asgardeo/react` `0.25.x` configuration (`clientId`, `afterSignInUrl`, `afterSignOutUrl`, `https://api.asgardeo.io/t/invox`, presentation scopes `openid`, `profile`, `email` only; removed `as any` shim and `pixelaura` default).
- [x] Create hardened `gateway/deployment.toml.template` (`encoding = "base64url"`, locked CORS + `X-Workspace-Token`/`Idempotency-Key`/`X-Correlation-Id`/`If-None-Match`, `[[apim.jwt.issuer]]` JWKS).
- [x] Author 6 OpenAPI 3.0 specs under `gateway/apis/` matching Phase 2 endpoints (with `/api/v1/invoice-pdf` separated from `/api/v1/invoices`).
- [x] Add `scripts/export-apim-cert.ps1`, `scripts/generate-workspace-keys.ps1`, `scripts/smoke-test-gateway.ps1` + `.gitignore` rules protecting `gateway/certs/`.
- [x] Author step-by-step [setup-asgardeo-and-apim.md](setup-asgardeo-and-apim.md) tailored to the `invox` org and `D:\dev\wso2am-4.7.0`.
- [ ] Manual live step: rotate legacy `pixelaura` M2M secret, switch `React frontend` Access Token Type → **`JWT`**, apply `deployment.toml`, run `smoke-test-gateway.ps1`, and smoke-test live PostgreSQL (`V1__init.sql` × 6, `customer-service` untyped-null search, `SKIP LOCKED`, `ON CONFLICT ... RETURNING`, `reset-environment.ps1`).

---

## Phase 4: Frontend Unslop Redesign & Live Wiring (Complete ✅)
- Removed 83 unused Figma Make packages (`@mui/*`, `@emotion/*`, `react-slick`, `react-dnd`, etc.) and 48 unused `ui/` files; CSS dropped `160.95 kB → 37.91 kB` (`7.56 kB` gzip); enabled strict `tsconfig.json` (`tsc --noEmit` exit `0`).
- Fixed real `@asgardeo/react` `0.25.x` prop bug (`scope` → `scopes` in `main.tsx`).
- Built Ivory Light (`#FAF8F4` / `#C84E06`) & Obsidian Dark (`#0B0B0C` / `#FF7300`) token system, `Plus Jakarta Sans` + `JetBrains Mono`, `motion/react` choreography (`cubic-bezier(0.22,1,0.36,1)`, `layoutId` indicators, `prefers-reduced-motion`), rescued `invox.svg` wordmark, and bespoke sculptural obsidian/amber hero visual (`/hero-visual.jpg`).
- Built collapsible `240px`/`80px` sidebar, `⌘K` command palette, typed `apiClient.ts` (dual-token + auto-refresh `X-Workspace-Token` + `Idempotency-Key` + `X-Correlation-Id` + RFC 7807 `ApiError`), and live-wired Landing, Login/Callback/Onboarding, Pending Invites, Dashboard, Invoices + Split-View Paper Editor + Async PDF Polling, Customers, Products, and 5-tab Settings (Workspace, Team & Full RBAC Lifecycle + Ownership Transfer, Audit Log, PDF DLQ & Email Log, Appearance).
- Documented in [design-system.md](design-system.md). Verified `tsc --noEmit`, chunked `vite build`, and visual browser QA (0 console/network errors).

---

## Phase 5: Docker, Kubernetes, CI/CD & Azure Ready (Pending ⏳)
- Author non-root multi-stage Dockerfiles, local `infra/docker/docker-compose.yml` (Postgres, Mailpit, 6 services, optional APIM profile), and immutable APIM 4.7.0 gateway image.
- Author Kustomize manifests (`infra/k8s/base` + `local` & `prod` overlays) validated with `kubectl kustomize` and `kubeconform`.
- Add GitHub Actions workflows (`ci.yml`, `security.yml` with Gitleaks & Trivy, `deploy-azure.yml` via OIDC).
- Provide `infra/azure/` deployment, budget alert ($20/$50/$80), `hibernate.ps1`, `warmup.ps1`, and `teardown.ps1` scripts for $100 Edu credit protection, plus final documentation & end-to-end verification.
