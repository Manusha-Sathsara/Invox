# Provision Invox on Azure Container Apps (scale-to-zero) + Azure Database for PostgreSQL Flexible Server (Standard_B1ms).
# Designed for the $100 Azure for Students / Edu credit inside a single Resource Group (rg-invox-demo).
#
# Key security & reliability properties:
# - Zero hardcoded secrets (prompts via SecureString or reads local certs without printing)
# - Multi-line PEM secrets are mounted as ACA Secret volumes at /run/secrets/certs/ (zero PowerShell quoting issues)
# - PostgreSQL Flexible Server enables AllowAzureServices (0.0.0.0) + cleans up temporary caller IP rule in finally
# - Only WSO2 APIM port 8280 is exposed externally behind ACA TLS; management port 9443 stays private
# - WSO2 APIM explicitly sized to 1.5 vCPU / 3.0 GiB with INVOX_AUTO_BOOTSTRAP=true for scale-to-zero recovery
param(
    [string]$ResourceGroup = "rg-invox-demo",
    [string]$Location = "southeastasia",
    [string]$AcaEnvName = "cae-invox-demo",
    [string]$LogWorkspaceName = "log-invox-demo",
    [string]$PgServerName = "invox-pg-demo",
    [string]$DbName = "invox_db",
    [string]$DbAdminUser = "invoxadmin",
    [SecureString]$DbAdminPassword,
    [string]$Wso2AdminUser = "admin",
    [SecureString]$Wso2AdminPassword,
    [string]$GhcrOwner = "manusha-sathsara",
    [string]$ImageTag = "latest",
    [string]$FrontendOrigin = "https://invox-orpin.vercel.app",
    [string]$AsgardeoOrg = "invox",
    [string]$AsgardeoClientId = "ngkzdr_MqLyTWSyjV6kh4xyB29wa",
    [string]$CertsDir = (Join-Path (Split-Path (Split-Path $PSScriptRoot -Parent) -Parent) "gateway\certs"),
    [SecureString]$Wso2KeystorePassword,
    [string]$SmtpHost = "",
    [int]$SmtpPort = 587,
    [string]$SmtpUsername = "",
    [SecureString]$SmtpPassword,
    [string]$MailFrom = "no-reply@invox.local",
    [switch]$SkipGateway
)

$ErrorActionPreference = "Stop"

function ConvertFrom-SecureStringPlain([SecureString]$Secret) {
    if ($null -eq $Secret) { return "" }
    $bstr = [System.Runtime.InteropServices.Marshal]::SecureStringToBSTR($Secret)
    try { return [System.Runtime.InteropServices.Marshal]::PtrToStringUni($bstr) }
    finally { [System.Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
}

# PowerShell 5.1-safe native az helpers (prevent stderr 2>$null NativeCommandError under Stop)
function Invoke-AzProbe([string[]]$AzArgs) {
    $prev = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        & az @AzArgs *>$null
        return ($LASTEXITCODE -eq 0)
    } finally {
        $ErrorActionPreference = $prev
    }
}

function Invoke-AzQuery([string[]]$AzArgs) {
    $prev = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $out = & az @AzArgs 2>$null
        if ($LASTEXITCODE -ne 0) { return $null }
        return ($out -join "`n").Trim()
    } finally {
        $ErrorActionPreference = $prev
    }
}

function Format-YamlBlock([string]$Text, [int]$Indent = 10) {
    $pad = " " * $Indent
    $normalized = $Text.Replace("`r`n", "`n").TrimEnd("`n")
    $lines = $normalized -split "`n"
    return ($lines | ForEach-Object { "$pad$_" }) -join "`n"
}

function Escape-YamlSingle([string]$Value) {
    return "'" + $Value.Replace("'", "''") + "'"
}

if (-not (Get-Command az -ErrorAction SilentlyContinue)) {
    Write-Host "Azure CLI (az) is required. Install via: winget install Microsoft.AzureCLI" -ForegroundColor Red
    exit 1
}

$accountJson = Invoke-AzQuery @("account", "show", "--output", "json")
if ([string]::IsNullOrWhiteSpace($accountJson)) {
    Write-Host "Not signed in to Azure CLI. Run 'az login' first." -ForegroundColor Red
    exit 1
}
$account = $accountJson | ConvertFrom-Json

