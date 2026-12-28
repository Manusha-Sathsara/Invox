# Invox Modernization Master Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:subagent-driven-development` (recommended) or `superpowers:executing-plans` to implement each subsystem plan task-by-task. Each phase plan lives as its own file under `docs/superpowers/plans/` and delivers working, testable software on its own.

**Goal:** Transform Invox into a consolidated, zero-trust, production- & interview-ready multi-tenant B2B invoicing SaaS powered by Asgardeo Free Tier + WSO2 APIM 4.7.0, with an ivory/obsidian/amber UI, low-cost Azure Container Apps deployment ($100 Edu credit), local K8s/Kustomize manifests, CI/CD, and continuous documentation.

**Spec:** [2026-12-28-invox-modernization-design.md](file:///d:/dev/Invox/docs/superpowers/specs/2026-12-28-invox-modernization-design.md)

## Global Constraints
- **Identity:** Asgardeo Free Tier org `invox` (`22172b67-301b-46c1-9e10-4f3cf63e79b5`, base URL `https://api.asgardeo.io/t/invox`, SPA client ID `ngkzdr_MqLyTWSyjV6kh4xyB29wa`). Presentation scopes only (`openid`, `profile`, `email`) in React SPA.
- **Zero-trust Dual-Token:** APIM `X-JWT-Assertion` (identity) + `tenant-service` RS256 `X-Workspace-Token` (10–15 min TTL, `sub`, `tenant_id`, `role`, optional/informational `perms`, `membership_ver`). `invox-common-security` always derives granted authorities strictly from the verified `role`. Downstream services assert `workspaceToken.sub.equals(apimAssertion.sub)` offline, ignore/reject client-supplied `X-Tenant-Id` / `?tenant=` / body `tenantId`, and call `TenantContext.clear()` in `finally`.
- **Backend Platform:** Java `21` LTS target (built locally with JDK 23 via `--release 21` / `<maven.compiler.release>21</maven.compiler.release>`), Spring Boot `3.4.5` (pinned parent), `./mvnw` wrapper (no global `mvn`).
- **Database:** Clean-slate PostgreSQL `invox_db` with per-service schemas (`tenant`, `customer`, `product`, `invoice`, `payment`, `notification`), Hibernate 6 `@TenantId` (`UUID tenant_id NOT NULL`), `ddl-auto: validate`, Flyway `V1__init.sql` per schema, single fixed currency per workspace in v1.
- **Ports:** SPA `5173`, APIM Gateway `8243`/`8280`, APIM Portals `9443`, Postgres `5432`, `tenant` `8081`, `customer` `8082`, `product` `8083`, `invoice` `8084`, `payment` `8085`, `notification-pdf` `8086`.
- **Secrets & Repo Hygiene:** `Manusha-Sathsara/Invox` is **`PUBLIC`**. Zero literal passwords/secrets/wildcard CORS (`*`) in tracked files. Regular chronological commits on focused branches (no fabricated backdating).
- **UI & Copy:** Ivory light (`#F7F5F0` / `#C84E06`), Obsidian dark (`#0B0B0C` / `#FF7300`), collapsible `240px`/`80px` sidebar, `lucide-react` 16/18px `1.5` stroke, `tabular-nums`, sentence case, zero gradients/orbs/hype copy/greetings/exclamation marks/static mock arrays.
- **Azure Budget:** $100 Edu credit (~1 mo demo). Single RG `rg-invox-demo`, GHCR (`$0`), Static Web Apps (Free), Postgres `B1ms`, ACA Consumption (`minReplicas: 0`), immutable pre-seeded `wso2/wso2am:4.7.0` Gateway (2–3 GiB RAM, portals not exposed publicly).
- **Docs Throughout:** Update relevant `/docs/*` file in the same commit as every milestone.

## Subsystem Plan Sequence
1. **Plan 1 (ready):** [2026-12-28-phase-0-1-foundation-and-security.md](file:///d:/dev/Invox/docs/superpowers/plans/2026-12-28-phase-0-1-foundation-and-security.md) — Sync with `main`, rescue `INVOX/` assets, delete duplicate `INVOX/`, scrub secrets from tracked files, amend `AGENTS.md` §4, create multi-module Maven parent (`services/pom.xml`) + `invox-common-security` dual-token starter + initial ADRs/security runbooks.
2. **Plan 2 (drafted after Plan 1 passes):** Phase 2 — Domain Microservices (`tenant-service` absorbing `user-service` with full RBAC lifecycle + ownership transfer + audit log + `X-Workspace-Token` minting; `customer`; `product`; `invoice` with `@Version` + atomic numbering + snapshots + analytics; `payment` with idempotency; `notification-pdf` with PostgreSQL `SKIP LOCKED` PDF/email job queue, noisy-neighbor cap, lease recovery, DLQ, OpenPDF 2.0.3) + OpenAPI 3 + concurrency & cross-tenant tests.
3. **Plan 3 (drafted after Plan 2 passes):** Phase 3 — Asgardeo Free (`invox`) + WSO2 APIM 4.7.0 integration (CORS lock-down, JWKS/Key Manager config, OpenAPI import, end-to-end token → `X-JWT-Assertion` → `X-Workspace-Token` smoke verification, `docs/setup-asgardeo-and-apim.md`).
4. **Plan 4 (drafted after Plan 3 passes):** Phase 4 — Frontend Unslop Redesign (prune bloat deps, Ivory/Obsidian/Amber tokens + `invox.svg`, `240px`/`80px` sidebar, `⌘K` palette, live API client, Landing, Auth/Onboarding/Pending Invites, Dashboard, Invoices + Editor + async PDF job polling, Customers, Products, Settings/Team/Audit Log, visual screenshots).
5. **Plan 5 (drafted after Plan 4 passes):** Phase 5 — Dockerfiles + Compose (`mailpit` + optional APIM), Kustomize K8s (`base`, `local`, `prod`) + `kubeconform`, GitHub Actions (`ci.yml`, `security.yml`, `deploy-azure.yml`), Azure scripts (`deploy`, `hibernate`, `warmup`, `teardown`), final `docs/scalability-and-concurrency.md`, `docs/azure-deployment-and-cost.md`, `README.md`.

## Cross-Phase Interface Contracts
- `invox-common-security` produces: `InvoxSecurityAutoConfiguration`, `DualTokenAuthFilter`, `TenantContext`, `InvoxPrincipal`, `InvoxPermission`, `WorkspaceRole`, `RsaJwtVerifier`, `TenantIdentifierResolverImpl`, `GlobalProblemDetailAdvice`, `CorrelationIdFilter`.
- HTTP Headers:
  - `Authorization: Bearer <asgardeo-access-token>` (client → APIM)
  - `X-JWT-Assertion: <apim-rs256-jwt>` (APIM → microservices; carries `sub`, `email`)
  - `X-Workspace-Token: <tenant-service-rs256-jwt>` (client → APIM → microservices; carries `iss=invox-tenant-service`, `sub`, `tenant_id`, `role`, optional/informational `perms` [`role` is authoritative], `membership_ver`, `exp`)
  - `X-Correlation-Id: <uuid>` (generated if absent, echoed on response + MDC)
  - `Idempotency-Key: <string>` (on payment recording & invoice creation/PDF triggers)
