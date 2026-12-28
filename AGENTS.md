# Project Invox - AI Agent Rules & Development Guidelines

## 1. Project Overview & Architecture
Invox is a Multi-Tenant B2B Invoicing SaaS platform engineered with zero-trust security, automated identity lifecycle management, and transparent multi-tenant data isolation.

### Technology Stack:
- **Frontend**: React Single Page Application (SPA) with Vite, Tailwind CSS, TypeScript, and `@asgardeo/react` SDK.
- **Identity Provider (IDP)**: Asgardeo by WSO2 (Free Tier, org `invox`) strictly for user authentication via OIDC PKCE (`openid`, `profile`, `email`) — no paid B2B sub-organizations, SCIM 2.0, or M2M organization secrets required.
- **API Gateway**: WSO2 API Manager 4.7.0 validating Asgardeo tokens against JWKS, enforcing rate limits and strict CORS, and emitting RSA-signed `X-JWT-Assertion` (`sub`, `email`) for internal microservices.
- **Backend Microservices**: Java 21+ & Spring Boot 3.x microservices running behind WSO2 APIM with DB-backed multi-tenancy (`tenant-service` minting `X-Workspace-Token`). Services verify both `X-JWT-Assertion` and `X-Workspace-Token` offline via `invox-common-security`, manage `TenantContext`, and enforce Hibernate 6 `@TenantId` isolation.
- **Database**: PostgreSQL with dedicated per-service schemas (`tenant`, `customer`, `product`, `invoice`, `payment`, `notification`), Flyway migrations (`ddl-auto: validate`), and Hibernate 6 `@TenantId` (`UUID tenant_id NOT NULL`).
- **DevOps**: Docker, Docker Compose, Git, GitHub CLI (`gh`).

---

## 2. Git & Version Control Rules
1. **Branching Strategy**:
   - Never commit directly to `main` without a proper workflow.
   - For every task, feature, or bugfix, create a dedicated branch (e.g., `feat/<feature-name>`, `task/<task-name>`, `fix/<issue-description>`).
   - Keep branches focused and short-lived.
2. **Commit Messages**:
   - Write clear, conventional commit messages: `feat: ...`, `fix: ...`, `chore: ...`, `refactor: ...`, `docs: ...`, `test: ...`.
   - Always reference relevant GitHub issue numbers in commits (e.g., `feat(tenant-service): add SCIM provisioning (fixes #15)`).

---

## 3. GitHub Issue & Project Management Rules
1. **Issue Creation & Tracking**:
   - Use GitHub CLI (`gh`) to create, update, link, and close issues.
   - Always align with existing issue templates in `.github/ISSUE_TEMPLATE/` (`task.yml`, `new-feature.yml`, `bug.yml`, `improvement.yml`).
   - Break down large tasks into structured subtasks with checkboxes.
   - Keep GitHub Projects (Invox project board) updated with current progress and status columns.
2. **Step-by-Step Approval**:
   - As the user is learning and prefers clear guidance, explain each action step-by-step before performing critical operations.
   - Confirm and clarify with the user whenever making architectural or breaking decisions.

---

## 4. Asgardeo & WSO2 API Manager Integration Rules (Option A — Dual-Token Zero-Trust)
1. **Always Use Updated Documentation**:
   - Asgardeo and WSO2 APIs evolve rapidly. Always search and consult official documentation from Asgardeo (`https://asgardeo.io/docs/`) and WSO2 API Manager.
2. **Dual-Token Zero-Trust Security Guardrails (Asgardeo Free Tier)**:
   - **Frontend**: The React SPA must strictly use presentation scopes (`openid`, `profile`, `email`) via OIDC PKCE. It must **NEVER** receive administrative SCIM scopes, M2M credentials, or client secrets.
   - **Gateway Identity Assertion (`X-JWT-Assertion`)**: WSO2 APIM validates the Asgardeo access token against Asgardeo's JWKS (`https://api.asgardeo.io/t/invox/oauth2/jwks`), enforces rate limits and strict CORS, and emits an RSA-signed `X-JWT-Assertion` header containing the verified user `sub` and `email`.
   - **Workspace Context Token (`X-Workspace-Token`)**: Because Asgardeo Free Tier does not support paid B2B sub-organization claims, `tenant-service` resolves active workspace memberships in PostgreSQL and mints a short-lived (10–15 min) RS256-signed `X-Workspace-Token` (`iss: invox-tenant-service`, `sub`, `tenant_id`, `role`, `perms`, `membership_ver`, `exp`). The `perms` claim is optional and informational only; `invox-common-security` always derives granted authorities strictly from the verified `role`.
   - **Offline Dual-Token Verification & `sub` Equality**: Downstream microservices verify **both** `X-JWT-Assertion` and `X-Workspace-Token` offline via their public keys/JWKS and must assert `workspaceToken.sub.equals(apimAssertion.sub)` (returning `401` on missing/invalid tokens and `403` on `sub` mismatch or insufficient permission).
   - **No Client-Supplied Tenant ID**: Microservices must reject or ignore `X-Tenant-Id`, `?tenant=`, or request body `tenantId` overrides from client requests to prevent IDOR attacks. Tenant identity is derived exclusively from the verified `X-Workspace-Token` paired with `X-JWT-Assertion`.
   - **ThreadLocal Cleanup**: In Spring Boot filters, `TenantContext` and `SecurityContextHolder` must always be populated inside a `try` block and cleared in a `finally` block (`TenantContext.clear()`) to prevent cross-tenant memory leakage.
   - **Hibernate Multi-Tenancy**: Every tenant-owned entity must enforce Hibernate 6 `@TenantId` (`UUID tenant_id NOT NULL`) backed by `CurrentTenantIdentifierResolver` reading `TenantContext`.

---

## 5. Documentation Maintenance
- Maintain updated architectural, technical, and operational documentation in the `/docs` directory.
- Keep records of architectural decisions (ADRs), system topology, API specifications, and troubleshooting logs.