$ownerLower = $GhcrOwner.ToLowerInvariant()
$repoRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$initSqlPath = Join-Path $repoRoot "infra\docker\postgres-init\01-create-schemas.sql"

# Validate required RSA key files (must match APIM's active signing keystore!)
$apimPubPath = Join-Path $CertsDir "apim-public.pem"
$wsPrivPath = Join-Path $CertsDir "workspace-private.pem"
if (-not (Test-Path $apimPubPath) -or -not (Test-Path $wsPrivPath)) {
    Write-Host "Missing RSA key material in '$CertsDir'." -ForegroundColor Red
    Write-Host "Run scripts/generate-workspace-keys.ps1 and scripts/export-apim-cert.ps1 first so apim-public.pem matches APIM's signing keystore." -ForegroundColor Yellow
    exit 1
}

$apimPubPem = [System.IO.File]::ReadAllText($apimPubPath)
$wsPrivPem = [System.IO.File]::ReadAllText($wsPrivPath)

if (-not $DbAdminPassword) {
    $DbAdminPassword = Read-Host -Prompt "Enter PostgreSQL admin password (min 12 chars, mixed case + digits)" -AsSecureString
}
$dbPassPlain = ConvertFrom-SecureStringPlain $DbAdminPassword
if ($dbPassPlain.Length -lt 8) {
    Write-Host "PostgreSQL password must be at least 8 characters." -ForegroundColor Red
    exit 1
}

$wso2PassPlain = ""
if (-not $SkipGateway) {
    if (-not $Wso2AdminPassword) {
        $Wso2AdminPassword = Read-Host -Prompt "Enter WSO2 APIM admin password (for internal bootstrap)" -AsSecureString
    }
    $wso2PassPlain = ConvertFrom-SecureStringPlain $Wso2AdminPassword
}

$smtpPassPlain = ConvertFrom-SecureStringPlain $SmtpPassword
$mailEnabled = if ([string]::IsNullOrWhiteSpace($SmtpHost)) { "false" } else { "true" }

# 1. Ensure Container Apps CLI extension and providers
Write-Host "`n=== 1. Ensuring Azure CLI containerapp extension & Resource Group '$ResourceGroup' ===" -ForegroundColor Cyan
[void](Invoke-AzProbe @("extension", "add", "--name", "containerapp", "--upgrade", "--only-show-errors"))
az group create --name $ResourceGroup --location $Location --output none
if ($LASTEXITCODE -ne 0) { exit 1 }

# 2. Provision PostgreSQL Flexible Server (Standard_B1ms burstable, TLS + Azure Services access)
Write-Host "`n=== 2. Provisioning Azure PostgreSQL Flexible Server '$PgServerName' (Standard_B1ms) ===" -ForegroundColor Cyan
if (-not (Invoke-AzProbe @("postgres", "flexible-server", "show", "--resource-group", $ResourceGroup, "--name", $PgServerName, "--output", "none"))) {
    az postgres flexible-server create `
        --resource-group $ResourceGroup `
        --name $PgServerName `
        --location $Location `
        --admin-user $DbAdminUser `
        --admin-password $dbPassPlain `
        --sku-name Standard_B1ms `
        --tier Burstable `
        --version 16 `
        --storage-size 32 `
        --public-access 0.0.0.0 `
        --yes `
        --output none
    if ($LASTEXITCODE -ne 0) { exit 1 }
} else {
    Write-Host "PostgreSQL server '$PgServerName' already exists; ensuring it is running..." -ForegroundColor Gray
    az postgres flexible-server start --resource-group $ResourceGroup --name $PgServerName --output none
}

$pgFqdn = (az postgres flexible-server show --resource-group $ResourceGroup --name $PgServerName --query fullyQualifiedDomainName -o tsv).Trim()
az postgres flexible-server db create --resource-group $ResourceGroup --server-name $PgServerName --database-name $DbName --output none

# Enable Azure Services firewall rule so Container Apps can connect over TLS
az postgres flexible-server firewall-rule create `
    --resource-group $ResourceGroup `
    --name $PgServerName `
    --rule-name AllowAzureServices `
    --start-ip-address 0.0.0.0 `
    --end-ip-address 0.0.0.0 `
    --output none

