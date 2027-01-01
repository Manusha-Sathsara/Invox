# Invox — Azure `$100` Edu Deployment & Cost-Protection Guide

This guide walks through deploying Invox onto an **Azure for Students (`$100` credit)** subscription with near-`$0` idle burn using **Azure Container Apps (scale-to-zero)**, **Azure Database for PostgreSQL Flexible Server (`Standard_B1ms`)**, **Vercel Free** (frontend), and **GHCR Free** (public container registry).

> **Design Decision:** See `ADR-008` in [decisions.md](decisions.md) for why Azure Container Apps (`minReplicas: 0`) beats AKS (~`$80–$180/mo`) on a `$100` student budget.

---

## 1. Realistic Monthly Cost Breakdown (`$100` Credit Budget)

| Component | Azure / Cloud SKU | Active Cost | Hibernated Cost | Notes |
| :--- | :--- | :--- | :--- | :--- |
| **React SPA Frontend** | Vercel Hobby (Free) | **`$0/mo`** | **`$0/mo`** | Already live at `https://invox-orpin.vercel.app` (or Azure Static Web Apps Free) |
| **Container Registry** | GitHub Container Registry (GHCR) | **`$0/mo`** | **`$0/mo`** | Free unlimited pulls/storage for public repositories |
| **Identity Provider** | Asgardeo by WSO2 (Free Tier) | **`$0/mo`** | **`$0/mo`** | Option A dual-token auth requires zero paid B2B sub-orgs or SCIM M2M |
| **6 Backend Microservices** | Azure Container Apps (Consumption, `minReplicas: 0`) | ~`$0–$2/mo` | **`$0/mo`** | First 180k vCPU-s, 360k GiB-s & 2M requests/mo are free; scales to 0 when idle |
| **WSO2 APIM 4.7.0 Gateway** | Azure Container Apps (`1.5 vCPU / 3.0 GiB`, `minReplicas: 0`) | ~`$1–$4/mo` | **`$0/mo`** | Billed per-second only while awake during live demos (~`$0.06/hr` active) |
| **PostgreSQL 16 Database** | Azure PostgreSQL Flexible Server (`Standard_B1ms`, 32 GiB) | ~`$12–$16/mo` | ~`$3.70/mo` (storage only) | Running `hibernate.ps1` stops DB compute billing (`$0/hr` compute) |
| **Log Analytics** | Pay-as-you-go (30-day retention) | ~`$0–$1/mo` | **`$0/mo`** | First 5 GB/mo ingestion free |
| **Estimated Total** | Single RG `rg-invox-demo` | **~`$15–$22/mo`** | **~`$4/mo`** | Well inside `$100` Edu credit for a 1–3 month showcase window |

---

## 2. Prerequisites & Installing Azure CLI

1. **Install Azure CLI on Windows:**
   ```powershell
   winget install Microsoft.AzureCLI
   ```
   Restart PowerShell and verify:
   ```powershell
   az version
   az login
   az account show --output table
   ```
2. **Publish Container Images to GHCR:**
   Run the **Deploy — Build GHCR Images & Update Azure Container Apps** GitHub Action (`.github/workflows/deploy-azure.yml`) once with `deploy_gateway: true` — or build & push manually to `ghcr.io/<your-github-username-lowercase>/invox-*` and confirm packages are set to **Public** under your GitHub profile → Packages.
3. **Prepare RSA Signing Keys (`gateway/certs/`):**
   - `workspace-private.pem`: generated via `.\scripts\generate-workspace-keys.ps1`
   - `apim-public.pem`: MUST match the signing keystore used by `ca-wso2-apim`!
     - **Option A (Fastest Demo):** Export from WSO2 APIM 4.7.0's bundled `wso2carbon.jks` (`.\scripts\export-apim-cert.ps1`).
     - **Option B (Production-Hardened — Recommended):** Generate a dedicated PKCS12 keystore so you do NOT sign tokens with WSO2's publicly known default `wso2carbon.jks` key:
       ```powershell
       keytool -genkeypair -alias invox-apim -keyalg RSA -keysize 2048 -storetype PKCS12 `
         -keystore gateway\certs\invox-apim.p12 -validity 365 -dname "CN=invox-apim,O=Invox"
       keytool -exportcert -rfc -alias invox-apim -storetype PKCS12 `
         -keystore gateway\certs\invox-apim.p12 -file gateway\certs\apim-public.pem
       ```
       When `gateway\certs\invox-apim.p12` is present, `deploy.ps1` automatically base64-encodes it into an ACA Secret (`WSO2_KEYSTORE_B64`), which `gateway/invox-entrypoint.sh` configures as `[keystore.primary]`.

---

## 3. Step-by-Step Deployment Lifecycle

### Step 1: Set `$20` / `$50` / `$80` Budget Alerts FIRST
Always protect your credit before creating compute:
```powershell
.\infra\azure\setup-budget.ps1 -AlertEmail "you@example.com" -BudgetAmount 100
```
*(If your Azure for Students offer restricts API budget creation, the script prints the exact 3-click Azure Portal steps under **Cost Management + Billing → Budgets**.)*

### Step 2: Provision Everything Into `rg-invox-demo`
```powershell
.\infra\azure\deploy.ps1 `
  -Location "southeastasia" `
  -PgServerName "invox-pg-demo-01" `
  -FrontendOrigin "https://invox-orpin.vercel.app"
