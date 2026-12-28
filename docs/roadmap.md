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

## Phase 2: Complete Domain Microservices & Tests (Next 🔜)
- Configure dedicated per-service PostgreSQL schemas (`tenant`, `customer`, `product`, `invoice`, `payment`, `notification`) with Flyway `V1__init.sql` (`ddl-auto: validate`).
- Merge `user-service` into `tenant-service` (`8081`) with Option A DB-backed workspaces, `X-Workspace-Token` minting, invitations, RBAC lifecycle, ownership transfer, and `tenant.audit_logs`.
- Upgrade and wire `customer-service` (`8082`), `product-service` (`8083`), `invoice-service` (`8084`), `payment-service` (`8085`), and `notification-pdf-service` (`8086`) with `@TenantId`, `@Version`, atomic gap-free invoice numbering, `Idempotency-Key` protection, and PostgreSQL `SKIP LOCKED` OpenPDF + SMTP outbox queues.
- Generate OpenAPI 3 specs (`springdoc-openapi`) and write unit + cross-tenant isolation & concurrency tests.

---

## Phase 3: Asgardeo Free + WSO2 APIM 4.7.0 Integration (Pending ⏳)
- Fix `@asgardeo/react` configuration (`clientId` prop, `https://api.asgardeo.io/t/invox`, presentation scopes `openid`, `profile`, `email`).
- Lock down WSO2 APIM 4.7.0 `deployment.toml` CORS (exact SPA origins, no `*`), configure Asgardeo JWKS/Key Manager integration, and publish Invox OpenAPI definitions.
- Verify live end-to-end OIDC PKCE → WSO2 APIM `X-JWT-Assertion` → `X-Workspace-Token` → downstream multi-tenant isolation.

---

## Phase 4: Frontend Unslop Redesign & Live Wiring (Pending ⏳)
- Remove unused UI bloat (`@mui/*`, `@emotion/*`, `react-slick`, `react-dnd`, etc.) and enforce `tsconfig.json` strict checking.
- Implement the Ivory Light (`#F7F5F0`) / Obsidian Dark (`#0B0B0C`) + Amber (`#C84E06` / `#FF7300`) token system, collapsible `240px`/`80px` sidebar, `⌘K` command palette, and `invox.svg` mark.
- Redesign Landing, Onboarding, Dashboard, Invoices + Split-View Editor, Customers, Products, and Settings (Team & Roles, Audit Log, Appearance), removing all mock arrays and wiring 100% to live APIs.

---

## Phase 5: Docker, Kubernetes, CI/CD & Azure Ready (Pending ⏳)
- Author non-root multi-stage Dockerfiles, local `infra/docker/docker-compose.yml` (Postgres, Mailpit, 6 services, optional APIM profile), and immutable APIM 4.7.0 gateway image.
- Author Kustomize manifests (`infra/k8s/base` + `local` & `prod` overlays) validated with `kubectl kustomize` and `kubeconform`.
- Add GitHub Actions workflows (`ci.yml`, `security.yml` with Gitleaks & Trivy, `deploy-azure.yml` via OIDC).
- Provide `infra/azure/` deployment, budget alert ($20/$50/$80), `hibernate.ps1`, `warmup.ps1`, and `teardown.ps1` scripts for $100 Edu credit protection, plus final documentation & end-to-end verification.