# Bootstrap all 6 schemas via temporary caller-IP firewall rule (always cleaned up in finally)
$psql = Get-Command psql -ErrorAction SilentlyContinue
if ($psql -and (Test-Path $initSqlPath)) {
    Write-Host "Bootstrapping 6 PostgreSQL schemas via temporary caller-IP firewall rule..." -ForegroundColor Cyan
    $callerIp = (Invoke-RestMethod -Uri "https://api.ipify.org" -TimeoutSec 10).Trim()
    $tempRule = "AllowDeployRunner"
    try {
        az postgres flexible-server firewall-rule create `
            --resource-group $ResourceGroup `
            --name $PgServerName `
            --rule-name $tempRule `
            --start-ip-address $callerIp `
            --end-ip-address $callerIp `
            --output none
        $env:PGPASSWORD = $dbPassPlain
        & $psql.Source "host=$pgFqdn port=5432 dbname=$DbName user=$DbAdminUser sslmode=require" -v ON_ERROR_STOP=1 -f $initSqlPath
        if ($LASTEXITCODE -ne 0) { throw "Schema bootstrap SQL failed." }
    } finally {
        $env:PGPASSWORD = $null
        [void](Invoke-AzProbe @("postgres", "flexible-server", "firewall-rule", "delete", "--resource-group", $ResourceGroup, "--name", $PgServerName, "--rule-name", $tempRule, "--yes", "--output", "none"))
    }
} else {
    Write-Host "psql not on PATH — Flyway (create-schemas: true) will initialize schemas on service startup." -ForegroundColor Gray
}

