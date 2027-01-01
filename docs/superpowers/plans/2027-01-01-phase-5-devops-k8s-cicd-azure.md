# Phase 5: Docker, Kubernetes, CI/CD & Azure Ready Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Containerize all 6 Invox microservices, the React SPA, and WSO2 APIM 4.7.0 into hardened non-root images; provide local Docker Compose and validated Kustomize Kubernetes manifests; automate build, security, and OIDC Azure delivery in GitHub Actions; deliver `$100` Azure Edu cost-protected lifecycle scripts; and overhaul project documentation.

**Architecture:** One multi-module non-root Java 21 Dockerfile (`services/Dockerfile`) builds all 6 Spring Boot services (`8081`–`8086`) from shared `services/` context, paired with an unprivileged Nginx SPA container (`frontend/Dockerfile`) and a hardened WSO2 APIM 4.7.0 container (`gateway/Dockerfile`) that appends Invox JWT/CORS config at startup without overwriting base WSO2 defaults. Local orchestration runs via `infra/docker/docker-compose.yml` (Postgres 16 + 6 schemas, Mailpit, 6 services, optional `frontend`/`gateway` profiles), portable Kubernetes workloads live under `infra/k8s/{base,overlays/local,overlays/prod}`, GitHub Actions enforces Maven/Vite/Kustomize/Gitleaks/Trivy checks + OIDC deployment to GHCR & Azure Container Apps (`minReplicas: 0`), and PowerShell scripts under `infra/azure/` protect the `$100` Edu credit via `$20/$50/$80` budgets, hibernate, warm-up, and teardown.

**Tech Stack:** Docker multi-stage builds (`maven:3.9.9-eclipse-temurin-21-alpine`, `eclipse-temurin:21-jre-alpine`, `nginxinc/nginx-unprivileged:1.27-alpine`, `wso2/wso2am:4.7.0`), Docker Compose v2, Kubernetes Kustomize (`kubectl kustomize` + `kubeconform`), GitHub Actions + OIDC (`azure/login@v2`, GHCR, Trivy, Gitleaks, Dependabot), Azure Container Apps + Azure PostgreSQL Flexible Server (`Standard_B1ms`) + Vercel (Free), PowerShell 5.1/7+.

**Spec:** [2026-12-28-invox-modernization-design.md](../specs/2026-12-28-invox-modernization-design.md) (§5.5, §7, §8, §9 Phase 5, §11) and `docs/decisions.md` (`ADR-008`, `ADR-010`).

---

## Global Constraints

