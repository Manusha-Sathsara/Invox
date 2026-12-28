# Invox Modernization & Production Readiness Design

**Date:** 2026-12-28  
**Status:** Updated post-builder-review (pending final user approval)  
**Target Branch:** `main` (via focused short-lived feature branches & PRs; current checkout `feat/22-auth-flow-and-user-management` is behind `main` and will be synced before implementation)

---

## 1. Intent & Why

Invox is a multi-tenant B2B invoicing SaaS platform powered by **Asgardeo by WSO2**, **WSO2 API Manager (APIM) 4.7.0**, **Spring Boot microservices**, **PostgreSQL**, and a **React + Vite + Tailwind** SPA.

Today the repository is fragmented and broken:
- Active code is split across `main` (`tenant`, `user`, `customer`, `product`), an older local branch (`feat/22-auth-flow-and-user-management`), and an untracked nested folder `INVOX/` (~110 MB) holding older duplicates plus 3 unmerged services (`invoice`, `payment`, `notification-pdf`), `invox.svg`, and PDFs.
- Asgardeo B2B sub-organization APIs (`POST /api/server/v1/organizations`) require a **paid / Enterprise-B2B subscription**, breaking onboarding on the free tier.
- Security guardrails in `AGENTS.md` are violated: `reset-environment.ps1` leaks plaintext secrets in git, `tenant-service`/`customer-service`/`product-service` trust spoofable `X-Tenant-Id` headers (and `?tenant=` query params), none verify `X-JWT-Assertion` signatures, and Hibernate `@TenantId` is unused anywhere.
- Backend versions drift between Java 25 / Spring Boot 4.1.x and Java 21 / Spring Boot 3.3.3, ports collide across branches/folders, `docker-compose.yml` still points to a deleted `authService`, and all services run `ddl-auto: update`.
- Frontend UI shows heavy AI-slop styling (purple/indigo gradients, blur orbs, bloated unused deps including MUI/Emotion/`react-slick`/`react-dnd`, placeholder copy, and static mock arrays).

**Goal:** Consolidate, secure, modernize, redesign, containerize, and document Invox into a cohesive, beginner-maintainable, production-grade SaaS invoicing platform running reliably on **Asgardeo Free Tier + WSO2 APIM 4.7.0**, deployable cheaply to **Azure ($100 Edu credit, ~1 month demo with auto-sleep)**, with portable **Kubernetes (Kustomize)** manifests and **GitHub Actions CI/CD**.

---

## 2. Goals, Non-Goals & Anti-Goals

### Goals
1. **Single clean monorepo** integrating `customer`, `product`, `tenant` (absorbing `user-service`), `invoice`, `payment`, and `notification-pdf` with consistent Maven parent POM, unified ports (`8081–8086`), and `invox.svg` brand asset.
2. **Working zero-trust auth on Asgardeo Free Tier + WSO2 APIM 4.7.0:** OIDC PKCE in the React SPA (presentation scopes only), Asgardeo JWKS validation + CORS + rate limits in WSO2 APIM, RSA-signed `X-JWT-Assertion` verified by every microservice via a shared starter module.
3. **True multi-tenant data isolation:** Active tenant membership resolved strictly server-side from verified user identity (never trusting client-supplied `tenantId` headers/query/body), `TenantContext` populated in `try` and cleared in `finally`, Hibernate 6 `@TenantId` column discriminator, and Flyway schema migrations.
4. **Fluid, non-slop UI (Light & Dark):** WSO2-inspired **ivory light / obsidian dark + amber** interface following the 5-line Unslop Direction and the 4 user-provided reference screenshots, slimmed dependencies, collapsible `240px`/`80px` sidebar, live charts, full API wiring, and minimal, purposeful copy.
5. **Value-adding invoicing UX:** Complete end-to-end flow (workspace onboarding → team invite/RBAC → customer & product management → invoice creation/editing/issuing/PDF export/payment recording → live cashflow dashboard, overdue alerts, aging breakdown, `⌘K` command palette, inline validation, empty/loading/error states).
6. **Low-cost Azure deployment & portable K8s:** Dockerfiles + Compose for local dev, **Azure Container Apps (scale-to-zero)** + **Azure Static Web Apps (Free)** + **PostgreSQL Flexible Server** (single `rg-invox-demo` resource group with budget alerts and one-command teardown), plus validated **Kustomize Kubernetes manifests** runnable locally on KinD/Docker Desktop for $0.
7. **CI/CD & Security Hardening:** GitHub Actions pipelines for build/test, static/secret/container scanning, K8s manifest validation, and Azure deployment; secret rotation runbook; CORS/header/rate-limit hardening; Actuator health probes and structured logging with correlation IDs.
8. **Continuous documentation:** Maintain `/docs` at every milestone (architecture, ADRs, security/multi-tenancy, Asgardeo Free + WSO2 APIM 4.7.0 step-by-step setup, Azure cost/teardown guide, API specs, troubleshooting log, and plain-language explanations for a learning developer).

### Non-Goals
- Real credit-card processing / PCI-compliant live payment gateway integration (payments are recorded manually with receipt reference, method, date, and partial/full balance tracking; webhook-ready abstraction documented as a future ADR).
- Automated multi-level Asgardeo B2B sub-organizations (excluded by free-tier constraint).
- Paid Azure services (AKS, Azure API Management Enterprise, Application Gateway WAF, Azure Front Door, paid monitoring suites).
- Fabricated or backdated git commits (use regular chronological commits on focused feature branches matching `AGENTS.md`).

