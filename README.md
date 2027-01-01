# Invox — Multi-Tenant B2B Invoicing SaaS

[![Java 21](https://img.shields.io/badge/Java-21%20LTS-ff7300.svg)](https://adoptium.net/)
[![Spring Boot 3.4.5](https://img.shields.io/badge/Spring%20Boot-3.4.5-6db33f.svg)](https://spring.io/projects/spring-boot)
[![React 18 + Vite 6](https://img.shields.io/badge/React-18%20%2B%20Vite%206-61dafb.svg)](https://vite.dev/)
[![Tailwind CSS v4](https://img.shields.io/badge/Tailwind%20CSS-v4-38bdf8.svg)](https://tailwindcss.com/)
[![PostgreSQL 16+](https://img.shields.io/badge/PostgreSQL-16%2B-336791.svg)](https://www.postgresql.org/)
[![Asgardeo Free Tier](https://img.shields.io/badge/Asgardeo%20by%20WSO2-OIDC%20PKCE-ff7300.svg)](https://wso2.com/asgardeo/)
[![WSO2 APIM 4.7.0](https://img.shields.io/badge/WSO2%20API%20Manager-4.7.0-0b0b0c.svg)](https://wso2.com/api-manager/)

**Live Frontend Preview:** https://invox-orpin.vercel.app

Invox is a production-hardened **Multi-Tenant B2B Invoicing SaaS** engineered around **WSO2 Asgardeo (Free Tier)**, **WSO2 API Manager 4.7.0**, **6 Java 21 / Spring Boot 3.4.5 microservices**, **PostgreSQL 16+ (6 isolated schemas + Flyway + Hibernate 6 `@TenantId`)**, and a **React + TypeScript + Tailwind v4** SPA styled in a WSO2-inspired **Obsidian Dark / Ivory Light + Amber** design system.

---

## Key Capabilities & Engineering Highlights

- **Zero-Trust Dual-Token Architecture (Asgardeo Free Tier — Option A):**
  - The React SPA authenticates via **OIDC + PKCE** requesting strictly presentation scopes (`openid`, `profile`, `email`) — zero SCIM/M2M secrets in the browser, zero tokens in `localStorage` (`sessionStorage` + same-origin `BroadcastChannel` sync).
  - **WSO2 API Manager 4.7.0** validates Asgardeo Bearer JWTs against Asgardeo JWKS, enforces strict non-wildcard CORS and rate limits, and emits an RFC 7515 `base64url` RSA-signed **`X-JWT-Assertion`** header (`sub`, `email`, `roles`, `scope`).
  - **`tenant-service`** resolves PostgreSQL workspace memberships and mints a short-lived (**5-minute**) RS256-signed **`X-Workspace-Token`** (`tenant_id`, `role`, `membership_ver`).
  - Every downstream service verifies **both** tokens offline via `invox-common-security`, enforces `workspaceToken.sub.equals(apimAssertion.sub)`, rejects client-supplied `X-Tenant-Id` overrides, derives permissions strictly from `WorkspaceRole`, clears `TenantContext` + `SecurityContextHolder` in `finally`, and isolates rows via **Hibernate 6 `@TenantId`** (`UUID tenant_id NOT NULL`).
- **2-Layer WSO2 Platform Super Admin Portal & Operator Isolation:**
  - Platform operators (`InvoxSuperAdmin` role + `invox:admin:read` / `invox:admin:manage` scopes enforced at both WSO2 APIM and `invox-common-security`) govern workspace lifecycle (`ACTIVE` / `SUSPENDED`) and inspect `PLATFORM_ONLY` audit trails without access to tenant customer invoices or business records.
  - Strict operator isolation prevents platform operators from creating or joining customer workspaces; one unified **Continue to Sign In** button auto-elevates eligible operators straight to `/admin`.
- **Full Per-Workspace User Management & RBAC:**
  - Multi-workspace support per user, hashed single-use email invitations, role management (`OWNER`, `ADMIN`, `ACCOUNTANT`, `VIEWER`), atomic `SELECT ... FOR UPDATE` last-Owner protection, explicit ownership transfer, workspace suspension/reactivation, and immutable per-tenant audit logs.
- **Interview-Grade Concurrency & Durable Async Queues:**
  - Gap-free per-tenant sequential invoice numbering (`INV-YYYY-0001`) via atomic `ON CONFLICT DO NOTHING` + `UPDATE ... RETURNING`.
  - `@Version` optimistic locking on mutable aggregates and SHA-256 `Idempotency-Key` protection on payment recording and email dispatch.
  - **PostgreSQL `FOR UPDATE SKIP LOCKED`** durable job queue (`notification-pdf-service`) for **OpenPDF** invoice rendering and **styled HTML + PDF attachment SMTP emailing**, complete with `maxPerTenant = 2` noisy-neighbor caps, `locked_by` worker fencing, lease-expiry crash recovery, exponential backoff + jitter, `DEAD_LETTER` retry, and `ETag` `304` PDF caching.
- **Cloud-Native DevOps & `$100` Azure Edu Cost Protection:**
  - Hardened non-root multi-stage Dockerfiles (`UID 10001` Java 21, `UID 101` unprivileged Nginx, WSO2 APIM 4.7.0 with dynamic backend bootstrap).
  - Full-stack Docker Compose (`Mailpit` + optional SPA & WSO2 APIM profiles), `restricted` PodSecurity Kustomize Kubernetes manifests (`base`, `local`, `prod` + default-deny `NetworkPolicy` + HPA/PDB), GitHub Actions CI/Security/OIDC Azure deploy workflows, and `$20/$50/$80` budget + `hibernate`/`warmup`/`teardown` scripts.

---

## Architecture Overview

```text
                       +--------------------------------------+
                       |    React 18 + Vite + Tailwind v4     |
                       |   (Vercel Free / Unprivileged Nginx) |
                       +--------------------------------------+
                            |                            |
        1. OIDC / PKCE      |                            | 2. Bearer Access Token
       (openid profile      |                            |    + X-Workspace-Token
        email [+ admin])    v                            v    + Idempotency-Key
                  +-------------------+      +----------------------------+
                  |  WSO2 Asgardeo    |      |   WSO2 API Manager 4.7.0   |
                  |  (Free Tier IDP)  |◄────►|  (JWKS Validation + CORS   |
                  +-------------------+      |   + RS256 X-JWT-Assertion) |
                                             +----------------------------+
                                                           |
                     ┌─────────────────────────────────────┴─────────────────────────────────────┐
                     ▼                                                                           ▼
    +---------------------------------+                                         +---------------------------------+
    |      tenant-service :8081       |                                         |     Domain Microservices        |
    |  - Workspaces, Invites, RBAC    |◄── offline JWKS (/.well-known/jwks) ───►|  - customer-service      :8082  |
    |  - Mints 5m X-Workspace-Token   |                                         |  - product-service       :8083  |
    |  - Platform Super Admin (/admin)|                                         |  - invoice-service       :8084  |
    +---------------------------------+                                         |  - payment-service       :8085  |
                     │                                                          |  - notification-pdf-svc  :8086  |
                     └────────────────────────────┬─────────────────────────────+---------------------------------+
                                                  ▼
                      +-------------------------------------------------------+
                      |              PostgreSQL 16+ (invox_db)                |
                      |  6 isolated schemas · Flyway · Hibernate 6 @TenantId  |
                      |  tenant | customer | product | invoice | payment | notification
                      +-------------------------------------------------------+
```

---

## Service & Port Matrix

| Component | Path | Port | Schema | Responsibilities |
| :--- | :--- | ---: | :--- | :--- |
| **`invox-common-security`** | `services/invox-common-security` | lib | — | Offline dual-token RS256 verifier, 2-layer RBAC, `TenantContext`, Hibernate `@TenantId` resolver, `ProblemDetail`, `X-Correlation-Id` |
| **`tenant-service`** | `services/tenant-service` | `8081` | `tenant` | Workspaces, memberships, invites + SMTP mail, `X-Workspace-Token` minting & JWKS, audit logs, Platform Super Admin APIs |
| **`customer-service`** | `services/customer-service` | `8082` | `customer` | Tenant-isolated customer directory, archive/restore, escaped search |
| **`product-service`** | `services/product-service` | `8083` | `product` | Tenant-isolated product/service catalog, per-tenant unique SKU, tax defaults |
| **`invoice-service`** | `services/invoice-service` | `8084` | `invoice` | Draft/Sent/Partial/Paid/Overdue/Void lifecycle, gap-free numbering, server-side `BigDecimal` math, analytics |
| **`payment-service`** | `services/payment-service` | `8085` | `payment` | Idempotent payment recording (`Idempotency-Key` + SHA-256), `PENDING_SYNC` retry state machine |
| **`notification-pdf-service`** | `services/notification-pdf-service` | `8086` | `notification` | `SKIP LOCKED` OpenPDF queue + authoritative styled HTML/PDF SMTP email outbox, DLQ, `ETag` `304` |
| **React Frontend SPA** | `frontend/` | `5173` (`8080` container) | — | Obsidian/Ivory/Amber UI, `⌘K` palette, live invoice paper editor, Team/RBAC settings, Super Admin console |
| **WSO2 APIM 4.7.0 Gateway** | `gateway/` | `8280` / `8243` (`9443` private) | — | Single API ingress (`8` published OpenAPI 3.0 APIs), Asgardeo JWKS validation, strict CORS |
| **Mailpit (Local Dev)** | `infra/docker/` | `1025` / `8025` | — | Local SMTP capture & email preview UI |

---

## Quick Start

### 1. Local Docker Compose (Recommended)
```powershell
# 1. Copy env template & generate local RSA signing keys
Copy-Item .env.example .env
.\scripts\generate-workspace-keys.ps1
.\scripts\export-apim-cert.ps1 -ApimHome "D:\dev\wso2am-4.7.0"

# 2. Start PostgreSQL 16 (6 schemas), Mailpit (:8025), and all 6 services (:8081–:8086)
docker compose up -d --build

# Optional: include containerized SPA (:5173) and WSO2 APIM 4.7.0 (:8280/:8243/:9443)
docker compose --profile frontend --profile gateway up -d --build
```

### 2. Native Local Dev (Java 21 + Vite)
```powershell
cd services; .\mvnw.cmd clean verify; cd ..
.\scripts\start-local-services.ps1
cd frontend; npm install; npm run dev
```

### 3. Local Kubernetes (Kustomize)
```powershell
kubectl kustomize infra/k8s/overlays/local | Select-Object -First 40
kubectl apply -k infra/k8s/overlays/local
```

### 4. Azure `$100` Edu Deployment (Scale-to-Zero)
```powershell
.\infra\azure\setup-budget.ps1 -AlertEmail "you@example.com"
.\infra\azure\deploy.ps1 -Location "southeastasia" -PgServerName "invox-pg-demo-01"
.\infra\azure\warmup.ps1       # wake Postgres + APIM + 6 JVMs before a live demo
.\infra\azure\hibernate.ps1    # scale to 0 + stop Postgres between demos
.\infra\azure\teardown.ps1     # delete rg-invox-demo cleanly when finished
```

---

## Documentation Index

| Guide | What You'll Find |
| :--- | :--- |
| [docs/architecture-overview.md](docs/architecture-overview.md) | Option A dual-token topology, service inventory, cross-service HTTP flows, and container/cloud layout |
| [docs/security-and-multitenancy.md](docs/security-and-multitenancy.md) | Zero-trust threat model, 2-layer RBAC, IDOR prevention, and secret-rotation runbook |
| [docs/scalability-and-concurrency.md](docs/scalability-and-concurrency.md) | Concurrency invariants, `SKIP LOCKED` queue design, capacity modeling, and upgrade path |
| [docs/setup-asgardeo-and-apim.md](docs/setup-asgardeo-and-apim.md) | Step-by-step Asgardeo Free Tier + WSO2 APIM 4.7.0 configuration guide |
| [docs/local-development.md](docs/local-development.md) | Native, Docker Compose, and KinD/Docker Desktop Kubernetes setup |
| [docs/azure-deployment-and-cost.md](docs/azure-deployment-and-cost.md) | `$100` Edu cost breakdown, OIDC GitHub Actions setup, hibernate/warmup/teardown workflow |
| [docs/design-system.md](docs/design-system.md) | Obsidian/Ivory/Amber token system, typography, spacing, and motion rules |
| [docs/decisions.md](docs/decisions.md) | Architecture Decision Records (`ADR-001`–`ADR-010`) |
| [docs/roadmap.md](docs/roadmap.md) | Modernization phase tracker (Phases 0–5) |
| [docs/troubleshooting.md](docs/troubleshooting.md) | Living log of real issues diagnosed and fixed |

---

## CI/CD & Quality Gates (`.github/workflows/`)
- **`ci.yml`:** Maven `verify` (Java 21, all 7 modules), Frontend `tsc --noEmit` + `vite build`, Docker Compose config validation, `kubectl kustomize` + `kubeconform -strict`, and Buildx Dockerfile checks.
- **`security.yml`:** Free Gitleaks CLI secret scan, Trivy secret/misconfig/CVE scan, and frontend `npm audit`.
- **`deploy-azure.yml`:** Matrix GHCR image builds (shared GHA Buildx cache) + passwordless Azure OIDC (`azure/login@v2`) updates to Azure Container Apps.
- **`dependabot.yml`:** Weekly grouped updates for Maven, npm, Docker, and GitHub Actions.
