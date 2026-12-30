# Setup Guide: Asgardeo Free Tier (`invox`) + WSO2 API Manager 4.7.0

Click-by-click guide tailored to your **Asgardeo Free Tier** organization (`invox`, UUID `22172b67-301b-46c1-9e10-4f3cf63e79b5`) and local **WSO2 APIM 4.7.0** (`D:\dev\wso2am-4.7.0`).

> **Why no `apim-km-asgardeo` JAR or M2M secret is needed:** Under Option A (ADR-005 / ADR-006), Asgardeo Free Tier only authenticates users via OIDC/PKCE. Workspaces, roles, and invitations live in PostgreSQL inside `tenant-service`. WSO2 APIM validates Asgardeo JWTs using an **Out-of-Band (OOB) External Key Manager** pointing at Asgardeo's public JWKS URL — zero paid B2B sub-orgs, zero SCIM 2.0, zero M2M client secrets.

---

## Step 1 — Urgent Security Cleanup (Do This First)

1. Switch to your legacy **`pixelaura`** org in [Asgardeo Console](https://console.asgardeo.io/) and **rotate or delete** the M2M application secret that was historically committed to `reset-environment.ps1` (repo is `PUBLIC`).
2. Switch back to **`invox`** (`22172b67-301b-46c1-9e10-4f3cf63e79b5`).
3. Optional tidy-up inside `invox` → **Applications**: delete unused test apps (`Invox23`, `invoxtest`, `Tenant-Provisioning-Service`, `Tenant-Provisioning-Service_1`). Keep only **`React frontend`** (`ngkzdr_MqLyTWSyjV6kh4xyB29wa`).

---

## Step 2 — Configure `React frontend` SPA in Asgardeo (`invox`)

1. Open **Applications** → **`React frontend`** (`ngkzdr_MqLyTWSyjV6kh4xyB29wa`).
2. **Protocol** tab:
   - **Grant Types:** `Code` (PKCE checked / public client — **no client secret**).
   - **Authorized redirect URLs:** `http://localhost:5173/callback` *(add your Azure Static Web Apps URL later, e.g., `https://<app>.azurestaticapps.net/callback`)*.
   - **Allowed origins:** `http://localhost:5173` *(add exact Azure origin later — never `*`)*.
   - **Access Token Type:** **CRITICAL — change from `Opaque` to `JWT`!** *(If left `Opaque`, WSO2 APIM cannot validate the token offline via JWKS.)*
   - Save changes.
3. **User Attributes** tab:
   - Ensure **`email`** and **`profile`** (given name / family name) are checked as requested/returned attributes (`email` is required for DB-backed team invitations!).
4. **User Management → Self Registration** (optional for signup testing):
   - Verify self-registration is enabled so new users can create accounts on the Asgardeo hosted login screen.
5. Copy `frontend/.env.example` → `frontend/.env` (already pre-filled with `invox` and `ngkzdr_MqLyTWSyjV6kh4xyB29wa`).

---

## Step 3 — Harden Local WSO2 APIM 4.7.0 (`deployment.toml`)

Open `D:\dev\wso2am-4.7.0\repository\conf\deployment.toml` and merge the sections from [gateway/deployment.toml.template](file:///d:/dev/Invox/gateway/deployment.toml.template):

1. **`[apim.jwt]` — MUST set `encoding = "base64url"`!**
   ```toml
   [apim.jwt]
   enable = true
   encoding = "base64url"
   generator_impl = "org.wso2.carbon.apimgt.keymgt.token.JWTGenerator"
   claim_dialect = "http://wso2.org/claims"
   header = "X-JWT-Assertion"
   signing_algorithm = "SHA256withRSA"
   enable_user_claims = true
   ```
   > **Gotcha:** WSO2 APIM defaults `encoding` to standard `base64` (`+`, `/`, `=`), which **fails** strict RFC 7515 parsing in Nimbus JOSE (`invox-common-security`).
2. **`[apim.cors]` — lock origin & allow custom Invox headers!**
   Replace `allow_origins = "*"` with `allow_origins = ["http://localhost:5173"]` and add `"X-Workspace-Token"`, `"Idempotency-Key"`, `"X-Correlation-Id"`, `"If-None-Match"` to `allow_headers`.
3. **Add `[[apim.jwt.issuer]]`:**
   ```toml
   [[apim.jwt.issuer]]
   name = "https://api.asgardeo.io/t/invox/oauth2/token"
   [apim.jwt.issuer.jwks]
   url = "https://api.asgardeo.io/t/invox/oauth2/jwks"
   ```
4. Start WSO2 APIM:
   ```powershell
   D:\dev\wso2am-4.7.0\bin\api-manager.bat
   ```
   Wait until `https://localhost:9443/admin` and `https://localhost:8243` are listening.

---

## Step 4 — Add Asgardeo as Out-of-Band Key Manager in APIM Admin

1. Open `https://localhost:9443/admin` (accept self-signed local cert).
2. Go to **Key Managers** → **Add Key Manager**:
   - **Name:** `AsgardeoInvox`
   - **Display Name:** `Asgardeo (invox)`
   - **Key Manager Type:** `Custom` / **Out-of-Band** (no DCR endpoint needed!)
   - **Well-known URL:** `https://api.asgardeo.io/t/invox/oauth2/token/.well-known/openid-configuration` → click **Import**
   - **Issuer:** `https://api.asgardeo.io/t/invox/oauth2/token`
   - **JWKS Endpoint (Certificates → JWKS):** `https://api.asgardeo.io/t/invox/oauth2/jwks`
   - Leave **Client Registration Endpoint** and **Scope Management Endpoint** blank (zero M2M secret required!).
3. Click **Add**.

---

## Step 5 — Import the 6 OpenAPI Specs into APIM Publisher

Open `https://localhost:9443/publisher` → **Create API → Import OpenAPI** for each file in `gateway/apis/`:

| OpenAPI file | APIM Context | Backend URL |
|---|---|---|
| `tenant-api.yaml` | `/api/v1/tenants` | `http://localhost:8081/api/v1/tenants` |
| `customer-api.yaml` | `/api/v1/customers` | `http://localhost:8082/api/v1/customers` |
| `product-api.yaml` | `/api/v1/products` | `http://localhost:8083/api/v1/products` |
| `invoice-api.yaml` | `/api/v1/invoices` | `http://localhost:8084/api/v1/invoices` |
| `payment-api.yaml` | `/api/v1/payments` | `http://localhost:8085/api/v1/payments` |
| `notification-pdf-api.yaml` | `/api/v1/invoice-pdf` *(PDF routes)* & `/api/v1/notifications` *(DLQ/emails)* | `http://localhost:8086/api/v1/invoices` & `http://localhost:8086/api/v1/notifications` |

For **each** API:
- Under **Runtime → CORS Configuration**, confirm allowed origin matches `http://localhost:5173` and custom headers include `X-Workspace-Token`, `Idempotency-Key`, `X-Correlation-Id`, `If-None-Match`.
- Under **Subscriptions**, pick `Unlimited` (or create a throttled tier like `100/min` for rate-limit testing).
- Under **Deploy**, deploy to **Default** Gateway.
- Under **Lifecycle**, click **Publish**.

> **Important (`X-Workspace-Token` forwarding):** WSO2 APIM forwards custom headers like `X-Workspace-Token`, `Idempotency-Key`, and `X-Correlation-Id` to backend services untouched. Do NOT strip them in mediation policies.

---

## Step 6 — Export Public Certs & Generate Local Workspace Signing Key

```powershell
# 1. Export WSO2 APIM's PUBLIC cert (NO private key) -> gateway/certs/apim-public.pem (git-ignored)
$env:WSO2_KEYSTORE_PASSWORD = "<your-local-apim-keystore-password>"
.\scripts\export-apim-cert.ps1

# 2. Generate tenant-service's local RSA-2048 private key -> gateway/certs/workspace-private.pem (git-ignored)
.\scripts\generate-workspace-keys.ps1
```

Populate root `.env` from `.env.example` with your local `DB_PASSWORD`, plus:
```properties
APIM_JWT_ISSUER=wso2.org/products/am
APIM_ASSERTION_PUBLIC_KEY_PATH=d:/dev/Invox/gateway/certs/apim-public.pem
WORKSPACE_TOKEN_PRIVATE_KEY_PATH=d:/dev/Invox/gateway/certs/workspace-private.pem
TENANT_JWKS_URI=http://localhost:8081/.well-known/jwks.json
```
*(Verify the exact `iss` value inside a decoded `X-JWT-Assertion` token on your first live call — WSO2 APIM emits `wso2.org/products/am` by default.)*

---

## Step 7 — Start Services & Run Smoke Verification

Start PostgreSQL (ensure database `invox_db` exists) and each service with `./mvnw.cmd -pl <service> spring-boot:run -Dspring-boot.run.profiles=local-dev` (or via Docker Compose in Phase 5), then run:

```powershell
.\scripts\smoke-test-gateway.ps1 -IncludeGateway -AllowSelfSigned
```

Expected: all 6 readiness checks `200`, all 6 unauthenticated API checks `401`, `tenant-service` `/.well-known/jwks.json` `200`, and APIM Gateway unauthenticated check `401`/`403`.

*(Also verify live PostgreSQL `V1__init.sql` × 6, `customer-service` search with `q=null`, `SKIP LOCKED`, `ON CONFLICT ... RETURNING`, and `.\reset-environment.ps1` once PostgreSQL credentials are loaded in your shell.)*
