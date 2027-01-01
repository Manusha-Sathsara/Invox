# Invox — Local Development Guide

This guide covers all three ways to run Invox locally:
1. **Native Local Mode** (fastest edit/debug loop on Windows/macOS/Linux using host PostgreSQL + local WSO2 APIM 4.7.0)
2. **Docker Compose Mode** (one-command containerized stack with PostgreSQL 16, Mailpit SMTP inbox, all 6 services, and optional containerized SPA & WSO2 APIM)
3. **Local Kubernetes Mode** (KinD or Docker Desktop Kubernetes using Kustomize `overlays/local` for `$0`)

---

## 1. Prerequisites

| Tool | Required For | Version / Install |
| :--- | :--- | :--- |
| **Java 21+ JDK** | Native backend build | Eclipse Temurin 21+ (`java -version`) |
| **Node.js 20+ & npm** | Frontend SPA dev/build | `node -v` / `npm -v` |
| **PostgreSQL 16+** | Native backend mode | Local PostgreSQL with database `invox_db` |
| **Docker Desktop** | Compose & K8s modes | Docker 24+ with Compose v2 (`docker compose version`) |
| **kubectl** | Local Kubernetes mode | Bundled with Docker Desktop (`kubectl version --client`) |
| **WSO2 APIM 4.7.0** | Native gateway mode | Or run via Docker Compose `--profile gateway` |

---

## 2. One-Time Local Keys & Environment Setup

### 2.1 Generate Dual-Token RSA Keys
Invox uses offline RS256 verification for both `X-JWT-Assertion` (from WSO2 APIM) and `X-Workspace-Token` (from `tenant-service`):

```powershell
# 1. Generate tenant-service workspace signing keypair (git-ignored under gateway/certs/)
.\scripts\generate-workspace-keys.ps1

# 2. Export WSO2 APIM's public signing certificate to gateway/certs/apim-public.pem
.\scripts\export-apim-cert.ps1 -ApimHome "D:\dev\wso2am-4.7.0"
```

### 2.2 Configure Root `.env` and Frontend `frontend/.env`
```powershell
Copy-Item .env.example .env
Copy-Item frontend\.env.example frontend\.env
```

Fill in `DB_PASSWORD`, `WORKSPACE_TOKEN_PRIVATE_KEY_PATH`, and `APIM_ASSERTION_PUBLIC_KEY_PATH` in root `.env`.
Never commit `.env` or `gateway/certs/*.pem` — both are protected by `.gitignore`.

---

## 3. Mode A — Native Local Development (Fastest Iteration)

1. **Build & test all 7 Maven modules** (`invox-common-security` + 6 services):
   ```powershell
   cd services
   .\mvnw.cmd clean verify
   ```
2. **Start all 6 microservices (`8081`–`8086`):**
   ```powershell
   cd d:\dev\Invox
   .\scripts\start-local-services.ps1
   ```
3. **Start WSO2 API Manager 4.7.0** (see [setup-asgardeo-and-apim.md](setup-asgardeo-and-apim.md) for initial setup and API publishing via `scripts/publish-apim-apis.ps1`).
4. **Start the React SPA (`http://localhost:5173`):**
   ```powershell
   cd frontend
   npm install
   npm run dev
   ```
5. **Run the automated smoke test** (checks all 6 `/actuator/health/readiness` probes, fail-closed `401` guards, `/.well-known/jwks.json`, and WSO2 APIM Gateway):
   ```powershell
   .\scripts\smoke-test-gateway.ps1 -IncludeGateway -AllowSelfSigned
   ```

---

## 4. Mode B — Docker Compose (Containerized Full Stack)

The canonical Compose stack lives in [`infra/docker/docker-compose.yml`](../infra/docker/docker-compose.yml), with a root [`docker-compose.yml`](../docker-compose.yml) wrapper using Compose `include:`.

### Default Stack (PostgreSQL 16 + Mailpit + 6 Microservices)
```powershell
# Ensure DB_PASSWORD is set in root .env, and gateway/certs/*.pem exist
docker compose up -d --build
```
- **6 PostgreSQL schemas** (`tenant`, `customer`, `product`, `invoice`, `payment`, `notification`) are created automatically by [`infra/docker/postgres-init/01-create-schemas.sql`](../infra/docker/postgres-init/01-create-schemas.sql).
- **Mailpit SMTP Web UI:** open `http://localhost:8025` to inspect workspace invitation emails and styled HTML + PDF invoice emails with zero real SMTP credentials required.

### Full Stack Including Containerized SPA & WSO2 APIM 4.7.0
Requires at least 4–6 GB RAM allocated to Docker Desktop and `WSO2_ADMIN_USER` / `WSO2_ADMIN_PASSWORD` in `.env`:

```powershell
docker compose --profile frontend --profile gateway up -d --build
```
- WSO2 APIM (`gateway/Dockerfile`) boots on standard Linux ports (`8280` HTTP gateway, `8243` HTTPS gateway, `9443` management) and automatically runs `gateway/bootstrap-apim.sh` to register the Asgardeo Key Manager, map `InvoxWebApp`, rewrite OpenAPI backend URLs to Docker DNS (`http://tenant-service:8081`, etc.), and publish all 8 APIs.
- Containerized React SPA runs as unprivileged Nginx (`UID 101`, `read_only: true`) at `http://localhost:5173`.

### Validate Compose Offline (Without Starting Containers)
```powershell
docker compose --profile frontend --profile gateway config --quiet
```

### Tear Down
```powershell
docker compose --profile frontend --profile gateway down      # preserves Postgres volume
docker compose --profile frontend --profile gateway down -v   # wipes Postgres volume cleanly
```

---

## 5. Mode C — Local Kubernetes (KinD / Docker Desktop)

All Kubernetes workloads enforce `restricted` Pod Security Standards (`runAsNonRoot: true`, numeric UIDs, `readOnlyRootFilesystem: true`, `allowPrivilegeEscalation: false`, `capabilities.drop: [ALL]`, `/tmp` `emptyDir`) and default-deny `NetworkPolicy` rules.

```powershell
# 1. Inspect rendered manifests locally (works with zero cluster running)
kubectl kustomize infra/k8s/overlays/local
kubectl kustomize infra/k8s/overlays/prod

# 2. Build local container images
foreach ($svc in @(
  @{n="tenant-service"; p=8081}, @{n="customer-service"; p=8082},
  @{n="product-service"; p=8083}, @{n="invoice-service"; p=8084},
  @{n="payment-service"; p=8085}, @{n="notification-pdf-service"; p=8086}
)) {
  docker build --build-arg SERVICE_NAME=$($svc.n) --build-arg SERVER_PORT=$($svc.p) -t "invox-$($svc.n):latest" -f services/Dockerfile services
}
docker build -t invox-frontend:latest -f frontend/Dockerfile frontend

# 3. Apply the local overlay (includes in-cluster Postgres 16 + Mailpit + dev Secret)
kubectl apply -k infra/k8s/overlays/local

# 4. Inject your real local PEM certs into invox-certs
kubectl -n invox create secret generic invox-certs --dry-run=client -o yaml `
  --from-file=apim-public.pem=gateway/certs/apim-public.pem `
  --from-file=workspace-private.pem=gateway/certs/workspace-private.pem | kubectl apply -f -

# 5. Check pod readiness
kubectl -n invox get pods
```

---

## 6. Resetting Local Database State
To wipe all business rows across all 6 schemas while preserving Flyway migration history:
```powershell
.\reset-environment.ps1
# Or drop and recreate all 6 schemas cleanly:
.\reset-environment.ps1 -DropSchemas
```