```
*(Pass `-SmtpHost "smtp.gmail.com" -SmtpUsername "<sender>" -MailFrom "<sender>"` to enable live Gmail SMTP delivery for invitations and PDF invoice emails; the script prompts securely for passwords via `SecureString` without echoing them.)*

What `deploy.ps1` automates securely:
- Creates Resource Group `rg-invox-demo` and PostgreSQL 16 Flexible Server (`Standard_B1ms`).
- Adds `AllowAzureServices` (`0.0.0.0`) firewall rule + a temporary caller-IP rule (deleted inside `finally {}`) to bootstrap all 6 schemas (`01-create-schemas.sql`).
- Deploys all 6 backend microservices as **internal-only** Container Apps (`minReplicas: 0`, `maxReplicas: 1`), mounting `apim-public.pem` (and `workspace-private.pem` on `ca-tenant` ONLY) via **ACA Secret volumes at `/run/secrets/certs/`** — preventing PowerShell multi-line PEM mangling.
- Deploys `ca-wso2-apim` at **`1.5 vCPU / 3.0 GiB`** (`minReplicas: 0`), exposing **ONLY gateway port `8280`** externally behind Azure's managed HTTPS TLS while keeping WSO2 management/Publisher/DevPortal port **`9443` strictly private**. Sets `INVOX_AUTO_BOOTSTRAP=true` so every scale-to-zero cold start automatically re-publishes all 8 APIs pointed at the internal ACA FQDNs.

### Step 3: Wire Vercel & Asgardeo to Your Live Gateway URL
`deploy.ps1` prints your Gateway HTTPS URL (e.g., `https://ca-wso2-apim.<env-domain>.southeastasia.azurecontainerapps.io`):
1. **Vercel → Project Settings → Environment Variables:**
   - `VITE_API_BASE_URL` = `https://<your-ca-wso2-apim-fqdn>`
   - `VITE_ASGARDEO_SIGN_IN_REDIRECT_URL` = `https://invox-orpin.vercel.app/callback`
   - `VITE_ASGARDEO_SIGN_OUT_REDIRECT_URL` = `https://invox-orpin.vercel.app`
   - Redeploy Vercel so Vite picks up the production gateway URL.
2. **Asgardeo Console (`invox` org → `React frontend` → Protocol):**
   - Add `https://invox-orpin.vercel.app/callback` to **Authorized Redirect URLs** (keep `http://localhost:5173/callback` for local dev).
   - Add `https://invox-orpin.vercel.app` to **Allowed Origins**.

### Step 4: Warm Up Before Any Interview or Live Demo
Because WSO2 APIM + 6 Spring Boot JVMs scale to `0` when idle (~90–120s cold start), run this 2–3 minutes before a demo:
```powershell
.\infra\azure\warmup.ps1 -PgServerName "invox-pg-demo-01"
```
`warmup.ps1`:
1. Starts PostgreSQL Flexible Server (if hibernated) and waits for `Ready`.
2. Polls `https://<gw-fqdn>/api/v1/tenants/my-workspaces` until HTTP **`401`** confirms WSO2 APIM finished booting **and** `bootstrap-apim.sh` published all 8 APIs.
3. Runs internal readiness pings from inside `ca-wso2-apim` (`az containerapp exec`) to all 6 backend apps (`/actuator/health/readiness`) until every JVM returns `200`.

### Step 5: Hibernate Between Demos (Near-`$0` Sleep)
```powershell
.\infra\azure\hibernate.ps1 -PgServerName "invox-pg-demo-01"
```
> **Important Azure 7-Day Auto-Restart Caveat:** Azure automatically restarts stopped PostgreSQL Flexible Servers after **7 consecutive days**. While keeping the demo active across a month, re-run `hibernate.ps1` once a week — or run `teardown.ps1` once you no longer need live cloud hosting.

### Step 6: Permanent Teardown (Zero Billing)
When your demo period ends, remove the entire resource group in one command:
```powershell
.\infra\azure\teardown.ps1
```

---

## 4. Configuring GitHub Actions OIDC (`deploy-azure.yml`)

`.github/workflows/deploy-azure.yml` uses **GitHub OIDC Federated Identity Credentials** (`azure/login@v2`) — zero static Azure client secrets stored in GitHub!

```powershell
# 1. Create an Entra ID App Registration + Service Principal scoped ONLY to rg-invox-demo
$subId = (az account show --query id -o tsv).Trim()
$tenantId = (az account show --query tenantId -o tsv).Trim()
$appId = (az ad app create --display-name "invox-github-oidc" --query appId -o tsv).Trim()
az ad sp create --id $appId --output none
az role assignment create --assignee $appId --role Contributor `
  --scope "/subscriptions/$subId/resourceGroups/rg-invox-demo" --output none

# 2. Trust GitHub Actions OIDC tokens from your repository's 'production' environment
$fedCred = @{
  name      = "github-production-env"
  issuer    = "https://token.actions.githubusercontent.com"
  subject   = "repo:Manusha-Sathsara/Invox:environment:production"
  audiences = @("api://AzureADTokenExchange")
} | ConvertTo-Json -Compress
az ad app federated-credential create --id $appId --parameters $fedCred --output none
```

Then in GitHub → **Settings → Environments → `production` → Environment secrets**, add:
- `AZURE_CLIENT_ID` = `$appId`
- `AZURE_TENANT_ID` = `$tenantId`
- `AZURE_SUBSCRIPTION_ID` = `$subId`