### Anti-Goals (Failure Even If It "Works")
- Leaving any hardcoded secret, DB password, or wildcard CORS (`*`) in tracked code or deployment configs.
- Any endpoint falling back to `"default-tenant"` or accepting spoofed `X-Tenant-Id` / `?tenant=` without server-side membership proof.
- Shipping a dashboard backed by hardcoded `CUSTOMERS`/`PRODUCTS`/`INVOICES` arrays or non-functional buttons.
- Burning the $100 Azure Edu credit on always-on idle compute.
- Bloating the UI with purple/indigo gradients, blur orbs, decorative sparklines, emojis, hype copy, or dead explanatory text walls.

---

## 3. Constraints & Verified Environment

| Area | Verified Fact / Constraint |
|---|---|
| Identity | **Asgardeo Free Tier** (Option A). Canonical org: **`invox`** (`22172b67-301b-46c1-9e10-4f3cf63e79b5`, base URL `https://api.asgardeo.io/t/invox`, existing SPA app `React frontend` client ID `ngkzdr_MqLyTWSyjV6kh4xyB29wa`). B2B sub-org API requires paid Enterprise-B2B; free tier supports standard OIDC/PKCE apps + MAUs. |
| Gateway | Local **WSO2 APIM 4.7.0** at `D:\dev\wso2am-4.7.0`. `[apim.jwt]` is enabled (`X-JWT-Assertion`, `enable_user_claims = true`). `apim-km-asgardeo` dropin is not installed yet; CORS is currently `*`. |
| Cloud Budget & Repo | **$100 Azure for Students / Edu credit**, ~1 month demo window, auto-sleep / hibernate preferred. GitHub repo `Manusha-Sathsara/Invox` is **`PUBLIC`** (so GHCR is free at $0/mo; never push secrets or restricted jars). |
| Local Tools | Java `23.0.1` (target Java `21` LTS), no global `mvn` (use `./mvnw` / `mvnw.cmd`), Node `24.7.0`, npm `11.5.1`, Docker `27.4.0`, `kubectl` `v1.30.5` + Kustomize `v5.0.4`. **`az` CLI not installed yet.** |
| Repo Hygiene | Current branch `feat/22-auth-flow-and-user-management` (`5828246`) is behind `main` (`34ae65f`) and has a 1-line trailing newline diff in `TenantUserRepository.java`. `INVOX/` is untracked (~110 MB) and holds unmerged services + `invox.svg` + PDFs. |
| Security Incident | `reset-environment.ps1` on `main` (**public repo**) leaks an Asgardeo M2M `clientSecret` for the legacy **`pixelaura`** org and a local Postgres password. Secret rotation in Asgardeo Console is urgent; secrets will be stripped from HEAD + a `git filter-repo` scrubbing runbook documented in `docs/security-and-multitenancy.md` (no blind force-push on `main` without explicit user execution). |

---

## 4. Approaches Considered

| Approach | Summary | Tradeoffs | Decision |
|---|---|---|---|
| **1. Unified Core + ACA Scale-to-Zero + Local K8s/Helm** | Consolidate 6 services (`user` merged into `tenant`) on Java 21 / Boot 3.x + shared security starter + Flyway; deploy live to Azure Container Apps (`minReplicas: 0`) + Static Web Apps (Free) + Postgres Flexible Server; validate Kustomize K8s manifests locally & in CI. | Low cost (~$5–$25/mo, auto-sleeps to $0 when idle), real cloud-native experience, zero AKS spend. Tradeoff: WSO2 APIM wakes slowly (~45–90s) from cold scale-to-zero (mitigated with warm-up script before demos). | **Selected** |
| **2. Unified Core + Single Azure VM (`B2ms` Docker Compose)** | Same clean codebase; live demo runs on one `B2ms` (8 GB) VM with Caddy HTTPS and daily auto-shutdown schedule. | Easy SSH/logs debugging and no cold start once running. Tradeoff: less cloud-native, ~$3–$5/mo disk when stopped + ~$10–$20/mo at 4 hrs/day (~$60+/mo if left on 24/7). | Rejected (less aligned with cloud-native/ACA goals) |
| **3. Full AKS (Azure Kubernetes Service)** | Deploy WSO2 APIM + all microservices + Postgres directly on managed AKS. | Strongest enterprise K8s footprint. Tradeoff: ~$80–$180+/mo risks exhausting the $100 credit mid-month and distracts beginner focus toward cluster ops. | Rejected (exceeds $100 Edu budget) |

*Dropped early:* Continuing with Asgardeo B2B sub-orgs (blocked on free tier); self-hosted WSO2 Identity Server (adds ~2–4 GB RAM overhead on Azure); leaving dual Java/Boot versions and separate `user-service` (sync bugs + ~500 MB wasted RAM).

---

## 5. System Architecture & Backend Design

