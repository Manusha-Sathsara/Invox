# Setup Guide: Asgardeo Free Tier (`invox`) + WSO2 API Manager 4.7.0

Click-by-click guide tailored to your **Asgardeo Free Tier** organization (`invox`, UUID `22172b67-301b-46c1-9e10-4f3cf63e79b5`) and local **WSO2 APIM 4.7.0** (`D:\dev\wso2am-4.7.0`).

> **Why no M2M secret or paid B2B sub-orgs are needed:** Under Option A (ADR-005 / ADR-006), Asgardeo Free Tier only authenticates users via OIDC/PKCE. Workspaces, roles, and invitations live in PostgreSQL inside `tenant-service`. WSO2 APIM validates Asgardeo JWTs using an **Out-of-Band (OOB) Custom Key Manager** pointing at Asgardeo's public JWKS URL — zero paid B2B sub-orgs, zero SCIM 2.0, zero M2M client secrets.

---

## Step 1 — Configure `React frontend` SPA in Asgardeo (`invox`)

1. Open [Asgardeo Console](https://console.asgardeo.io/) → confirm org **`invox`** (`22172b67-301b-46c1-9e10-4f3cf63e79b5`).
2. Open **Applications** → **`React frontend`** (`ngkzdr_MqLyTWSyjV6kh4xyB29wa`).
3. **Protocol** tab:
   - **Allowed grant types:** `Code`, `Refresh Token` (PKCE **Mandatory**, public client — **no client secret**).
   - **Authorized redirect URLs:** `http://localhost:5173/callback` and `http://localhost:5173` *(add your Azure Static Web Apps URLs later)*.
   - **Allowed origins:** `http://localhost:5173` *(add exact Azure origin later — never `*`)*.
   - **Access Token → Token type:** **CRITICAL — set to `JWT`!** *(If left `Opaque`, WSO2 APIM cannot validate the token offline via JWKS.)*
   - **Access Token → Access Token Attributes:** **CRITICAL — add `email`, `email_verified`, `given_name`, `family_name`, and `roles`!** *(Attributes added on the User Attributes tab only go into the ID token; adding them here embeds them into the JWT Access Token so WSO2 APIM forwards them verbatim in `X-JWT-Assertion`.)*
   - Click **Update**.
4. **User Attributes** tab:
   - Ensure **`Email`** and **`Profile`** scopes are checked, and **Subject** is set to **User ID** (`userid`, Public).
   - Click **Update**.
5. **Self-Registration, Auto-Login & Mandatory Email Verification (Customer & Invitee Onboarding):**
   - Go to **Flows → Self Registration** (or **Login & Registration → User Onboarding → Self Registration**).
   - Toggle **Self Registration = ON** so new business owners and invited teammates can create their own Asgardeo accounts from the sign-in screen.
   - **CRITICAL — keep Account Verification (Email Verification / OTP) = ON!** *(Without email verification, an attacker could register another person's email address to hijack pending workspace invitations or local-dev bootstrap rules.)*
   - **CRITICAL — enable Auto Login after Self Registration** (click the gear icon on the Flow's **End** node / Self Registration settings → **Auto Login = ON** and click **Publish**). Always start sign-up via Invox's single **Continue to Sign In** button → Asgardeo's **Sign up** link so Asgardeo preserves `React frontend`'s `redirect_uri=http://localhost:5173/callback` instead of redirecting to `myaccount.asgardeo.io`.
6. **Platform Super Admin Role & API Resource Scopes (2-Layer RBAC):**
   - Go to **API Resources → New API Resource**:
     - **Identifier:** `invox-platform-admin` · **Name:** `Invox Platform Admin API`
     - Add two scopes: `invox:admin:read` (read platform metrics, workspace directory, audit logs) and `invox:admin:manage` (suspend/reactivate workspaces).
   - Open **Applications → `React frontend` → API Authorization → Authorize an API Resource**:
     - Select **`Invox Platform Admin API`**, check both `invox:admin:read` and `invox:admin:manage`, and ensure **RBAC** is enabled so Asgardeo only mints those scopes for users holding an authorized role.
   - Go to **User Management → Roles → New Role**:
     - **Name:** `InvoxSuperAdmin` (Audience: `Application` → `React frontend`, or `Organization`).
     - Attach permissions `invox:admin:read` and `invox:admin:manage`.
     - Assign **only** dedicated Invox company platform operator accounts to `InvoxSuperAdmin` (never mix with customer workspace accounts — `tenant-service` enforces strict separation of duties with `403 PLATFORM_OPERATOR_RESTRICTED`).
   - *(Note: Regular customer logins only request `openid profile email` and never see admin scopes. When an `InvoxSuperAdmin` signs in through the same single **Continue to Sign In** button, `/callback` automatically runs a 1-shot SSO elevation into `/admin` with an anti-loop guard.)*
7. Copy `frontend/.env.example` → `frontend/.env`.

---

## Step 2 — Harden Local WSO2 APIM 4.7.0 (`deployment.toml`)

Back up `D:\dev\wso2am-4.7.0\repository\conf\deployment.toml` and merge [gateway/deployment.toml.template](file:///d:/dev/Invox/gateway/deployment.toml.template):

1. **`[apim.jwt]` & `[apim.jwt.gateway_generator]` — MUST emit RFC 7515 Base64URL!**
   ```toml
   [apim.jwt]
   enable = true
   encoding = "base64url"
   header = "X-JWT-Assertion"
   signing_algorithm = "SHA256withRSA"
   enable_user_claims = true
   enable_base64_padding = false
   encode_x5t_without_padding = true

   [apim.jwt.gateway_generator]
   impl = "org.wso2.carbon.apimgt.common.gateway.jwtgenerator.APIMgtGatewayUrlSafeJWTGeneratorImpl"
   ```
   > **Gotcha:** For self-contained external JWTs (Asgardeo), APIM 4.7.0's Gateway uses `APIMgtGatewayJWTGeneratorImpl` by default, which encodes standard Base64 (`+`, `/`, `=`) and fails Nimbus JOSE parsing. Switching `[apim.jwt.gateway_generator].impl` to `APIMgtGatewayUrlSafeJWTGeneratorImpl` fixes this cleanly.
2. **`[apim.cors]` — lock origins & allow custom Invox headers!**
   Replace `allow_origins = "*"` with `allow_origins = ["http://localhost:5173", "https://localhost:9443"]`, add `"X-Workspace-Token"`, `"Idempotency-Key"`, `"X-Correlation-Id"`, `"If-None-Match"` to `allow_headers`, and expose `["ETag", "X-Correlation-Id", "Content-Disposition"]`.
3. Start WSO2 APIM:
   ```powershell
   D:\dev\wso2am-4.7.0\bin\api-manager.bat
   ```
   Wait until ports `9443` and `8243` are listening.

---

## Step 3 — Add Asgardeo as Out-of-Band Key Manager in APIM Admin

1. Open `https://localhost:9443/admin` (accept self-signed local cert; default local credentials `admin` / `admin`).
2. Go to **Key Managers** → **Add Key Manager**:
   - **Name:** `AsgardeoInvox`
   - **Display Name:** `Asgardeo (invox)`
   - **Key Manager Type:** `Custom`
   - **Well-known URL:** `https://api.asgardeo.io/t/invox/oauth2/token/.well-known/openid-configuration` → click **Import**
   - **Issuer:** `https://api.asgardeo.io/t/invox/oauth2/token`
   - **Certificates → JWKS:** `https://api.asgardeo.io/t/invox/oauth2/jwks`
   - **Consumer Key Claim URI:** `azp` *(matches Asgardeo's built-in `AsgardeoConnectorConfiguration`)*
   - **Scopes Claim URI:** `scope`
   - **Enable Token Validation:** ON; **Enable OAuth App Creation / Token Generation / Map OAuth Apps:** leave **Out-of-Band** (blank DCR/Client Registration URL — zero M2M secret required!).
3. Click **Add**.

---

## Step 4 — Publish Invox APIs & Subscribe `React frontend` (OOB Key Mapping)

### 4A. Import & Publish the 8 Gateway APIs (`https://localhost:9443/publisher`)

Run `.\scripts\publish-apim-apis.ps1 -AllowSelfSigned -UpdateOpenApi` (with `WSO2_ADMIN_USER` & `WSO2_ADMIN_PASSWORD` set), or click **Create API → Import OpenAPI** for each spec in `gateway/apis/`:

| OpenAPI file | APIM Context | Version | Default Version? | Backend Endpoint |
|---|---|---|---|---|
| `tenant-api.yaml` | `/api/v1/tenants` | `1.0.0` | **Yes** | `http://localhost:8081/api/v1/tenants` |
| `admin-api.yaml` | `/api/v1/admin` | `1.0.0` | **Yes** | `http://localhost:8081/api/v1/admin` |
| `customer-api.yaml` | `/api/v1/customers` | `1.0.0` | **Yes** | `http://localhost:8082/api/v1/customers` |
| `product-api.yaml` | `/api/v1/products` | `1.0.0` | **Yes** | `http://localhost:8083/api/v1/products` |
| `invoice-api.yaml` | `/api/v1/invoices` | `1.0.0` | **Yes** | `http://localhost:8084/api/v1/invoices` |
| `payment-api.yaml` | `/api/v1/payments` | `1.0.0` | **Yes** | `http://localhost:8085/api/v1/payments` |
| `invoice-pdf-api.yaml` | `/api/v1/invoice-pdf` | `1.0.0` | **Yes** | `http://localhost:8086/api/v1/invoices` |
| `notification-api.yaml` | `/api/v1/notifications` | `1.0.0` | **Yes** | `http://localhost:8086/api/v1/notifications` |

For **each** API:
- **Portal Configurations → Basic Info** (or **Runtime**): enable **Make this the Default Version** so `https://localhost:8243/api/v1/tenants/...` routes cleanly without `/1.0.0` in the path.
- **API Configurations → Runtime → Application Level Security**: ensure **OAuth2** is enabled and **Key Manager** includes `Asgardeo (invox)` (or `All`).
- **Portal Configurations → Subscriptions**: select `Unlimited` (or a throttled tier such as `Bronze` / `100PerMin`).
- **Deploy → Deployments**: deploy revision to **Default** Gateway.
- **Publish → Lifecycle**: click **Publish**.

### 4B. Map `React frontend` Client ID in Developer Portal (`https://localhost:9443/devportal`)

Because Asgardeo is an Out-of-Band Key Manager, WSO2 APIM needs to know that tokens with `azp = ngkzdr_MqLyTWSyjV6kh4xyB29wa` belong to an authorized Application subscribed to your APIs:

1. Open `https://localhost:9443/devportal` and sign in (`admin` / `admin`).
2. Go to **Applications → Add New Application** → create **`InvoxWebApp`** (Quota: `Unlimited`).
3. Open **`InvoxWebApp` → Production Keys → Asgardeo (invox)** → click **Provide Existing OAuth Keys**:
   - **Consumer Key:** `ngkzdr_MqLyTWSyjV6kh4xyB29wa`
   - **Consumer Secret:** *(leave blank or enter a placeholder if the UI requires non-empty — APIM never uses it for token validation)*
   - Click **Provide**.
4. Go to **`InvoxWebApp` → Subscriptions → Subscribe APIs** and subscribe to all 8 Invox APIs (`Unlimited` locally; bounded Business Plan such as `Silver`/`Gold` before production).

---

## Step 5 — Export Public Certs, Generate Workspace Key & Configure `.env`

```powershell
# 1. Export WSO2 APIM's PUBLIC cert (NO private key) -> gateway/certs/apim-public.pem (git-ignored)
$env:WSO2_KEYSTORE_PASSWORD = "<your-local-apim-keystore-password>"
.\scripts\export-apim-cert.ps1

# 2. Generate tenant-service's local RSA-2048 private key -> gateway/certs/workspace-private.pem (git-ignored)
.\scripts\generate-workspace-keys.ps1
```

Populate root `.env` from `.env.example` with your local `DB_PASSWORD`, plus:
```properties
APIM_ASSERTION_ISSUER=wso2.org/products/am
APIM_ASSERTION_PUBLIC_KEY_PATH=d:/dev/Invox/gateway/certs/apim-public.pem
WORKSPACE_TOKEN_PRIVATE_KEY_PATH=d:/dev/Invox/gateway/certs/workspace-private.pem
TENANT_JWKS_URI=http://localhost:8081/.well-known/jwks.json
```

---

## Step 6 — Start Services & Run Smoke Verification

Start PostgreSQL (ensure database `invox_db` exists) and each service (`8081`–`8086`), then run:

```powershell
.\scripts\smoke-test-gateway.ps1 -IncludeGateway -AllowSelfSigned
```

Expected: all 6 readiness checks `200`, all 6 unauthenticated API checks `401`, `tenant-service` `/.well-known/jwks.json` `200`, and APIM Gateway unauthenticated check `401`/`403`.