- **Target Runtime:** Java 21 LTS (`eclipse-temurin:21-jre-alpine`), Spring Boot `3.4.5`, PostgreSQL 16+, Node 20 LTS.
- **Zero Plaintext Secrets:** Never commit passwords, API keys, private `.pem` files, personal Gmail addresses, or local `.env`. Placeholder secrets must use explicit `CHANGE_ME` markers only.
- **Standard Linux Gateway Ports:** `gateway/Dockerfile` and all Compose/K8s/Azure configs MUST use standard WSO2 APIM ports (`8243` HTTPS gateway, `8280` HTTP gateway, `9443` private management) — NEVER the local Windows Hyper-V `:9943` port shift.
- **Public-Internet Portal Lockdown:** On Azure Container Apps, ONLY gateway port `8280` (behind ACA TLS termination) is exposed externally; WSO2 management/Publisher/DevPortal port `9443` MUST remain private/unexposed.
- **Strict Non-Root & Read-Only Containers:** Every application container runs as an explicit numeric non-root UID (`10001` for Java services, `101` for unprivileged Nginx, `802` `wso2carbon` for WSO2 APIM). `readOnlyRootFilesystem: true` + writable `/tmp` (`emptyDir`/`tmpfs`) applies strictly to the **6 Java microservices and the Nginx frontend** — NEVER WSO2 APIM (which writes continuously to `repository/{conf,deployment,logs,database}` and `tmp`).
- **Actuator Health Probes Everywhere:** Set `ENV MANAGEMENT_ENDPOINT_HEALTH_PROBES_ENABLED=true` in `services/Dockerfile` (in addition to `application.yml`) so `/actuator/health/readiness` and `/actuator/health/liveness` never return `404` outside Kubernetes (Docker Compose / ACA).
- **WSO2 APIM Ephemeral State, Sizing & Key Parity:** Provision `ca-wso2-apim` at `--cpu 1.5 --memory 3.0Gi` (never default `0.5/1Gi`). Support idempotent auto-bootstrap (`INVOX_AUTO_BOOTSTRAP=true`) so scale-to-zero cold starts automatically re-register the Asgardeo Out-of-Band Key Manager, `InvoxWebApp`, and all 8 APIs with rewritten backend URLs. Mount matching RSA key/keystore material (`apim-public.pem` extracted from APIM's active keystore, or a dedicated mounted PKCS12/JKS keystore) into `/run/secrets/certs/` across Compose, K8s, and ACA secret volumes so `X-JWT-Assertion` verification never mismatches or gets mangled by PowerShell multi-line quoting.
- **Zero Wildcard CORS:** Never allow `allow_origins = ["*"]`; production origin defaults to `https://invox-orpin.vercel.app` (parameterized via `CORS_ALLOWED_ORIGINS`).
- **Fail-Closed Super Admin Defaults:** `INVOX_SUPER_ADMIN_REQUIRE_SCOPES=true` and `INVOX_SUPER_ADMIN_ALLOW_EMAIL_BOOTSTRAP=false` in all container, K8s, and Azure configs.
- **CI Maven Compatibility:** Root `.gitignore` excludes `services/.mvn/wrapper/maven-wrapper.jar`; Dockerfiles and GitHub Actions MUST use `mvn` directly (`maven:3.9.9-eclipse-temurin-21-alpine` and Ubuntu runner `mvn` via `actions/setup-java@v4`), never relying on the git-ignored wrapper JAR.
- **Branch & Commit Discipline:** Work strictly on `feat/phase-5-devops-azure` with clean, atomic conventional commits; validate every artifact locally before committing.

---

## Review Focus

1. **Actuator probe `404` & Nginx read-only crash:** `/actuator/health/readiness` returns `404` outside Kubernetes unless `MANAGEMENT_ENDPOINT_HEALTH_PROBES_ENABLED=true`, and Nginx crashes under `readOnlyRootFilesystem: true` unless `pid /tmp/nginx.pid;` and all `*_temp_path /tmp/...;` directives are explicitly set. *Pinned in Task 1 static verification.*
2. **WSO2 entrypoint self-recursion, ephemeral state & key parity:** Copying our wrapper over `/home/wso2carbon/docker-entrypoint.sh` causes infinite recursion (must live at `/home/wso2carbon/invox-entrypoint.sh` and `exec /home/wso2carbon/docker-entrypoint.sh "$@"`); WSO2 APIM loses local H2/Synapse APIs on ACA scale-to-zero unless `INVOX_AUTO_BOOTSTRAP=true` re-publishes with rewritten backend URLs; APIM OOMs below `1.5 CPU / 3.0 GiB`; `apim-public.pem` must match APIM's signing keystore. *Pinned in Tasks 1 & 5 verification.*
3. **Compose `.env` portability & legacy `authService` drift:** Invoking `docker compose -f infra/docker/docker-compose.yml` resolves `.env` relative to `infra/docker/` unless services declare `env_file: [{ path: ../../.env, required: false }]`. *Pinned in Task 2 `docker compose config` verification from both repo root and `infra/docker/`.*
4. **K8s secret overwrite trap & missing SMTP/HTTPS egress:** Listing `secret-template.yaml` in `base/kustomization.yaml` overwrites live prod secrets on `kubectl apply -k overlays/prod` (keep unreferenced in `base/`; put dev secrets strictly in `overlays/local/`). `NetworkPolicy` must allow SMTP (`587`/`465` prod, `mailpit:1025` local) on `tenant-service` + `notification-pdf-service`, plus outbound HTTPS (`443`) for OIDC/JWKS. *Pinned in Task 3 `kubectl kustomize` render + automated invariant check.*
5. **Azure Postgres firewall, PowerShell PEM mangling, CI caches & full-stack warmup:** `deploy.ps1` must enable `AllowAzureServices` (`0.0.0.0`) + temporary caller-IP firewall rule cleaned in `finally`, and mount PEM secrets as ACA secret volumes at `/run/secrets/certs/` (zero raw multi-line CLI args). `deploy-azure.yml` uses Buildx GHA cache (`type=gha`). `warmup.ps1` wakes Postgres, `ca-wso2-apim` (until `401` confirms APIs published), AND all 6 internal backend JVMs via `az containerapp exec` readiness curls. *Pinned in Tasks 4 & 5 verification.*

---

## Tasks

### Task 1: Multi-Stage Non-Root Dockerfiles (Services, Frontend & WSO2 APIM Gateway)

**Files:**
- Remove: `services/customer-service/Dockerfile`, `services/customer-service/.dockerignore`, `services/product-service/Dockerfile`, `services/product-service/.dockerignore`, `services/tenant-service/Dockerfile`, `services/tenant-service/.dockerignore`
- Create: `services/Dockerfile`
- Create: `services/.dockerignore`
- Create: `frontend/Dockerfile`
- Create: `frontend/nginx.conf`
- Create: `frontend/.dockerignore`
- Create: `gateway/Dockerfile`
- Create: `gateway/invox-entrypoint.sh`
- Create: `gateway/bootstrap-apim.sh`
- Create: `gateway/.dockerignore`

**Interfaces:**
- Produces:
  - `services/Dockerfile` accepting `ARG SERVICE_NAME` (one of `tenant-service`, `customer-service`, `product-service`, `invoice-service`, `payment-service`, `notification-pdf-service`) and `ARG SERVER_PORT` (`8081`–`8086`), running as UID `10001:10001` with `ENV MANAGEMENT_ENDPOINT_HEALTH_PROBES_ENABLED=true` and `HEALTHCHECK` against `/actuator/health/readiness`.
  - `frontend/Dockerfile` accepting `VITE_ASGARDEO_BASE_URL`, `VITE_ASGARDEO_CLIENT_ID`, `VITE_ASGARDEO_SIGN_IN_REDIRECT_URL`, `VITE_ASGARDEO_SIGN_OUT_REDIRECT_URL`, `VITE_ASGARDEO_SCOPES`, `VITE_API_BASE_URL`, serving on port `8080` as UID `101` with `pid /tmp/nginx.pid;` + `*_temp_path /tmp/...;`, `/healthz`, and SPA fallback.
  - `gateway/Dockerfile` extending `wso2/wso2am:4.7.0` with wrapper installed at `/home/wso2carbon/invox-entrypoint.sh` (delegating to `exec /home/wso2carbon/docker-entrypoint.sh "$@"` — zero recursion), `CORS_ALLOWED_ORIGINS` runtime substitution, optional custom keystore override (`WSO2_KEYSTORE_PATH`), optional `INVOX_AUTO_BOOTSTRAP=true` background runner, and bundled `gateway/apis/*.yaml` + `gateway/bootstrap-apim.sh` (rewriting `servers[].url` and `x-wso2-production-endpoints` dynamically from `*_BACKEND_URL` env vars).

- [ ] **Step 1: Remove stale broken per-service Dockerfiles**
  Delete the 6 legacy files under `services/{customer,product,tenant}-service/{Dockerfile,.dockerignore}` that targeted Java 25 and single-module builds.
- [ ] **Step 2: Author `services/Dockerfile` and `services/.dockerignore`**
  Stage 1 (`maven:3.9.9-eclipse-temurin-21-alpine AS builder`): copy root `pom.xml` + all 7 module `pom.xml` files, run `mvn -B -pl invox-common-security,${SERVICE_NAME} -am dependency:go-offline`, copy `invox-common-security/src` and `${SERVICE_NAME}/src`, run `mvn -B -pl ${SERVICE_NAME} -am -DskipTests package`, extract single bootable JAR (excluding `*.original`) to `/build/app.jar`.
  Stage 2 (`eclipse-temurin:21-jre-alpine AS runtime`): create `invox` (`10001:10001`), copy `/build/app.jar`, set `ENV SERVER_PORT=${SERVER_PORT}`, `ENV MANAGEMENT_ENDPOINT_HEALTH_PROBES_ENABLED=true`, and `JAVA_OPTS="-XX:MaxRAMPercentage=70.0 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"`, `USER 10001:10001`, `HEALTHCHECK` via `wget`, `ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -Djava.io.tmpdir=/tmp -jar /app/app.jar"]`.
- [ ] **Step 3: Author `frontend/Dockerfile`, `frontend/nginx.conf`, and `frontend/.dockerignore`**
  Stage 1 (`node:20-alpine AS builder`): `npm ci`, bind `VITE_*` build args, `npm run build`.
  Stage 2 (`nginxinc/nginx-unprivileged:1.27-alpine`): copy full top-level `nginx.conf` (`/etc/nginx/nginx.conf`) setting `pid /tmp/nginx.pid;` and `client_body_temp_path`, `proxy_temp_path`, `fastcgi_temp_path`, `uwsgi_temp_path`, `scgi_temp_path` under `/tmp/` (so `readOnlyRootFilesystem: true` works cleanly), listening on `8080`, `/healthz`, SPA `try_files`, gzip, immutable `/assets/` cache, and security headers (`X-Content-Type-Options`, `X-Frame-Options`, `Referrer-Policy`, `Permissions-Policy`, CSP). Copy `dist/` owned by `101:101`, `USER 101`, `HEALTHCHECK` via `wget`.
- [ ] **Step 4: Author `gateway/Dockerfile`, `gateway/invox-entrypoint.sh`, `gateway/bootstrap-apim.sh`, and `gateway/.dockerignore`**
  Ensure LF line endings on `.sh` scripts. Copy `invox-entrypoint.sh` to `/home/wso2carbon/invox-entrypoint.sh` (NEVER overwriting `/home/wso2carbon/docker-entrypoint.sh`!) and end with `exec /home/wso2carbon/docker-entrypoint.sh "$@"`. Inside `invox-entrypoint.sh`: idempotently append `# --- INVOX HARDENED CONFIG ---` (with `CORS_ALLOWED_ORIGINS` rejecting `*`, optional custom `[keystore.primary]` when `WSO2_KEYSTORE_PATH` exists) to `deployment.toml`; if `INVOX_AUTO_BOOTSTRAP=true`, launch `bootstrap-apim.sh` in the background to wait for `:9443` and idempotently register the Asgardeo Out-of-Band Key Manager, `InvoxWebApp` + SPA key mapping, rewrite `servers[].url` + `x-wso2-production-endpoints` in temp copies of all 8 OpenAPI specs using `TENANT_BACKEND_URL`–`NOTIFICATION_BACKEND_URL`, and import/deploy/publish/subscribe all 8 APIs cleanly with zero hardcoded passwords.
- [ ] **Step 5: Verify Dockerfiles and shell scripts**
  Run static checks: verify all 7 module `pom.xml` paths in `services/Dockerfile`, verify `MANAGEMENT_ENDPOINT_HEALTH_PROBES_ENABLED=true`, verify `pid /tmp/nginx.pid` + all 5 `*_temp_path /tmp/` directives in `frontend/nginx.conf`, verify `invox-entrypoint.sh` does NOT overwrite `docker-entrypoint.sh`, verify LF line endings, and confirm zero `:9943` / wildcard CORS / hardcoded secrets.
- [ ] **Step 6: Commit**
  ```powershell
  git add services/ frontend/Dockerfile frontend/nginx.conf frontend/.dockerignore gateway/Dockerfile gateway/invox-entrypoint.sh gateway/bootstrap-apim.sh gateway/.dockerignore
  git commit -m "chore(docker): add hardened multi-stage Dockerfiles for services, SPA, and WSO2 APIM"
  ```

---

### Task 2: Local Full-Stack Docker Compose & PostgreSQL 6-Schema Bootstrap

**Files:**
- Create: `infra/docker/postgres-init/01-create-schemas.sql`
- Create: `infra/docker/docker-compose.yml`
- Modify: `docker-compose.yml` (replace stale `authService` definition with Compose `include: [infra/docker/docker-compose.yml]` so running `docker compose` from repo root or `infra/docker/` both work)

**Interfaces:**
- Consumes: `services/Dockerfile`, `frontend/Dockerfile`, `gateway/Dockerfile`, root `.env` / `.env.example`, `gateway/certs/{apim-public.pem,workspace-private.pem}`.
- Produces:
  - Default profile stack: `postgres` (`5432`), `mailpit` (`1025`/`8025`), `tenant-service` (`8081`), `customer-service` (`8082`), `product-service` (`8083`), `invoice-service` (`8084`), `payment-service` (`8085`), `notification-pdf-service` (`8086`).
  - Optional profiles: `--profile frontend` (`frontend` on `5173 -> 8080`) and `--profile gateway` (`wso2-apim` on `8243`, `8280`, `9443`).

- [ ] **Step 1: Author `infra/docker/postgres-init/01-create-schemas.sql`**
  Create schemas `tenant`, `customer`, `product`, `invoice`, `payment`, `notification` with `CREATE SCHEMA IF NOT EXISTS`.
- [ ] **Step 2: Author `infra/docker/docker-compose.yml`**
  Wire `postgres:16-alpine` (with healthcheck + `postgres-init` mount + named volume), `axllent/mailpit:v1.21`, all 6 microservices (building `../../services/Dockerfile`, declaring `env_file: [{ path: ../../.env, required: false }]` so both root and subdir invocations load `.env` while CI passes with no `.env`, internal DNS `DB_URL=jdbc:postgresql://postgres:5432/invox_db`, `TENANT_JWKS_URI=http://tenant-service:8081/.well-known/jwks.json`, `TENANT_SERVICE_URL=http://tenant-service:8081`, `INVOICE_SERVICE_URL=http://invoice-service:8084`, `SMTP_HOST=mailpit`, `SMTP_PORT=1025`, mounting `../../gateway/certs:/run/secrets/certs:ro`, `read_only: true`, `tmpfs: [/tmp]`, `security_opt: [no-new-privileges:true]`, healthchecks + `depends_on: service_healthy`), plus `frontend` (`profiles: [frontend]`, `read_only: true`, `tmpfs: [/tmp]`) and `wso2-apim` (`profiles: [gateway]`, writable filesystem, `mem_limit: 3g`, `INVOX_AUTO_BOOTSTRAP=true` with Docker internal `*_BACKEND_URL` env vars).
- [ ] **Step 3: Update root `docker-compose.yml`**
  Replace the obsolete `authService` Compose file with clean `include:` pointing to `infra/docker/docker-compose.yml` (verified by `docker compose config`).
- [ ] **Step 4: Verify Compose manifests offline**
  Run `docker compose -f infra/docker/docker-compose.yml --profile frontend --profile gateway config --quiet` AND `docker compose --profile frontend --profile gateway config --quiet` from repo root. Expected: both exit `0` with zero warnings/errors.
- [ ] **Step 5: Commit**
  ```powershell
  git add infra/docker/ docker-compose.yml
  git commit -m "chore(docker): replace legacy compose with 6-service stack, mailpit, and APIM profile"
  ```

---

### Task 3: Portable Kubernetes Kustomize Manifests (`base`, `local`, `prod`)

**Files:**
- Create: `infra/k8s/base/namespace.yaml`
- Create: `infra/k8s/base/configmap.yaml`
- Create: `infra/k8s/base/secret-template.yaml`
- Create: `infra/k8s/base/services.yaml` (Deployments + ClusterIP Services for all 6 microservices + frontend, or split cleanly into `backend-deployments.yaml`, `backend-services.yaml`, `frontend.yaml`)
- Create: `infra/k8s/base/network-policies.yaml`
- Create: `infra/k8s/base/hpa.yaml`
- Create: `infra/k8s/base/pdb.yaml`
- Create: `infra/k8s/base/kustomization.yaml`
- Create: `infra/k8s/overlays/local/postgres.yaml`
- Create: `infra/k8s/overlays/local/mailpit.yaml`
- Create: `infra/k8s/overlays/local/ingress.yaml`
- Create: `infra/k8s/overlays/local/patches.yaml`
- Create: `infra/k8s/overlays/local/kustomization.yaml`
- Create: `infra/k8s/overlays/prod/configmap-patch.yaml`
- Create: `infra/k8s/overlays/prod/ingress.yaml`
- Create: `infra/k8s/overlays/prod/kustomization.yaml`

**Interfaces:**
- Consumes: image names `ghcr.io/manusha-sathsara/invox-<service>` (`tenant-service`, `customer-service`, `product-service`, `invoice-service`, `payment-service`, `notification-pdf-service`, `frontend`), ports `8081`–`8086` & `8080`, Actuator probes `/actuator/health/liveness` & `/actuator/health/readiness`.
- Produces: two validated Kustomize targets (`infra/k8s/overlays/local` and `infra/k8s/overlays/prod`) consumed by `ci.yml`.

- [ ] **Step 1: Author `infra/k8s/base/` manifests**
  Enforce on every Deployment (6 Java services + Nginx frontend): `runAsNonRoot: true`, numeric `runAsUser`/`runAsGroup`, `seccompProfile: RuntimeDefault`, `allowPrivilegeEscalation: false`, `readOnlyRootFilesystem: true`, `capabilities: { drop: [ALL] }`, `/tmp` `emptyDir` (`sizeLimit: 128Mi`), `startupProbe`/`readinessProbe`/`livenessProbe`, bounded resource requests/limits, `envFrom` ConfigMap + Secret (`invox-secrets`) + Secret volume mount `/run/secrets/certs` (PEM keys). Keep `secret-template.yaml` **unreferenced** in `base/kustomization.yaml` (documentation template only!) so `kubectl apply -k overlays/prod` NEVER overwrites live production secrets. Author strict default-deny + least-privilege `NetworkPolicy` rules allowing: ingress/gateway → services, downstream services → `tenant-service:8081`, `payment-service`/`notification-pdf-service` → `invoice-service:8084`, services → Postgres (`5432`) + DNS (`53`), **SMTP (`587`/`465`) egress on `tenant-service` and `notification-pdf-service`**, and **HTTPS (`443`) egress** for OIDC/JWKS lookups. Include HPA (`invoice-service`, `notification-pdf-service`) and PDB manifests (referenced cleanly from `overlays/prod` so `local` stays single-replica lightweight!).
- [ ] **Step 2: Author `infra/k8s/overlays/local/`**
  Add in-cluster `postgres` (`postgres:16-alpine` + 6-schema init ConfigMap), `mailpit`, local `Ingress` (`invox.local`), `local-secrets.yaml` (dev-only non-prod Secret kept strictly outside `base/`), `network-policy-mailpit.yaml` (allowing `tenant-service` and `notification-pdf-service` egress to `mailpit:1025`), `imagePullPolicy: IfNotPresent`, and local dev ConfigMap overrides.
- [ ] **Step 3: Author `infra/k8s/overlays/prod/`**
  Patch images to `ghcr.io/manusha-sathsara/invox-*`, include `hpa.yaml` + `pdb.yaml`, patch `invox-config` for external TLS PostgreSQL (`sslmode=require`), `FRONTEND_URL=https://invox-orpin.vercel.app`, fail-closed super admin flags, and production TLS `Ingress` template (referencing pre-provisioned External Secrets / Key Vault `invox-secrets`).
- [ ] **Step 4: Render & verify invariants with `kubectl kustomize`**
  Run `kubectl kustomize infra/k8s/overlays/local` and `kubectl kustomize infra/k8s/overlays/prod`, verify exit code `0`, and run a PowerShell assertion check on the rendered YAML verifying:
  - `overlays/local` contains `postgres`, `mailpit`, and dev `Secret/invox-secrets`; `overlays/prod` contains NO `postgres`, NO `mailpit`, NO `Secret/invox-secrets` (`CHANGE_ME` overwrite impossible!), and includes `HorizontalPodAutoscaler` + `PodDisruptionBudget`.
  - Every `Deployment` sets `runAsNonRoot: true`, `readOnlyRootFilesystem: true`, `allowPrivilegeEscalation: false`, and `readinessProbe` + `livenessProbe`.
  - `NetworkPolicy` covers SMTP (`587`/`465` in prod, `1025` in local) on both `tenant-service` and `notification-pdf-service`, plus HTTPS (`443`).
  - Zero real secrets or `:9943` strings appear in rendered output.
- [ ] **Step 5: Commit**
  ```powershell
  git add infra/k8s/
  git commit -m "chore(k8s): add hardened Kustomize base, local, and prod manifests with NetworkPolicies"
  ```

---

### Task 4: GitHub Actions CI/CD Pipelines & Dependabot

**Files:**
- Create: `.github/workflows/ci.yml`
- Create: `.github/workflows/security.yml`
- Create: `.github/workflows/deploy-azure.yml`
- Create: `.github/dependabot.yml`

**Interfaces:**
- Consumes: `services/pom.xml`, `frontend/package.json`, `infra/docker/docker-compose.yml`, `infra/k8s/overlays/{local,prod}`, `services/Dockerfile`, `frontend/Dockerfile`, `gateway/Dockerfile`.
- Produces: automated PR/push validation (`ci.yml`), secret/vuln/misconfig scanning (`security.yml`), OIDC Azure Container Apps delivery (`deploy-azure.yml`), and weekly dependency PRs (`dependabot.yml`).

- [ ] **Step 1: Author `.github/workflows/ci.yml`**
  Triggers: `push` to `main`, `pull_request` to `main`, `workflow_dispatch`. Concurrency group cancelling stale PR runs. Least-privilege `permissions: contents: read`.
  Jobs:
  1. `backend-verify`: Java 21 Temurin + Maven cache, runs `mvn -B verify` in `services/`.
  2. `frontend-verify`: Node 20 + npm cache (`frontend/package-lock.json`), runs `npm ci`, `npm run typecheck`, `npm run build` in `frontend/`.
  3. `infra-validate`: validates `docker compose -f infra/docker/docker-compose.yml --profile frontend --profile gateway config --quiet`, renders `kubectl kustomize` on `overlays/local` & `overlays/prod`, installs `kubeconform` and runs `kubeconform -strict -summary` on both rendered outputs, and runs a Docker Buildx build-only check (`push: false`) for `tenant-service` and `frontend`.
- [ ] **Step 2: Author `.github/workflows/security.yml`**
  Triggers: `push`/`pull_request` to `main`, weekly `cron` (`0 3 * * 1`), `workflow_dispatch`.
  Jobs:
  1. `gitleaks`: downloads official Gitleaks v8.21.2 release binary (100% free, no paid `GITLEAKS_LICENSE` needed) and scans the repo cleanly (`gitleaks detect --source . --redact --verbose`).
  2. `trivy-fs`: `aquasecurity/trivy-action@0.28.0` scanning `vuln,secret,misconfig` at `CRITICAL,HIGH` (fail on CRITICAL misconfig/secret; report table cleanly).
  3. `frontend-audit`: `npm ci` + `npm audit --omit=dev --audit-level=high` in `frontend/`.
- [ ] **Step 3: Author `.github/workflows/deploy-azure.yml`**
  Triggers: `workflow_dispatch` (with `image_tag` / `deploy_gateway` inputs) and `push.tags: ['v*']`. Minimal `permissions: contents: read, packages: write, id-token: write`.
  Jobs:
  1. `build-and-push`: logs into `ghcr.io` using `GITHUB_TOKEN`, builds & pushes matrix of all 6 microservices (`services/Dockerfile`, with Buildx GHA layer cache `cache-from: type=gha,scope=invox-services` and `cache-to: type=gha,mode=max,scope=invox-services` so Maven dependencies are cached once instead of 6x) + optional `gateway` (`gateway/Dockerfile`) tagged with immutable `sha-<short>` and `latest` (and release tag if tagged).
  2. `deploy-aca`: uses GitHub Environment `production`, logs into Azure via OIDC (`azure/login@v2` with `AZURE_CLIENT_ID`, `AZURE_TENANT_ID`, `AZURE_SUBSCRIPTION_ID` — zero static secrets), updates all 6 backend ACA apps + optional `ca-wso2-apim` in `rg-invox-demo`, and verifies gateway readiness.
- [ ] **Step 4: Author `.github/dependabot.yml`**
  Weekly grouped schedules for `maven` (`/services`), `npm` (`/frontend`), `docker` (`/services`, `/frontend`, `/gateway`), and `github-actions` (`/`).
- [ ] **Step 5: Verify YAML syntax and workflow invariants**
  Parse all 4 YAML files (using Node/Python/PowerShell YAML validation) to confirm valid syntax, zero hardcoded secrets, zero `GITLEAKS_LICENSE` dependency, and exact matching service/file paths.
- [ ] **Step 6: Commit**
  ```powershell
  git add .github/workflows/ .github/dependabot.yml
  git commit -m "ci: add build/test, Gitleaks/Trivy security, Dependabot, and OIDC Azure deploy workflows"
  ```

---

### Task 5: Azure `$100` Edu Deployment, Budget Alert & Hibernate/Warmup/Teardown Scripts

**Files:**
- Create: `infra/azure/setup-budget.ps1`
- Create: `infra/azure/deploy.ps1`
- Create: `infra/azure/hibernate.ps1`
- Create: `infra/azure/warmup.ps1`
- Create: `infra/azure/teardown.ps1`
- Create: `infra/azure/README.md`

**Interfaces:**
- Consumes: GHCR images `ghcr.io/manusha-sathsara/invox-<service>:latest`, `gateway/certs/{apim-public.pem,workspace-private.pem}` (or PEM env vars / Azure secrets), Asgardeo org `invox`, Vercel frontend origin `https://invox-orpin.vercel.app`.
- Produces: Single Resource Group `rg-invox-demo` (`southeastasia` default), `$20/$50/$80` consumption budgets, Azure PostgreSQL Flexible Server (`Standard_B1ms`), ACA Environment `cae-invox-demo`, 6 internal scale-to-zero Container Apps + 1 external `ca-wso2-apim` Container App (`target-port 8280`, `9443` unexposed).

- [ ] **Step 1: Author `infra/azure/setup-budget.ps1`**
  Accepts `-AlertEmail`, `-ResourceGroup` (`rg-invox-demo`), `-BudgetAmount` (`100`), creates Azure Consumption Budget notifications at 20% (`$20`), 50% (`$50`), and 80% (`$80`) via `az consumption budget create` (with clear fallback CLI instructions if Student subscription restricts API budget creation, pointing to Portal Cost Management).
- [ ] **Step 2: Author `infra/azure/deploy.ps1`**
  Idempotent script checking `az` login + subscription, creating `rg-invox-demo`, PostgreSQL Flexible Server (`Standard_B1ms`, PG 16, 32 GiB, TLS required) + `invox_db`, adding `AllowAzureServices` (`0.0.0.0–0.0.0.0`) firewall rule + temporary caller-IP rule (always deleted inside `finally`) to execute `01-create-schemas.sql`, creating Log Analytics + ACA Environment (`cae-invox-demo`), generating or verifying RSA key/keystore parity (`apim-public.pem` matching APIM's mounted keystore + `workspace-private.pem`), deploying all 6 backend apps (`--ingress internal`, `minReplicas: 0`, `maxReplicas: 1`) using generated temp ACA YAML specs (cleaned in `finally`) that mount PEM secrets as ACA Secret volumes at `/run/secrets/certs/` (zero PowerShell multi-line CLI mangling and zero echoed secrets!), deploying `ca-wso2-apim` explicitly at **`--cpu 1.5 --memory 3.0Gi`** (`--ingress external --target-port 8280`, `minReplicas: 0`, `maxReplicas: 1`, `INVOX_AUTO_BOOTSTRAP=true`, `CORS_ALLOWED_ORIGINS=https://invox-orpin.vercel.app`, internal backend URLs wired to each backend Container App FQDN), and printing the exact Vercel `VITE_API_BASE_URL` and Asgardeo callback update steps.
- [ ] **Step 3: Author `infra/azure/hibernate.ps1`, `infra/azure/warmup.ps1`, and `infra/azure/teardown.ps1`**
  - `hibernate.ps1`: stops PostgreSQL Flexible Server (`az postgres flexible-server stop`) and confirms all ACA apps are pinned to `min-replicas 0`; prints explicit warning that Azure automatically restarts stopped Postgres Flexible Servers after 7 days (so re-run `hibernate.ps1` weekly or run `teardown.ps1` once done with demos).
  - `warmup.ps1`: starts Postgres Flexible Server if stopped (`az postgres flexible-server start`), waits for `Ready`, wakes `ca-wso2-apim` until `GET <gateway>/api/v1/tenants/my-workspaces` returns `401` (proving APIM booted AND `bootstrap-apim.sh` published all 8 APIs!), AND wakes all 6 internal backend JVMs cleanly via `az containerapp exec` on `ca-wso2-apim` curling each internal `/actuator/health/readiness` until all 6 return `200`, before printing `"Demo ready!"`.
  - `teardown.ps1`: requires `-ConfirmDelete` switch (or typing `rg-invox-demo` interactively) before invoking `az group delete --name rg-invox-demo --yes --no-wait` so billing stops completely.
- [ ] **Step 4: Author `infra/azure/README.md`**
  Concise quick-reference linking the 5 scripts in lifecycle order.
- [ ] **Step 5: Verify all 5 PowerShell scripts via PowerShell AST parser**
  Run `[System.Management.Automation.Language.Parser]::ParseFile(...)` across every `infra/azure/*.ps1` script and assert `0` parse errors + zero hardcoded passwords/emails.
- [ ] **Step 6: Commit**
  ```powershell
  git add infra/azure/
  git commit -m "chore(azure): add $100 Edu ACA deployment, budget alert, hibernate, warmup, and teardown scripts"
  ```

---

### Task 6: Final Documentation Overhaul, Roadmap Sync & Repo Cleanup

**Files:**
- Create: `docs/local-development.md`
- Create: `docs/azure-deployment-and-cost.md`
- Rewrite: `README.md`
- Modify: `docs/roadmap.md`
- Modify: `docs/architecture-overview.md` (add Phase 5 container/Azure deployment topology note if missing)
- Delete (untracked local cleanup): `d:\dev\Invox\.superpowers\sdd\phase-2\`

**Interfaces:**
- Consumes: All Phase 0–5 deliverables, exact service ports (`8081`–`8086`), `https://invox-orpin.vercel.app`, `infra/docker/docker-compose.yml`, `infra/k8s/`, `.github/workflows/`, `infra/azure/`.
- Produces: Interview-ready root `README.md` and complete operational guides in `docs/`.

- [ ] **Step 1: Author `docs/local-development.md`**
  Beginner-friendly guide covering prerequisites (Java 21, Node 20, Docker Desktop, `kubectl`, `gh`), native local run (`start-local-services.ps1` + Vite + local APIM), Docker Compose run (with Mailpit UI on `:8025` and optional `--profile frontend`/`--profile gateway`), and local KinD/Docker Desktop Kubernetes (`kubectl apply -k infra/k8s/overlays/local`).
- [ ] **Step 2: Author `docs/azure-deployment-and-cost.md`**
  Realistic `$100` Azure for Students cost table (ACA Consumption free grant, Postgres `B1ms`, Vercel `$0`, GHCR `$0`), installing `az` CLI on Windows (`winget install Microsoft.AzureCLI`), GitHub OIDC Federated Credential setup for `deploy-azure.yml`, step-by-step lifecycle (`setup-budget.ps1` → `deploy.ps1` → `warmup.ps1` → `hibernate.ps1` → `teardown.ps1`), the 7-day Postgres auto-restart caveat, and updating Vercel env vars (`VITE_API_BASE_URL`) + Asgardeo Authorized Redirect URLs/Allowed Origins for `https://invox-orpin.vercel.app`.
- [ ] **Step 3: Rewrite root `README.md` and update `docs/roadmap.md` + `docs/architecture-overview.md`**
  Replace the obsolete pre-Phase-0 root `README.md` (which still referenced Java 25, `user-service`, `authService`, M2M SCIM, and Tailwind 3) with an accurate, concise, interview-ready README featuring: Option A zero-trust + 2-layer Super Admin architecture diagram, 6-service port matrix (`8081`–`8086`), async `SKIP LOCKED` PDF/email queue summary, quickstarts (Docker Compose / native / K8s / Azure), live UI link (`https://invox-orpin.vercel.app`), and `/docs` index. Mark Phase 3 & Phase 5 complete in `docs/roadmap.md`.
- [ ] **Step 4: Clean up stale untracked `.superpowers/sdd/phase-2/` directory & run full Phase 5 verification sweep**
  Remove `d:\dev\Invox\.superpowers\sdd\phase-2\` on disk, verify `git grep -i "gmail\.com" -- docs/ services/ frontend/src/ infra/ .github/ gateway/` = `0` matches, verify `git grep "9943" -- infra/ .github/ gateway/ docs/azure-deployment-and-cost.md` = `0` matches, re-run `docker compose config`, `kubectl kustomize` on `local` & `prod`, PowerShell AST checks, frontend `typecheck` + `build`, and Maven verify (if Java files untouched, confirm clean build status).
- [ ] **Step 5: Commit**
  ```powershell
  git add README.md docs/
  git commit -m "docs: rewrite README, add local-dev and Azure cost guides, and mark Phase 5 complete"
  ```

---

## Execution Verification Checklist (Pre-PR)

- [ ] `docker compose -f infra/docker/docker-compose.yml --profile frontend --profile gateway config --quiet` → exit `0`
- [ ] `docker compose --profile frontend --profile gateway config --quiet` (from repo root) → exit `0`
- [ ] `kubectl kustomize infra/k8s/overlays/local` → exit `0` (includes `postgres` & `mailpit`, all Deployments hardened non-root)
- [ ] `kubectl kustomize infra/k8s/overlays/prod` → exit `0` (excludes `postgres` & `mailpit`, includes HPA & PDB, `ghcr.io` images)
- [ ] All 4 `.github/` YAML files parse cleanly with zero syntax errors
- [ ] All 5 `infra/azure/*.ps1` scripts parse with 0 PowerShell AST errors
- [ ] Zero personal emails, zero plaintext secrets, zero `:9943` Hyper-V port hacks, zero wildcard CORS in tracked repo files
- [ ] Whole-branch independent code review (`pro` subagent) completed and all critical/important findings resolved before opening PR into `main`
