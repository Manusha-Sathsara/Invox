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

## Phase 3: Asgardeo Free + WSO2 APIM 4.7.0 Integration (Complete ✅)
- [x] Fix `@asgardeo/react` `0.25.x` configuration (`clientId`, `afterSignInUrl`, `afterSignOutUrl`, `https://api.asgardeo.io/t/invox`, presentation scopes `openid`, `profile`, `email` only; removed `as any` shim and `pixelaura` default).
- [x] Create hardened `gateway/deployment.toml.template` (`encoding = "base64url"`, `APIMgtGatewayUrlSafeJWTGeneratorImpl`, locked CORS + `X-Workspace-Token`/`Idempotency-Key`/`X-Correlation-Id`/`If-None-Match`).
- [x] Author 8 OpenAPI 3.0 specs under `gateway/apis/` (`tenant`, `admin`, `customer`, `product`, `invoice`, `payment`, `invoice-pdf`, `notification`).
- [x] Add `scripts/export-apim-cert.ps1`, `scripts/generate-workspace-keys.ps1`, `scripts/publish-apim-apis.ps1`, `scripts/smoke-test-gateway.ps1` + `.gitignore` rules protecting `gateway/certs/`.
- [x] Author step-by-step [setup-asgardeo-and-apim.md](setup-asgardeo-and-apim.md) tailored to the `invox` org and WSO2 APIM 4.7.0.
- [x] Live verified end-to-end: Asgardeo `invox` SPA (`JWT` access tokens, `InvoxSuperAdmin` role + `invox:admin:read` / `invox:admin:manage` scopes, self-registration + Gmail SMTP) → WSO2 APIM 4.7.0 Out-of-Band Key Manager (`8` published APIs subscribed to `InvoxWebApp`) → all 6 Spring Boot services on live PostgreSQL 18.3 (`smoke-test-gateway.ps1` 8/8 PASS).

---

## Phase 4: Frontend Unslop Redesign, Super Admin Portal & Live Wiring (Complete ✅)
- Removed 83 unused Figma Make packages (`@mui/*`, `@emotion/*`, `react-slick`, `react-dnd`, etc.) and 48 unused `ui/` files; enabled strict `tsconfig.json` (`tsc --noEmit` exit `0`).
- Fixed real `@asgardeo/react` `0.25.x` prop bug (`scope` → `scopes` in `main.tsx`), added OAuth `state` CSRF validation, moved tokens strictly to `sessionStorage` with `BroadcastChannel('invox-auth-sync')` cross-tab sync, and shipped `frontend/vercel.json` (live on Vercel).
- Built Ivory Light (`#FAF8F4` / `#C84E06`) & Obsidian Dark (`#0B0B0C` / `#FF7300`) token system, ambient canvas + WebGL eclipse hero + 3D iMac mockup, custom SVG favicon, fluid collapsible `240px`/`80px` sidebar, `⌘K` command palette, typed `apiClient.ts` (dual-token + auto-refresh 5-min `X-Workspace-Token` + `Idempotency-Key` + `X-Correlation-Id` + RFC 7807 `ApiError`), and 2-step `/register` onboarding.
- Built 2-Layer WSO2 RBAC **Platform Super Admin Portal (`/admin`)** with strict operator isolation (`403 PLATFORM_OPERATOR_RESTRICTED`), unified single-button auto-elevation, workspace suspension/reactivation, and `PLATFORM_ONLY` audit visibility.
- Built authoritative **HTML + OpenPDF attachment invoice emailing** with unconditional `InvoiceSnapshot` verification, fault-tolerant `TenantReadClient` business-name resolution, dynamic status badges, and `useRef`-guarded manual resend.
- Documented in [design-system.md](design-system.md) and specs under `docs/superpowers/`.

---

## Phase 5: Docker, Kubernetes, CI/CD & Azure Ready (Complete ✅)
- [x] Replaced stale Java-25 single-module service Dockerfiles with one hardened multi-module Java 21 non-root `services/Dockerfile` (`UID 10001`, explicit `MANAGEMENT_ENDPOINT_HEALTH_PROBES_ENABLED=true`), unprivileged Nginx `frontend/Dockerfile` (`UID 101`, `/tmp` temp paths for `readOnlyRootFilesystem: true`), and hardened `gateway/Dockerfile` (`wso2/wso2am:4.7.0`, non-recursive `invox-entrypoint.sh`, dynamic OpenAPI URL rewriting in `bootstrap-apim.sh`, optional `WSO2_KEYSTORE_B64`).
- [x] Replaced legacy `authService` root Compose with `infra/docker/docker-compose.yml` (PostgreSQL 16 + 6-schema init SQL, Mailpit `:8025`, all 6 hardened services, optional `--profile frontend` & `--profile gateway`) plus root `docker-compose.yml` `include:` wrapper (`docker compose config` verified).
- [x] Authored `restricted` PodSecurity Kustomize manifests (`infra/k8s/base`, `overlays/local`, `overlays/prod`) with default-deny + SMTP/HTTPS/inter-service `NetworkPolicy`, least-privilege cert secret projections, HPA, PDB, and unreferenced `secret-template.yaml` preventing prod secret overwrites (`kubectl kustomize` verified).
- [x] Added GitHub Actions workflows (`.github/workflows/ci.yml`, `security.yml` with free Gitleaks CLI + Trivy + `npm audit`, `deploy-azure.yml` with GHA Buildx cache + GHCR + Azure OIDC) and `.github/dependabot.yml`.
- [x] Authored `$100` Azure Edu lifecycle scripts under `infra/azure/` (`setup-budget.ps1`, `deploy.ps1`, `warmup.ps1`, `hibernate.ps1`, `teardown.ps1`) with Postgres firewall cleanup, ACA Secret volume PEM mounts, `1.5 vCPU / 3.0 GiB` APIM sizing (`:8280` public, `:9443` private), full-stack internal warm-up, and 7-day Postgres auto-restart notice.
- [x] Overhauled root `README.md`, authored [local-development.md](local-development.md) & [azure-deployment-and-cost.md](azure-deployment-and-cost.md), and updated [architecture-overview.md](architecture-overview.md).