# 3. Log Analytics + Container Apps Environment
Write-Host "`n=== 3. Creating Log Analytics Workspace & ACA Environment '$AcaEnvName' ===" -ForegroundColor Cyan
$lawId = Invoke-AzQuery @("monitor", "log-analytics", "workspace", "show", "--resource-group", $ResourceGroup, "--workspace-name", $LogWorkspaceName, "--query", "customerId", "-o", "tsv")
if ([string]::IsNullOrWhiteSpace($lawId)) {
    az monitor log-analytics workspace create `
        --resource-group $ResourceGroup `
        --workspace-name $LogWorkspaceName `
        --location $Location `
        --retention-time 30 `
        --output none
    if ($LASTEXITCODE -ne 0) { exit 1 }
    $lawId = (az monitor log-analytics workspace show --resource-group $ResourceGroup --workspace-name $LogWorkspaceName --query customerId -o tsv).Trim()
}
$lawKey = (az monitor log-analytics workspace get-shared-keys --resource-group $ResourceGroup --workspace-name $LogWorkspaceName --query primarySharedKey -o tsv).Trim()

if (-not (Invoke-AzProbe @("containerapp", "env", "show", "--resource-group", $ResourceGroup, "--name", $AcaEnvName, "--output", "none"))) {
    az containerapp env create `
        --resource-group $ResourceGroup `
        --name $AcaEnvName `
        --location $Location `
        --logs-workspace-id $lawId `
        --logs-workspace-key $lawKey `
        --output none
    if ($LASTEXITCODE -ne 0) { exit 1 }
}

$envId = (az containerapp env show --resource-group $ResourceGroup --name $AcaEnvName --query id -o tsv).Trim()
$envDomain = (az containerapp env show --resource-group $ResourceGroup --name $AcaEnvName --query properties.defaultDomain -o tsv).Trim()
$dbJdbcUrl = "jdbc:postgresql://${pgFqdn}:5432/${DbName}?sslmode=require"

function Deploy-ContainerAppFromYaml([string]$AppName, [string]$YamlContent) {
    $tmpFile = Join-Path ([System.IO.Path]::GetTempPath()) ("invox-aca-" + $AppName + "-" + [Guid]::NewGuid().ToString("N") + ".yaml")
    try {
        [System.IO.File]::WriteAllText($tmpFile, $YamlContent, (New-Object System.Text.UTF8Encoding($false)))
        if (Invoke-AzProbe @("containerapp", "show", "--resource-group", $ResourceGroup, "--name", $AppName, "--output", "none")) {
            az containerapp update --resource-group $ResourceGroup --name $AppName --yaml $tmpFile --output none
        } else {
            az containerapp create --resource-group $ResourceGroup --name $AppName --yaml $tmpFile --output none
        }
        if ($LASTEXITCODE -ne 0) { throw "Failed deploying Container App '$AppName'." }
        Write-Host "  [READY] $AppName (minReplicas=0, maxReplicas=1)" -ForegroundColor Green
    } finally {
        if (Test-Path $tmpFile) { Remove-Item $tmpFile -Force -ErrorAction SilentlyContinue }
    }
}

# 4. Deploy all 6 internal scale-to-zero backend microservices (PEMs mounted via ACA Secret volume)
Write-Host "`n=== 4. Deploying 6 Internal Scale-to-Zero Microservices ===" -ForegroundColor Cyan
Write-Host "  NOTE: Ensure ghcr.io/$ownerLower/invox-* packages are marked Public in GitHub Packages (default is Private) so ACA can pull anonymously." -ForegroundColor Gray

$backendDefs = @(
    @{ App = "ca-tenant";           Service = "tenant-service";           Port = 8081; Cpu = "0.5"; Memory = "1.0Gi"; IncludeWsKey = $true;  IncludeSmtp = $true  },
    @{ App = "ca-customer";         Service = "customer-service";         Port = 8082; Cpu = "0.5"; Memory = "1.0Gi"; IncludeWsKey = $false; IncludeSmtp = $false },
    @{ App = "ca-product";          Service = "product-service";          Port = 8083; Cpu = "0.5"; Memory = "1.0Gi"; IncludeWsKey = $false; IncludeSmtp = $false },
    @{ App = "ca-invoice";          Service = "invoice-service";          Port = 8084; Cpu = "0.5"; Memory = "1.0Gi"; IncludeWsKey = $false; IncludeSmtp = $false },
    @{ App = "ca-payment";          Service = "payment-service";          Port = 8085; Cpu = "0.5"; Memory = "1.0Gi"; IncludeWsKey = $false; IncludeSmtp = $false },
    @{ App = "ca-notification-pdf"; Service = "notification-pdf-service"; Port = 8086; Cpu = "0.5"; Memory = "1.0Gi"; IncludeWsKey = $false; IncludeSmtp = $true  }
)

foreach ($def in $backendDefs) {
    $image = "ghcr.io/${ownerLower}/invox-$($def.Service):${ImageTag}"
    $secretsBlock = @"
      - name: db-password
        value: $(Escape-YamlSingle $dbPassPlain)
      - name: apim-public-pem
        value: |
$(Format-YamlBlock $apimPubPem 10)
"@
    $certVolSecrets = @"
          - secretRef: apim-public-pem
            path: apim-public.pem
"@
    if ($def.IncludeWsKey) {
        $secretsBlock += "`n" + @"
      - name: workspace-private-pem
        value: |
$(Format-YamlBlock $wsPrivPem 10)
"@
        $certVolSecrets += "`n" + @"
          - secretRef: workspace-private-pem
            path: workspace-private.pem
"@
    }
    if ($def.IncludeSmtp -and -not [string]::IsNullOrWhiteSpace($smtpPassPlain)) {
        $secretsBlock += "`n" + @"
      - name: smtp-password
        value: $(Escape-YamlSingle $smtpPassPlain)
"@
    }

    $extraEnv = ""
    if ($def.IncludeWsKey) {
        $extraEnv += @"
          - name: WORKSPACE_TOKEN_PRIVATE_KEY_PATH
            value: /run/secrets/certs/workspace-private.pem
          - name: WORKSPACE_TOKEN_TTL_SECONDS
            value: "300"
          - name: FRONTEND_URL
            value: $(Escape-YamlSingle $FrontendOrigin)
          - name: INVOX_SUPER_ADMIN_REQUIRE_SCOPES
            value: "true"
          - name: INVOX_SUPER_ADMIN_ALLOW_EMAIL_BOOTSTRAP
            value: "false"
          - name: INVOX_SUPER_ADMIN_REQUIRE_EMAIL_VERIFIED
            value: "true"
"@
    } else {
        $extraEnv += @"
          - name: TENANT_JWKS_URI
            value: http://ca-tenant/.well-known/jwks.json
          - name: TENANT_SERVICE_URL
            value: http://ca-tenant
          - name: INVOICE_SERVICE_URL
            value: http://ca-invoice
"@
    }

    if ($def.IncludeSmtp) {
        $smtpStartTls = if ($mailEnabled -eq "true") { "true" } else { "false" }
        $extraEnv += "`n" + @"
          - name: MAIL_ENABLED
            value: "$mailEnabled"
          - name: MAIL_HEALTH_ENABLED
            value: "false"
          - name: MAIL_FROM
            value: $(Escape-YamlSingle $MailFrom)
          - name: SMTP_HOST
            value: $(Escape-YamlSingle $SmtpHost)
          - name: SMTP_PORT
            value: "$SmtpPort"
          - name: SMTP_USERNAME
            value: $(Escape-YamlSingle $SmtpUsername)
          - name: SMTP_AUTH
            value: "$smtpStartTls"
          - name: SMTP_STARTTLS
            value: "$smtpStartTls"
          - name: SMTP_STARTTLS_REQUIRED
            value: "$smtpStartTls"
"@
        if (-not [string]::IsNullOrWhiteSpace($smtpPassPlain)) {
            $extraEnv += "`n" + @"
          - name: SMTP_PASSWORD
            secretRef: smtp-password
"@
        }
    }

    $appYaml = @"
location: $Location
properties:
  managedEnvironmentId: $envId
  configuration:
    ingress:
      external: false
      targetPort: $($def.Port)
      transport: http
    secrets:
$secretsBlock
  template:
    containers:
      - name: $($def.Service)
        image: $image
        resources:
          cpu: $($def.Cpu)
          memory: $($def.Memory)
        env:
          - name: SERVER_PORT
            value: "$($def.Port)"
          - name: MANAGEMENT_ENDPOINT_HEALTH_PROBES_ENABLED
            value: "true"
          - name: DB_URL
            value: $(Escape-YamlSingle $dbJdbcUrl)
          - name: DB_USERNAME
            value: $(Escape-YamlSingle $DbAdminUser)
          - name: DB_PASSWORD
            secretRef: db-password
          - name: APIM_ASSERTION_PUBLIC_KEY_PATH
            value: /run/secrets/certs/apim-public.pem
          - name: APIM_ASSERTION_ISSUER
            value: wso2.org/products/am
$extraEnv
        volumeMounts:
          - volumeName: certs
            mountPath: /run/secrets/certs
        probes:
          - type: Startup
            httpGet:
              path: /actuator/health/liveness
              port: $($def.Port)
            periodSeconds: 5
            failureThreshold: 24
          - type: Readiness
            httpGet:
              path: /actuator/health/readiness
              port: $($def.Port)
            periodSeconds: 10
          - type: Liveness
            httpGet:
              path: /actuator/health/liveness
              port: $($def.Port)
            periodSeconds: 20
    scale:
      minReplicas: 0
      maxReplicas: 1
    volumes:
      - name: certs
        storageType: Secret
        secrets:
$certVolSecrets
"@

    Deploy-ContainerAppFromYaml -AppName $def.App -YamlContent $appYaml
}

# 5. Deploy WSO2 APIM 4.7.0 Gateway (ONLY port 8280 externally; 9443 strictly private; 1.5 vCPU / 3.0 GiB)
if (-not $SkipGateway) {
    Write-Host "`n=== 5. Deploying WSO2 APIM 4.7.0 Gateway (1.5 vCPU / 3.0 GiB, external port 8280 only) ===" -ForegroundColor Cyan
    $gwImage = "ghcr.io/${ownerLower}/invox-wso2-apim:${ImageTag}"
    $gwVhost = if (-not [string]::IsNullOrWhiteSpace($envDomain)) { "ca-wso2-apim.$envDomain" } else { "localhost" }

    $gwSecrets = @"
      - name: wso2-admin-password
        value: $(Escape-YamlSingle $wso2PassPlain)
"@
    $gwKeystoreEnv = ""
    $customP12Path = Join-Path $CertsDir "invox-apim.p12"
    if (Test-Path $customP12Path) {
        if (-not $Wso2KeystorePassword) {
            $Wso2KeystorePassword = Read-Host -Prompt "Enter password for custom keystore ($customP12Path)" -AsSecureString
        }
        $ksPassPlain = ConvertFrom-SecureStringPlain $Wso2KeystorePassword
        $ksB64 = [Convert]::ToBase64String([System.IO.File]::ReadAllBytes($customP12Path))
        $gwSecrets += "`n" + @"
      - name: wso2-keystore-b64
        value: $(Escape-YamlSingle $ksB64)
      - name: wso2-keystore-password
        value: $(Escape-YamlSingle $ksPassPlain)
"@
        $gwKeystoreEnv = "`n" + @"
          - name: WSO2_KEYSTORE_B64
            secretRef: wso2-keystore-b64
          - name: WSO2_KEYSTORE_PASSWORD
            secretRef: wso2-keystore-password
          - name: WSO2_KEYSTORE_TYPE
            value: PKCS12
          - name: WSO2_KEYSTORE_ALIAS
            value: invox-apim
"@
        Write-Host "  Custom APIM signing keystore detected and mounted via WSO2_KEYSTORE_B64." -ForegroundColor Green
    } else {
        Write-Host "  NOTE: Using WSO2 APIM 4.7.0 default keystore. Ensure gateway/certs/apim-public.pem was exported from APIM 4.7.0 (scripts/export-apim-cert.ps1) for JWT signature parity." -ForegroundColor Yellow
    }

    $gwYaml = @"
location: $Location
properties:
  managedEnvironmentId: $envId
  configuration:
    ingress:
      external: true
      targetPort: 8280
      allowInsecure: false
      transport: http
    secrets:
$gwSecrets
  template:
    containers:
      - name: wso2-apim
        image: $gwImage
        resources:
          cpu: 1.5
          memory: 3.0Gi
        env:
          - name: CORS_ALLOWED_ORIGINS
            value: $(Escape-YamlSingle $FrontendOrigin)
          - name: INVOX_AUTO_BOOTSTRAP
            value: "true"
          - name: GATEWAY_VHOST
            value: $(Escape-YamlSingle $gwVhost)
          - name: WSO2_ADMIN_USER
            value: $(Escape-YamlSingle $Wso2AdminUser)
          - name: WSO2_ADMIN_PASSWORD
            secretRef: wso2-admin-password
          - name: ASGARDEO_ORG
            value: $(Escape-YamlSingle $AsgardeoOrg)
          - name: ASGARDEO_CLIENT_ID
            value: $(Escape-YamlSingle $AsgardeoClientId)
          - name: TENANT_BACKEND_URL
            value: http://ca-tenant
          - name: CUSTOMER_BACKEND_URL
            value: http://ca-customer
          - name: PRODUCT_BACKEND_URL
            value: http://ca-product
          - name: INVOICE_BACKEND_URL
            value: http://ca-invoice
          - name: PAYMENT_BACKEND_URL
            value: http://ca-payment
          - name: NOTIFICATION_BACKEND_URL
            value: http://ca-notification-pdf$gwKeystoreEnv
    scale:
      minReplicas: 0
      maxReplicas: 1
"@

    Deploy-ContainerAppFromYaml -AppName "ca-wso2-apim" -YamlContent $gwYaml
    $gwFqdn = (az containerapp show --resource-group $ResourceGroup --name ca-wso2-apim --query properties.configuration.ingress.fqdn -o tsv).Trim()

    Write-Host "`n================================================================" -ForegroundColor Green
    Write-Host "Invox Azure Deployment Complete!" -ForegroundColor Green
    Write-Host "  Gateway HTTPS URL : https://$gwFqdn" -ForegroundColor Cyan
    Write-Host "  Management :9443  : PRIVATE (not exposed to public internet)" -ForegroundColor Cyan
    Write-Host ""
    Write-Host "Next steps to connect your live Vercel frontend ($FrontendOrigin):" -ForegroundColor Yellow
    Write-Host "  1. Vercel -> Project Settings -> Environment Variables:" -ForegroundColor Yellow
    Write-Host "     VITE_API_BASE_URL = https://$gwFqdn" -ForegroundColor White
    Write-Host "     VITE_ASGARDEO_SIGN_IN_REDIRECT_URL = $FrontendOrigin/callback" -ForegroundColor White
    Write-Host "     VITE_ASGARDEO_SIGN_OUT_REDIRECT_URL = $FrontendOrigin" -ForegroundColor White
    Write-Host "  2. Asgardeo Console -> React frontend -> Protocol:" -ForegroundColor Yellow
    Write-Host "     Add Authorized Redirect URL: $FrontendOrigin/callback" -ForegroundColor White
    Write-Host "     Add Allowed Origin:          $FrontendOrigin" -ForegroundColor White
    Write-Host "  3. Before any live demo, run: .\infra\azure\warmup.ps1" -ForegroundColor Yellow
    Write-Host "  4. After demos, run:          .\infra\azure\hibernate.ps1" -ForegroundColor Yellow
    Write-Host "================================================================" -ForegroundColor Green
}