### 5.1 Consolidated Repository Structure
```text
d:\dev\Invox\
├── .github/workflows/          # ci.yml, security.yml, deploy-azure.yml
├── docs/                       # Continuous docs (architecture, ADRs, setup, runbooks, api, troubleshooting)
│   ├── superpowers/specs/      # Design specs
│   └── superpowers/plans/      # Implementation plans
├── frontend/                   # React 18 + Vite 6 + Tailwind v4 + shadcn/ui + @asgardeo/react
├── gateway/                    # WSO2 APIM deployment.toml template, API OpenAPI defs, apictl/setup guide, local Compose config
├── infra/
│   ├── docker/                 # docker-compose.yml (local full stack + profiles), .env.example
│   ├── k8s/                    # Kustomize base + overlays (local, production-template)
│   └── azure/                  # Bicep/az CLI scripts: rg-invox-demo, budgets, deploy, hibernate, teardown
├── services/
│   ├── pom.xml                 # Maven multi-module parent (Java 21, Spring Boot 3.4.x BOM)
│   ├── invox-common-security/  # Shared starter: X-JWT-Assertion verifier, TenantContext, error contract, correlation ID
│   ├── tenant-service/         # Port 8081 — Workspaces, memberships, invites, RBAC (absorbs user-service)
│   ├── customer-service/       # Port 8082 — Customer registry
│   ├── product-service/        # Port 8083 — Product/service catalog & tax rates
│   ├── invoice-service/        # Port 8084 — Invoices, line items, lifecycle (Draft→Sent→Overdue/Paid/Void), numbering
│   ├── payment-service/        # Port 8085 — Payments, partial/full allocation, receipt references
│   └── notification-pdf-service/ # Port 8086 — OpenPDF invoice generation & SMTP email delivery with retry
└── scripts/                    # Safe env reset (no secrets), warm-up, smoke tests
```
*Unmerged assets rescued from `INVOX/` before removing it:*
- `INVOX/services/{invoice,payment,notification-pdf}-service` → merged into `services/`
- `INVOX/Logo/invox.svg` → `frontend/public/invox.svg` (and favicon/brand component)
- Project PDFs (`API Manager setup.pdf`, Charter, etc.) → `docs/archive/` (or kept locally outside git if oversized)
- `INVOX/services/services.rar`, `INVOX/frontend-testbed/`, and stale duplicate services → deleted after verifying no unique files remain.

