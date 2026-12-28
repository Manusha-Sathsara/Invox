# Architecture Decisions & Engineering Hurdles Log (ADR)

## ADR-001: Strict OIDC Redirect URI Matching
- **Context:** Asgardeo enforces strict exact character matching on redirect URIs.
- **Decision:** Consistently configure `http://localhost:5173` without trailing slashes across Asgardeo Console and React SDK `afterSignInUrl`/`afterSignOutUrl`.

## ADR-002: Spring Cloud Gateway vs. Spring MVC Servlet Model
- **Context:** Classpath collision between Spring Cloud Gateway (WebFlux) and Spring Web MVC caused runtime initialization errors.
- **Decision:** Standardize backend microservices on Spring Boot Web MVC (`spring-boot-starter-web`) with Tomcat runtime and standard `SecurityFilterChain`.

## ADR-003: Backend JWT Assertion via WSO2 APIM vs. Direct JWKS Validation
- **Context:** Java 23/Spring Boot direct outbound calls to Asgardeo JWKS hit Cloudflare rate-limiting/anti-bot protection headers.
- **Decision:** Shift all public token verification and scope validation to WSO2 API Manager. Microservices operate inside private network and validate lightweight internal `X-JWT-Assertion` tokens.

## ADR-004: Hibernate 6 Native Multi-Tenancy Discriminator
- **Context:** Schema-per-tenant vs. Column discriminator.
- **Decision:** Use Hibernate 6 native `@TenantId` with shared schema and column discriminator (`tenant_id`), maximizing resource efficiency and avoiding migration overhead.

## ADR-005: DB-Backed Multi-Tenancy on Asgardeo Free Tier (Option A)
- **Context:** Asgardeo B2B sub-organization APIs (`POST /api/server/v1/organizations`) and `organization_switch` M2M grants require a paid Enterprise-B2B subscription, breaking self-service tenant onboarding on the Asgardeo Free Tier.
- **Decision:** Use Asgardeo Free Tier (root organization `invox`) exclusively for user authentication via OIDC PKCE (`openid`, `profile`, `email`) and manage all business workspaces, memberships, invitations, RBAC roles, and audit logs in PostgreSQL inside `tenant-service`.
- **Consequences:** Eliminates the paid B2B tier blocker, allows one user to belong to multiple workspaces with different roles, and removes the need for privileged SCIM2/M2M organization secrets.

## ADR-006: Dual-Token Zero-Trust (`X-JWT-Assertion` + `X-Workspace-Token`) & Per-Service Postgres Schemas
- **Context:** Under Option A, WSO2 APIM's `X-JWT-Assertion` proves user identity (`sub`, `email`) but carries no workspace `tenant_id` or `role`. Querying `tenant-service` synchronously on every customer, product, or invoice call would introduce network latency and prevent idle scale-to-zero on Azure Container Apps. Meanwhile, sharing the `public` schema across services mixes unrelated Flyway histories.
- **Decision:** `tenant-service` verifies PostgreSQL membership and mints a short-lived (10–15 min) RS256-signed `X-Workspace-Token` (`iss: invox-tenant-service`, `sub`, `tenant_id`, `role`, `perms`, `membership_ver`, `exp`). The `perms` claim is optional and informational only; `invox-common-security` always derives granted authorities strictly from the verified `role`. All tenant-scoped microservices verify both `X-JWT-Assertion` and `X-Workspace-Token` offline via `invox-common-security`, assert `workspaceToken.sub.equals(apimAssertion.sub)`, and isolate data using dedicated per-service PostgreSQL schemas (`tenant`, `customer`, `product`, `invoice`, `payment`, `notification`) managed by Flyway (`ddl-auto: validate`).
- **Consequences:** Zero per-request network hops to `tenant-service`, clean service data boundaries, and bounded role/membership revocation latency within the short token TTL.

## ADR-007: Merging `user-service` into `tenant-service`
- **Context:** Running a separate `user-service` alongside `tenant-service` fragments membership state, causes data-sync bugs, and consumes ~500 MB of extra JVM memory in local Compose and budget-constrained Azure containers.
- **Decision:** Absorb workspace user memberships, invitations, role management, ownership transfer, and per-tenant audit logging directly into `tenant-service` (port `8081`).
- **Consequences:** Single source of truth for tenant RBAC and reduced infrastructure footprint across 6 cohesive services (`8081`–`8086`).

## ADR-008: Azure Container Apps Scale-to-Zero + Immutable APIM 4.7.0 Gateway vs. AKS on $100 Edu Budget
- **Context:** Managed AKS (~$80–$180+/mo) risks exhausting a $100 Azure for Students credit mid-month and increases operational complexity. Standard mutable WSO2 APIM containers also risk configuration/H2 drift when sleeping.
- **Decision:** Deploy the 6 microservices and an immutable, pre-seeded WSO2 APIM 4.7.0 gateway image (`deployment.toml`, Key Manager config, and Synapse/API artifacts baked in; portals not exposed publicly) on Azure Container Apps (`minReplicas: 0`, `maxReplicas: 1`), paired with Azure Static Web Apps (Free), GHCR ($0/mo for public repos), and PostgreSQL Flexible Server (`B1ms`). Maintain Kustomize Kubernetes manifests (`infra/k8s/`) validated in CI via `kubectl kustomize` and `kubeconform` for $0 local KinD/Docker Desktop use.
- **Consequences:** Near-zero idle compute cost with a ~45–90s cold-start on APIM mitigated via a pre-demo warm-up script (`warmup.ps1`).

## ADR-009: Ivory / Obsidian / Amber Design System
- **Context:** The initial React SPA contained bloated unused dependencies (`@mui/*`, `@emotion/*`, `react-slick`, `react-dnd`), purple/indigo gradient styling, and hardcoded mock arrays (`CUSTOMERS`, `PRODUCTS`, `INVOICES`).
- **Decision:** Standardize the UI on a WSO2-inspired warm-industrial design system with Ivory Light (`#F7F5F0` / `#FAF8F4`, accent `#C84E06`) and Obsidian Dark (`#0B0B0C` / `#121214`, accent `#FF7300`) themes, `JetBrains Mono` (`tabular-nums`) for invoice numbers and amounts, a collapsible `240px`/`80px` sidebar, `⌘K` command palette, `invox.svg` brand mark, and Tailwind v4 + minimal Radix/shadcn primitives wired 100% to live backend APIs.
- **Consequences:** Eliminates unused bundle bloat, guarantees WCAG AA contrast, and delivers a cohesive light/dark invoicing workspace.

## ADR-010: PostgreSQL `SKIP LOCKED` PDF/Email Job Queue vs. RabbitMQ / Azure Service Bus / Kafka
- **Context:** OpenPDF invoice rendering and SMTP email delivery must be asynchronous, idempotent, crash-recoverable, and protected against noisy-neighbor bursts without adding paid cloud brokers or extra local RAM overhead.
- **Decision:** Implement a PostgreSQL-backed durable job queue and transactional outbox using `SELECT ... FOR UPDATE SKIP LOCKED` in `notification-pdf-service` behind swappable `PdfJobQueue` and `PdfStoragePort` interfaces, with bounded worker pools (`2–4`), per-tenant active-job caps (`2`), `locked_until` lease recovery, exponential backoff retries (`max_attempts = 3`), `DEAD_LETTER` state, and `(tenant_id, invoice_id, invoice_version)` idempotent coalescing.
- **Consequences:** Zero extra broker infrastructure or $0 Azure messaging cost while preserving a clean port boundary to swap in Azure Service Bus, RabbitMQ, or Kafka + KEDA at higher scale.
