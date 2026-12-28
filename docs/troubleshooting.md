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
- **Fix:** Planned for Phase 1 — introduce a unified Maven parent `services/pom.xml` pinning **Java 21 LTS** and **Spring Boot 3.4.x**, plus shared `invox-common-security`.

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