### 5.2 Authentication, Gateway & Multi-Tenancy Flow (Option A — Dual-Token Zero-Trust)
*(Explicitly amends `AGENTS.md` §4: because Asgardeo Free Tier does not inject B2B sub-org tenant/role claims into `X-JWT-Assertion`, identity comes from APIM's `X-JWT-Assertion` while tenant membership/role comes from a short-lived signed `X-Workspace-Token` minted by `tenant-service`.)*

1. **Frontend (React SPA):** Uses `@asgardeo/react` `^0.25.x` cleanly (`clientId`, `baseUrl`, `afterSignInUrl`, `afterSignOutUrl` — removing legacy `clientID` / `as any` shims). Requests **presentation scopes only**: `openid`, `profile`, `email`.
2. **WSO2 APIM 4.7.0:**
   - Acts as single public API ingress (`https://localhost:8243` locally; ACA ingress URL on Azure — **Publisher/DevPortal/Admin portals are NOT exposed publicly on Azure**).
   - Configured with Asgardeo JWKS (`https://api.asgardeo.io/t/invox/oauth2/jwks`) and issuer validation. (Builder choice: install `apim-km-asgardeo` dropin for full Key Manager integration in local APIM **or** configure a standard external JWT Key Manager/token validation pointing at Asgardeo's JWKS if `apim-km-asgardeo` has compatibility friction with APIM 4.7.0 — document the exact working path with CLI/UI steps.)
   - Enforces CORS restricted to exact SPA origins (no `*`), rate limiting tiers, and emits RSA-signed `X-JWT-Assertion` to private backend services.
3. **Dual-Token Verification (`invox-common-security` Starter):**
   - **Step 1 — Identity (`X-JWT-Assertion`):** Verifies WSO2 APIM's RSA signature (`apim.jwt.public-key-path` / `jwks-uri`, with strictly opt-in `local-dev` profile test harness — never bypassing verification in default/prod) and extracts authenticated `sub` and `email`.
   - **Step 2 — Workspace Context (`X-Workspace-Token`):** When a user enters or switches a workspace, the SPA calls `POST /api/v1/tenants/{slug}/context-token` on `tenant-service`. `tenant-service` checks active membership in PostgreSQL and mints a short-lived (**10–15 min**) RS256-signed JWT (`iss: invox-tenant-service`, `sub`, `tenant_id`, `role`, `membership_ver`, `exp`). All tenant-scoped endpoints require **both** `X-JWT-Assertion` and `X-Workspace-Token` and assert `workspaceToken.sub.equals(apimAssertion.sub)`.
   - **Zero network hops & instant isolation on ACA:** Downstream services verify both tokens offline (via `tenant-service`'s JWKS endpoint/cached public key), avoiding waking `tenant-service` on every customer/invoice request. Revoking a member or changing a role takes effect within the short 10–15 min TTL (and immediately on token refresh / workspace re-entry).
   - **Service-to-service internal calls** (`payment-service → invoice-service`, `notification-pdf-service → invoice-service`) simply forward both `X-JWT-Assertion` and `X-Workspace-Token` over private Docker/ACA internal ingress — zero extra static internal secrets to leak.
   - Rejects missing/invalid tokens with `401`, `sub` mismatch or insufficient role with `403`, and ignores/rejects client-supplied `X-Tenant-Id`, `?tenant=`, or body `tenantId` overrides.
   - Populates `TenantContext` inside `try { ... } finally { TenantContext.clear(); }`.
   - Adds `X-Correlation-Id` propagation to MDC structured JSON logs and standard RFC 7807 `ProblemDetail` error responses.
4. **Database Isolation, Clean-Slate Flyway & Concurrency Controls:**
   - Single PostgreSQL database `invox_db` with **per-service schemas** (`tenant`, `customer`, `product`, `invoice`, `payment`, `notification`) and dedicated Flyway history tables.
   - **Clean-slate Flyway `V1__init.sql` per schema** (no ETL/migration of old test rows from `public`).
   - Every tenant-owned entity carries `@TenantId` (`UUID tenant_id NOT NULL`) wired to Hibernate 6 `CurrentTenantIdentifierResolver` backed by `TenantContext`, plus composite indexes leading with `tenant_id`.
   - `spring.jpa.hibernate.ddl-auto: validate` everywhere (never `update`).
   - **Single fixed currency per workspace in v1** (ISO code selectable at creation, changeable before first issued invoice; keeps dashboard sums, charts, and aging buckets exact without FX conversion). Multi-currency FX is logged as a v2 ADR.
   - **Concurrency & Interview-Grade Integrity:**
     - **Optimistic locking (`@Version`)** on `Invoice` and `Tenant` to prevent lost updates under concurrent edits.
     - **Gap-free tenant-scoped invoice numbering** (`INV-2026-0001`) via atomic PostgreSQL counter row (`tenant_invoice_sequences` with `UPDATE ... SET next_val = next_val + 1 ... RETURNING`) — safe under high concurrent issuing with zero duplicate numbers.
     - **Idempotent payment recording & PDF triggers** via `Idempotency-Key` header + unique DB constraint so double-clicks or network retries never double-charge or double-render.
     - **Immutable line-item snapshots** copied from `customer`/`product` onto `Invoice` at issue time so later catalog edits never mutate issued invoices.
5. **Async PDF Generation & Notification Queue (Interview-Ready, Zero Extra Broker Cost):**
   - Built inside `notification-pdf-service` using a **PostgreSQL-backed Durable Job Queue + Transactional Outbox** (`SELECT ... FOR UPDATE SKIP LOCKED`) behind a swappable `PdfJobQueue` port interface (documenting how to swap to Azure Service Bus / RabbitMQ / Kafka + KEDA autoscaling at higher volume in `docs/scalability-and-concurrency.md`).
   - **API Flow:** `POST /api/v1/invoices/{id}/pdf/jobs` → returns `202 Accepted` with `{ jobId, status }` + `Location` header (idempotent per `(tenant_id, invoice_id, invoice_version)` — concurrent requests coalesce onto the same job!). Client polls `GET /api/v1/invoices/{id}/pdf/jobs/{jobId}` with short backoff, then downloads from `GET /api/v1/invoices/{id}/pdf/jobs/{jobId}/download` (`ETag` + `Cache-Control`). Cached `READY` PDFs serve directly without re-rendering.
   - **Backpressure & Fairness:**
     - Bounded worker pool (`2–4` concurrent OpenPDF renders per replica) protects container RAM/CPU from OOM spikes.
     - **Noisy-neighbor cap:** per-tenant max concurrent `PROCESSING` jobs (e.g., `2` active per tenant) so one customer generating 200 PDFs cannot starve other tenants.
     - **Lease timeout & crash recovery:** workers claim jobs with `locked_until` timestamps; a scheduled sweeper reclaims expired leases from crashed pods.
     - **Retries & DLQ:** exponential backoff with jitter (`max_attempts = 3`), terminal `DEAD_LETTER` state with failure reason for operator inspection and manual retry endpoint.
   - **Swappable Artifact Storage (`PdfStoragePort`):** local disk/DB bytea (capped TTL cleanup) in local dev & zero-cost ACA demo; adapter interface ready for **Azure Blob Storage** (SAS signed URLs) in scaled production.
   - **Email Outbox:** Invoice-issued & reminder emails flow through the same durable outbox table with retries so SMTP outages never block invoice issuing.

### 5.3 Tenant Membership, Full User Management & RBAC Matrix
One Asgardeo user can belong to **multiple business workspaces** with a different role in each. All membership state lives in `tenant-service` (`tenant.memberships`, `tenant.invitations`, `tenant.audit_logs`), giving complete per-org user management without requiring paid Asgardeo sub-orgs or SCIM 2.0.

**Member Lifecycle States:**
- `INVITED` — cryptographically random single-use token, 7-day expiry, resendable/revocable, shown in the invitee's **Pending Invites** inbox once signed in with that verified email.
- `ACTIVE` — full access allowed by assigned role permissions.
- `SUSPENDED` — immediately blocked from minting/refreshing `X-Workspace-Token` (access expires within the short TTL; audit history and created invoices stay intact). Can be reactivated.
- `REMOVED` — soft-removed (preserves historical `created_by` attribution across invoices/payments/audit logs).

**Role → Permission Matrix (enforced via `@PreAuthorize` in every service, not scattered `if` checks):**
`X-Workspace-Token` carries both `role` and derived `perms` (or `invox-common-security` resolves the immutable permission map from `role`).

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

**Safety Invariants & Actions:**
- **Always ≥ 1 Active Owner:** enforced inside a database transaction locking the tenant row (`SELECT ... FOR UPDATE`) before any demote, suspend, remove, or leave action.
- **Explicit Ownership Transfer:** Owner transfers ownership to another `ACTIVE` member with confirmation (atomically promotes target to `Owner` and demotes former Owner to `Admin`).
- **Self-Service Leave Workspace:** any member (except the last `Owner`) can leave an org.
- **Per-Tenant Audit Log:** immutable record of invites, acceptances, revocations, role changes, suspensions, removals, ownership transfers, settings edits, and invoice issue/void/payment events (`actor_user_id`, `action`, `target_type`, `target_id`, `before_json`, `after_json`, `correlation_id`, `created_at`).
- **Revocation Model:** Changing a role or suspending/removing a member bumps `membership_ver`, blocks new `X-Workspace-Token` issuance immediately, and forces expiry within the short TTL (5–10 min; instant revocation via Redis/Postgres `LISTEN/NOTIFY` documented in `docs/scalability-and-concurrency.md` as the v2 scale step).
- **Future v2 Extension (Non-goal for v1):** Custom user-defined roles (`custom_roles` + `role_permissions` tables) and enterprise SCIM 2.0 sync.

*Onboarding flow on Asgardeo Free Tier:*
1. User clicks Sign In / Get Started → Asgardeo hosted login/signup (OIDC PKCE).
2. On first login, if the user has pending invites matching their verified email, they see **Accept / Decline** right away; if they have zero memberships, they land on a focused **Create Workspace** screen (company name, slug check, currency, tax default) → creates tenant + `Owner` membership.
3. Inviting a teammate creates an `INVITED` record with a hashed expiring token and sends an email (via Mailpit locally / SMTP in prod, plus copyable invite link in UI for zero-SMTP setups). When the invitee signs in with Asgardeo using the invited email, accepting activates their membership immediately. **No paid SCIM2 or sub-org API required.**

### 5.4 Public API Surface & Value-Adding Enhancements
All routes exposed behind WSO2 APIM under `/api/v1/*`:
- `tenant-service` (`8081`): workspace CRUD/switch, slug check, profile/branding (logo URL, tax ID, currency, payment terms, invoice prefix), `POST /{slug}/context-token` (mints `X-Workspace-Token`), full member management (list/filter, role update, suspend/reactivate, soft-remove, leave workspace, atomic ownership transfer), invites (create, resend, revoke, pending-for-me inbox, accept/decline), and per-tenant audit log (`GET /api/v1/tenants/audit-logs`).
- `customer-service` (`8082`): CRUD, search/pagination, archive, lifetime invoiced/outstanding summary.
- `product-service` (`8083`): CRUD, SKU/unit/default tax rate, active/archived toggle, search/pagination.
- `invoice-service` (`8084`): CRUD (Draft), sequential tenant-scoped numbering (`INV-2026-0001`), issue (`Draft → Sent`), void, duplicate, auto-overdue detection, `POST /{id}/record-payment` sync, dashboard analytics summary endpoint (monthly revenue, outstanding, overdue aging buckets 0–30/31–60/60+, top customers).
- `payment-service` (`8085`): list/filter, by invoice, record payment (idempotent), receipt reference.
- `notification-pdf-service` (`8086`): async PDF job queue (`POST /api/v1/invoices/{id}/pdf/jobs`, `GET .../jobs/{jobId}`, `GET .../jobs/{jobId}/download`, DLQ inspection/retry), send invoice email / overdue reminder email via durable outbox, notification log.
- **OpenAPI 3 (`springdoc-openapi`)** auto-generated per service and imported into WSO2 APIM.
- **Actuator** (`/actuator/health/liveness`, `/actuator/health/readiness`, `/actuator/info`) on all services; Swagger UI disabled or locked down outside local dev.

### 5.5 Port Map (Unified)
| Component | Port |
|---|---|
| Frontend SPA (Vite dev) | `5173` |
| WSO2 APIM Gateway (HTTPS / HTTP) | `8243` / `8280` |
| WSO2 APIM Portals (Publisher / DevPortal / Admin) | `9443` |
| PostgreSQL | `5432` |
| `tenant-service` | `8081` |
| `customer-service` | `8082` |
| `product-service` | `8083` |
| `invoice-service` | `8084` |
| `payment-service` | `8085` |
| `notification-pdf-service` | `8086` |

---

## 6. Frontend UI & Unslop Design Direction

### 6.1 Approved 5-Line Direction
- **Product:** Multi-tenant B2B invoicing workspace for businesses running on WSO2 identity and API infrastructure.
- **Character:** Exact, composed, warm-industrial.
- **World:** Financial ledgers, machined obsidian instruments, warm ivory paper, and WSO2 carbon-amber energy.
- **Moments:** (1) On the landing hero, a calm ivory canvas with one amber-lit editorial product frame rising from the bottom edge; (2) inside the app shell, one primary amber revenue trend chart plus a single warm obsidian/amber cashflow summary card — all chrome stays neutral and quiet.
- **Signature:** Crisp 1px hairline borders, tabular monospace invoice numbers (`INV-2026-0041`), a tiny live status dot (amber/emerald), and `⌘K` keycaps.

### 6.2 Reference Mapping & Token System
Synthesizing the 4 user-uploaded references without copying unrelated branding:
- **Landing (Ref 1 — warm ivory editorial + amber accent):** Airy ivory canvas (`#FAF8F4` light), deep carbon ink headline (`#121210`) paired with a restrained burnt-amber accent phrase (`#E05A0A` / `#FF7300` — dark enough on ivory to meet `>= 4.5:1` contrast where used as text), single primary pill CTA + quiet secondary text link, real `invox.svg` mark, live interactive product preview rising below the fold. **No 3D sci-fi hype filler, no fake stats.**
- **App Shell & Dark Mode (Refs 2 & 3 — matte obsidian + amber analytics):**
  - **Obsidian Dark:** Canvas `#0B0B0C`, surface `#121214`, raised `#18181B`, hairline `rgba(255,255,255,0.08)`, primary text `#F4F3EF`, secondary `#A3A09A`, muted `#6E6B66`, accent `#FF7300` (amber highlight card uses restrained warm carbon-to-amber lighting inside that *one* moment only), toned semantic emerald `#2EA06B` (Paid / positive delta) and muted brick `#D9534F` (Overdue / error).
  - **Ivory Light:** Canvas `#F7F5F0`, surface `#FFFFFF`, raised `#F1EEE8`, hairline `rgba(18,18,16,0.08)`, primary `#141413`, secondary `#5C5953`, muted `#85817A`, accent `#C84E06` (WCAG AA contrast on ivory!).
- **Sidebar (Ref 4 — strict 4px/8px grid):** Collapsible `240px` expanded / `80px` icon-rail (with hover tooltips when collapsed), single Lucide icon set (`16px`/`18px`, `1.5` stroke), `36px` row height, `4px` inter-item gap, `24px` section separation, workspace switcher at top, theme toggle + user profile menu at bottom.
- **Typography:** `Inter` or `Geist` (builder call: `Geist` or `Plus Jakarta Sans` + `JetBrains Mono` for invoice IDs, currencies, dates, and `⌘K` keycaps), weights `400`/`500` (`600` rare), sentence case everywhere, `tabular-nums`, single consistent currency format.
- **Copy Restraint (Rule #11):** Zero greeting banners ("Welcome back!"), zero exclamation marks, zero hype words ("seamless", "supercharge"), zero explanatory text paragraphs where a concise label, tooltip, or placeholder does the job. Every view uses concise headings, actionable empty states, and progressive disclosure (advanced filters/fields tucked inside popovers/drawers).

### 6.3 Dependency Cleanup & Component Library
- **Keep:** React 18, Vite 6, Tailwind CSS v4, TypeScript (enable `tsconfig.json` strict checking), `@asgardeo/react`, `react-router` v7, `lucide-react`, `recharts`, `sonner`, `cmdk`, `react-hook-form` + `zod`, `date-fns`, `class-variance-authority`, `clsx`, `tailwind-merge`, and only the **Radix/shadcn primitives actually used** (dialog, dropdown, popover, select, tabs, tooltip, sheet, switch, checkbox, label, separator, scroll-area).
- **Remove bloat:** `@mui/material`, `@mui/icons-material`, `@emotion/*`, `react-slick`, `react-dnd*`, `react-responsive-masonry`, `embla-carousel-react`, `canvas-confetti`, `vaul`, `react-popper`, unused Radix packages, `figma/` leftovers.
- **Brand asset:** `frontend/public/invox.svg` rendered cleanly inline as monochrome/amber mark.
- **Real data everywhere:** Delete hardcoded `CUSTOMERS`, `PRODUCTS`, `INVOICES` arrays from `App.tsx`. Build a typed API client (`src/app/services/apiClient.ts`) using Asgardeo `getAccessToken()`, attaching `X-Workspace-Slug`, handling `401` refresh/re-login, `403`, and friendly error toasts.

### 6.4 Key User Flows & Value Improvements
1. **Onboarding:** Landing → Sign in/up (Asgardeo) → Create workspace (or accept invite) → Empty dashboard with 1-click guided checklist (Add customer → Add product → Issue first invoice).
2. **Global `⌘K` Command Palette:** Jump to pages, create invoice/customer/product, switch workspace, toggle ivory/obsidian theme, search invoices/customers.
3. **Invoice Editor:** Clean split-view live paper preview + compact line-item editor (pick from catalog, auto-tax, discount, live subtotal/tax/total, save draft, issue, record payment, download PDF, send email, keyboard shortcuts).
4. **Dashboard:** 4 compact tabular KPI cards (Collected, Outstanding, Overdue, Paid Rate — with comparison period) → 1 large amber trend chart (6M/12M/30D) beside 1 warm featured balance/collection summary moment → Aging breakdown bar + compact recent invoices table (status dots, row quick actions).
5. **Settings:** Workspace profile/branding (invoice prefix, default currency/tax, bank/payment instructions shown on PDF), **Team & Roles** (search/filter by role or status, invite modal with copyable link + SMTP email, resend/revoke invite, change role, suspend/reactivate, soft-remove, leave workspace, transfer ownership), **Audit Log** (filterable by actor/action/date), and Appearance (Light/Dark/System).

---

## 7. Security Hardening, DevOps, CI/CD & Azure Cost Plan

### 7.1 Security Checklist
- [ ] **Immediate manual action documented:** Rotate Asgardeo M2M `clientSecret` & any leaked SMTP/DB passwords; remove secrets from `reset-environment.ps1` and service YAMLs; provide `git filter-repo` scrubbing guide.
- [ ] Shared `X-JWT-Assertion` RSA verification + strict `TenantContext.clear()` in `finally` + reject client-supplied `tenantId` + Hibernate `@TenantId`.
- [ ] Non-root Alpine container images (`USER invox`), multi-stage Maven/Node builds, `.dockerignore`, pinned major versions, minimal JRE runtime (`eclipse-temurin:21-jre-alpine`).
- [ ] Locked-down CORS (exact SPA origins), security headers (`CSP`, `X-Content-Type-Options`, `X-Frame-Options`, `Referrer-Policy`), Spring Bean Validation on all DTOs, no stack traces in HTTP responses (`ProblemDetail`).
- [ ] GitHub Actions security checks: **Gitleaks** (secret scanning), **Trivy** (image/FS vuln scan), Maven dependency audit, `npm audit`.

### 7.2 Docker, Kubernetes & CI/CD
- **Local Docker Compose (`infra/docker/docker-compose.yml`):**
  - Default profile: `postgres` + all 6 Spring Boot services + optional `mailpit` (local SMTP test UI — zero real email config needed to test invites & invoice emails!).
  - Optional `gateway` profile: WSO2 APIM 4.7.0 container (for machines with enough RAM) OR connect directly to local `D:\dev\wso2am-4.7.0`.
- **Kubernetes (`infra/k8s/`):**
  - `base/`: Deployments, ClusterIP Services, ConfigMaps, Secret templates (no real secrets!), liveness/readiness probes, resource requests/limits, NetworkPolicy restricting backend access to gateway only, PodDisruptionBudgets, HPA template.
  - `overlays/local/`: KinD/Docker Desktop setup with Ingress.
  - `overlays/prod/`: Azure/cloud template with external Postgres & managed secrets placeholders.
  - Validated in CI via `kubectl kustomize` + `kubeconform` (zero cloud cost!).
- **GitHub Actions (`.github/workflows/`):**
  - `ci.yml`: On PR/push — build & test all 6 services + shared starter (`./mvnw -B verify`), TypeScript typecheck + Vite build, Kustomize + `kubeconform` validation.
  - `security.yml`: Gitleaks + Trivy filesystem scan + `npm audit --omit=dev`.
  - `deploy-azure.yml`: Manual (`workflow_dispatch`) + tagged-release deploy — builds & pushes images to GHCR (or ACR Basic), deploys to **Azure Container Apps (`minReplicas: 0`)** + **Azure Static Web Apps (Free)** using GitHub OIDC federated credentials (no long-lived Azure client secrets!).

### 7.3 Azure $100 Edu Credit Protection Plan (`infra/azure/`)
- Single Resource Group: `rg-invox-demo`
- **Budget alerts:** `$20`, `$50`, `$80` email alerts set on day 1 before deploying compute.
- **Services:**
  - Frontend: **Azure Static Web Apps** (Free tier — `$0`).
  - Database: **Azure Database for PostgreSQL Flexible Server** (`B1ms` burstable — verify Azure for Students free allowance in portal).
  - Container Registry: **GHCR** (`$0/mo` — `Manusha-Sathsara/Invox` is `PUBLIC`).
  - Backend microservices: **Azure Container Apps** (Consumption plan, `minReplicas: 0`, `maxReplicas: 1`, tuned JVM `-XX:MaxRAMPercentage=70 -Xms128m`).
  - WSO2 APIM 4.7.0 Gateway: **Immutable, pre-seeded Gateway image** (`FROM wso2/wso2am:4.7.0` with `deployment.toml`, Key Manager config, and API/Synapse artifacts baked in — no runtime H2 dependency drift across idle sleeps, **portals NOT exposed publicly on Azure**), allocated **2–3 GiB RAM**, `minReplicas: 0` (mitigate ~45–90s cold start with `warmup.ps1` before demos).
- **Lifecycle scripts:** `deploy.ps1` / `hibernate.ps1` (scales everything down / stops Postgres) / `teardown.ps1` (`az group delete --name rg-invox-demo --yes`) + `warmup.ps1` (pings health endpoints before a live demo to eliminate WSO2 cold start).

---

## 8. Continuous Documentation Plan (`/docs`)

Updated inside the **same PR/commit** as every milestone — never left until the end:
- `docs/architecture-overview.md` — Final Option A topology, diagrams, port map, data flows
- `docs/decisions.md` — ADRs (ADR-005: DB-backed multi-tenancy on Asgardeo Free, ADR-006: Dual-token `X-JWT-Assertion` + `X-Workspace-Token` & per-service Postgres schemas, ADR-007: Merging `user-service` into `tenant-service`, ADR-008: ACA scale-to-zero + immutable APIM gateway vs AKS on $100 Edu budget, ADR-009: Ivory/Obsidian/Amber design system, ADR-010: PostgreSQL `SKIP LOCKED` PDF/email job queue vs RabbitMQ/Service Bus/Kafka)
- `docs/scalability-and-concurrency.md` — Interview-ready guide covering concurrency invariants (`@Version`, atomic invoice sequences, idempotency keys, `SKIP LOCKED` leases, noisy-neighbor caps, bounded OpenPDF pools), load estimates (100 → 10k → 100k users), bottlenecks, and exact upgrade path (Service Bus/Kafka + KEDA, Redis, Blob Storage, read replicas, multi-currency FX)
- `docs/security-and-multitenancy.md` — Threat model, secret rotation & `git filter-repo` guide, zero-trust checklist, RBAC matrix
- `docs/setup-asgardeo-and-apim.md` — Step-by-step beginner guide for Asgardeo Free Tier + WSO2 APIM 4.7.0 (`deployment.toml`, CORS, JWKS/Key Manager, importing OpenAPI specs, testing with curl)
- `docs/local-development.md` — Prerequisites (installing `az`, running `./mvnw`, Docker Compose, Mailpit, KinD K8s)
- `docs/azure-deployment-and-cost.md` — Step-by-step Azure deploy, budget alerts, hibernate, warm-up, teardown, cost tracker
- `docs/design-system.md` — Color tokens (ivory/obsidian/amber), typography, spacing grid, component rules, copy rules
- `docs/troubleshooting.md` — Living log of real errors hit and exact fixes
- `docs/roadmap.md` — Live phase tracker & milestone checklist synced with GitHub Issues (when `gh` is authenticated)
- `README.md` — Clean, accurate entry point linking all guides above

---

## 9. Phased Execution Plan (Preview)
*(Detailed task-by-task plan comes next via `superpowers:writing-plans` after approval.)*
1. **Phase 0 — Sync, Secrets & Consolidation:** Sync with `main`, create feature branch, amend `AGENTS.md` §4 for Option A dual-token design, quarantine/rescue `INVOX/` assets, strip leaked secrets from tracked files + add `git filter-repo` & `pixelaura` rotation runbook, delete duplicate `INVOX/` folder, update `docs/roadmap.md` & ADRs.
2. **Phase 1 — Backend Foundation & Security Starter:** Multi-module Maven parent (Java 21 / Boot 3.4.x), `invox-common-security` (verified `X-JWT-Assertion`, `TenantContext`, ProblemDetail, correlation ID), unified ports, Flyway schemas, Hibernate `@TenantId`.
3. **Phase 2 — Complete Domain Microservices & Tests:** Merge `user-service` into `tenant-service` (Option A DB multi-tenancy & invite flow); upgrade & wire `customer`, `product`, `invoice`, `payment`, `notification-pdf` (OpenPDF + Mailpit/SMTP outbox); OpenAPI 3 specs; unit + Testcontainers/MockMvc multi-tenant isolation tests.
4. **Phase 3 — Asgardeo Free + WSO2 APIM 4.7.0 Integration:** Fix `@asgardeo/react` SDK props, lock down `deployment.toml` CORS, configure Asgardeo JWKS/Key Manager + published Invox APIs, verify live end-to-end token → `X-JWT-Assertion` → microservice isolation.
5. **Phase 4 — Frontend Unslop Redesign & Live Wiring:** Trim `package.json` bloat, establish ivory/obsidian/amber CSS tokens + `invox.svg`, build collapsible `240px`/`80px` shell + `⌘K` palette, redesign Landing, Auth/Onboarding, Dashboard, Invoices + Editor, Customers, Products, Settings, wire 100% to live APIs.
6. **Phase 5 — Docker, Kubernetes, CI/CD & Azure Ready:** Multi-stage Dockerfiles, local Compose (`mailpit` + optional APIM), Kustomize K8s manifests + `kubeconform`, GitHub Actions (`ci`, `security`, `deploy-azure`), Azure scripts (`deploy`, `hibernate`, `warmup`, `teardown`), final docs pass & full end-to-end verification.

---

## 10. What's Left to the Builder
- Exact Spring Boot `3.4.x` patch version and compatible `springdoc-openapi` / `nimbus-jose-jwt` / `flyway` versions (verify compatibility at build time).
- Exact choice between `Geist` and `Plus Jakarta Sans` for the UI sans font (paired with `JetBrains Mono`).
- Whether local WSO2 APIM 4.7.0 uses the built `apim-km-asgardeo` dropin JAR or generic external JWT Key Manager configuration (prefer whichever works cleanly with zero brittle hacks on APIM 4.7.0, and document why).
- Exact invoice PDF template layout details in OpenPDF (matching the clean ivory/amber/obsidian brand grammar).
- Exact GitHub Actions caching and concurrency group configuration.
- Exact Azure region selection (pick closest low-cost Student-eligible region, e.g., `southeastasia` or `eastus`, when the user runs `az` login).

---

## 11. Verification Criteria (Done Definition)
- All 6 Maven services + `invox-common-security` compile and pass tests under Java 21 target with zero hardcoded secrets.
- Cross-tenant isolation test proves User A in Workspace 1 gets `403`/`404` when requesting Workspace 2 data, even if spoofing `X-Tenant-Id`, `?tenant=`, or pairing User A's `X-JWT-Assertion` with User B's `X-Workspace-Token`.
- Concurrency tests prove: (a) simultaneous invoice issuing yields gap-free unique numbers, (b) concurrent duplicate payment requests apply once, (c) concurrent PDF job requests coalesce on one job and obey per-tenant concurrency cap + lease recovery after simulated crash.
- Frontend passes `tsc --noEmit` and `vite build` with zero static mock arrays remaining; both Ivory Light and Obsidian Dark modes verified visually with screenshots across Landing, Dashboard, and Invoice Editor.
- Local Docker Compose brings up Postgres + Mailpit + all 6 services healthy; end-to-end flow works via WSO2 APIM 4.7.0 with Asgardeo Free Tier.
- `kubectl kustomize infra/k8s/overlays/local` and `prod` render cleanly and pass `kubeconform`.
- GitHub Actions YAML, Trivy/Gitleaks config, and Azure scripts are present, documented, and validated.
