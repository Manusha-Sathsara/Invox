# Idempotently import, deploy, publish, and subscribe all 8 Invox OpenAPI specs
# in WSO2 API Manager 4.7.0 using the official Publisher v4 & DevPortal v3 REST APIs.
# Zero hardcoded credentials: pass -Username/-Password or set WSO2_ADMIN_USER/WSO2_ADMIN_PASSWORD.
param(
    [string]$ApimBaseUrl = "https://localhost:9443",
    [string]$Username = $env:WSO2_ADMIN_USER,
    [string]$Password = $env:WSO2_ADMIN_PASSWORD,
    [string]$ApplicationName = "InvoxWebApp",
    [string]$ApisDir = (Join-Path (Split-Path $PSScriptRoot -Parent) "gateway\apis"),
    [string]$GatewayVhost = "localhost",
    [string]$GatewayEnv = "Default",
    [string]$SubscriptionPolicy = "Unlimited",
    [switch]$UpdateOpenApi,
    [switch]$AllowSelfSigned
)

$ErrorActionPreference = "Stop"

if ([string]::IsNullOrWhiteSpace($Username) -or [string]::IsNullOrWhiteSpace($Password)) {
    Write-Host "Missing WSO2 APIM admin credentials. Set WSO2_ADMIN_USER and WSO2_ADMIN_PASSWORD or pass -Username and -Password." -ForegroundColor Red
    exit 1
}

$curl = (Get-Command curl.exe -ErrorAction SilentlyContinue).Source
if (-not $curl) {
    Write-Host "curl.exe not found on PATH." -ForegroundColor Red
    exit 1
}

$base = $ApimBaseUrl.TrimEnd("/")
$curlTls = @()
if ($AllowSelfSigned) { $curlTls = @("-k") }

function Invoke-CurlJson {
    param(
        [string]$Method,
        [string]$Url,
        [string[]]$ExtraArgs = @(),
        [string]$BodyJson = $null
    )
    $tmpBody = $null
    $tmpOut = [System.IO.Path]::GetTempFileName()
    try {
        $args = @("-sS") + $curlTls + @("-X", $Method, "-o", $tmpOut, "-w", "%{http_code}") + $ExtraArgs
        if ($null -ne $BodyJson) {
            $tmpBody = [System.IO.Path]::GetTempFileName()
            [System.IO.File]::WriteAllText($tmpBody, $BodyJson, (New-Object System.Text.UTF8Encoding($false)))
            $args += @("-H", "Content-Type: application/json", "--data-binary", "@$tmpBody")
        }
        $args += $Url
        $statusText = & $curl @args
        $exitCode = $LASTEXITCODE
        $raw = if (Test-Path $tmpOut) { Get-Content -Path $tmpOut -Raw -ErrorAction SilentlyContinue } else { "" }
        if ($exitCode -ne 0) {
            throw "curl failed ($exitCode) calling $Method $Url"
        }
        $status = [int]$statusText.Trim()
        $parsed = $null
        if (-not [string]::IsNullOrWhiteSpace($raw)) {
            try { $parsed = $raw | ConvertFrom-Json } catch { $parsed = $null }
        }
        return [pscustomobject]@{ Status = $status; Raw = $raw; Json = $parsed }
    } finally {
        if ($tmpBody -and (Test-Path $tmpBody)) { Remove-Item $tmpBody -Force -ErrorAction SilentlyContinue }
        if (Test-Path $tmpOut) { Remove-Item $tmpOut -Force -ErrorAction SilentlyContinue }
    }
}

# 1. Dynamic Client Registration (DCR) for local APIM REST API automation client
$basicB64 = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("${Username}:${Password}"))
$dcrPayload = @{
    callbackUrl = "www.google.lk"
    clientName  = "invox_apim_automation"
    owner       = $Username
    grantType   = "client_credentials password refresh_token"
    saasApp     = $true
} | ConvertTo-Json -Compress

Write-Host "Authenticating with WSO2 APIM REST API ($base)..." -ForegroundColor Cyan
$dcrResp = Invoke-CurlJson -Method "POST" -Url "$base/client-registration/v0.17/register" `
    -ExtraArgs @("-H", "Authorization: Basic $basicB64") -BodyJson $dcrPayload
if ($dcrResp.Status -lt 200 -or $dcrResp.Status -ge 300 -or -not $dcrResp.Json.clientId) {
    Write-Host "DCR registration failed (HTTP $($dcrResp.Status)): $($dcrResp.Raw)" -ForegroundColor Red
    exit 1
}

$clientBasic = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("$($dcrResp.Json.clientId):$($dcrResp.Json.clientSecret)"))
$scopes = "apim:api_view apim:api_create apim:api_publish apim:subscribe apim:app_manage apim:api_manage"

$tokenTmp = [System.IO.Path]::GetTempFileName()
try {
    $tokenStatus = & $curl -sS @curlTls -X POST -o $tokenTmp -w "%{http_code}" `
        -H "Authorization: Basic $clientBasic" `
        -H "Content-Type: application/x-www-form-urlencoded" `
        --data-urlencode "grant_type=password" `
        --data-urlencode "username=$Username" `
        --data-urlencode "password=$Password" `
        --data-urlencode "scope=$scopes" `
        "$base/oauth2/token"
    $tokenRaw = Get-Content -Path $tokenTmp -Raw
    if ([int]$tokenStatus.Trim() -ne 200) {
        Write-Host "Token request failed (HTTP $tokenStatus)." -ForegroundColor Red
        exit 1
    }
    $accessToken = ($tokenRaw | ConvertFrom-Json).access_token
} finally {
    if (Test-Path $tokenTmp) { Remove-Item $tokenTmp -Force -ErrorAction SilentlyContinue }
}

$authHeader = @("-H", "Authorization: Bearer $accessToken")

# 2. Define the 8 canonical Invox Gateway APIs
$apiSpecs = @(
    @{ Name = "InvoxTenantAPI";       File = "tenant-api.yaml";       Context = "/api/v1/tenants";       Backend = "http://localhost:8081/api/v1/tenants" },
    @{ Name = "InvoxAdminAPI";        File = "admin-api.yaml";        Context = "/api/v1/admin";         Backend = "http://localhost:8081/api/v1/admin" },
    @{ Name = "InvoxCustomerAPI";     File = "customer-api.yaml";     Context = "/api/v1/customers";     Backend = "http://localhost:8082/api/v1/customers" },
    @{ Name = "InvoxProductAPI";      File = "product-api.yaml";      Context = "/api/v1/products";      Backend = "http://localhost:8083/api/v1/products" },
    @{ Name = "InvoxInvoiceAPI";      File = "invoice-api.yaml";      Context = "/api/v1/invoices";      Backend = "http://localhost:8084/api/v1/invoices" },
    @{ Name = "InvoxPaymentAPI";      File = "payment-api.yaml";      Context = "/api/v1/payments";      Backend = "http://localhost:8085/api/v1/payments" },
    @{ Name = "InvoxInvoicePdfAPI";   File = "invoice-pdf-api.yaml";  Context = "/api/v1/invoice-pdf";   Backend = "http://localhost:8086/api/v1/invoices" },
    @{ Name = "InvoxNotificationAPI"; File = "notification-api.yaml"; Context = "/api/v1/notifications"; Backend = "http://localhost:8086/api/v1/notifications" }
)

# 3. Fetch existing APIs in Publisher
$existingResp = Invoke-CurlJson -Method "GET" -Url "$base/api/am/publisher/v4/apis?limit=100" -ExtraArgs $authHeader
if ($existingResp.Status -ne 200) {
    Write-Host "Failed to list Publisher APIs (HTTP $($existingResp.Status)): $($existingResp.Raw)" -ForegroundColor Red
    exit 1
}

$existingByName = @{}
$existingByContext = @{}
foreach ($item in $existingResp.Json.list) {
    $existingByName[$item.name] = $item
    $existingByContext[$item.context] = $item
}

$resolvedApis = @()
Write-Host "`n=== Importing, Deploying & Publishing Invox APIs ===" -ForegroundColor Cyan

foreach ($spec in $apiSpecs) {
    $apiId = $null
    $action = "EXISTED"

    if ($existingByName.ContainsKey($spec.Name)) {
        $apiId = $existingByName[$spec.Name].id
    } elseif ($existingByContext.ContainsKey($spec.Context)) {
        $apiId = $existingByContext[$spec.Context].id
    }

    if (-not $apiId) {
        $yamlPath = Join-Path $ApisDir $spec.File
        if (-not (Test-Path $yamlPath)) {
            throw "OpenAPI file not found: $yamlPath"
        }

        $additionalProps = @{
            name             = $spec.Name
            context          = $spec.Context
            version          = "1.0.0"
            isDefaultVersion = $true
            policies         = @($SubscriptionPolicy)
            keyManagers      = @("all")
            securityScheme   = @("oauth2", "oauth_basic_auth_api_key_mandatory")
            endpointConfig   = @{
                endpoint_type        = "http"
                production_endpoints = @{ url = $spec.Backend }
                sandbox_endpoints    = @{ url = $spec.Backend }
            }
        } | ConvertTo-Json -Depth 6 -Compress

        $tmpProps = [System.IO.Path]::GetTempFileName()
        $tmpOut = [System.IO.Path]::GetTempFileName()
        try {
            [System.IO.File]::WriteAllText($tmpProps, $additionalProps, (New-Object System.Text.UTF8Encoding($false)))
            $impStatus = & $curl -sS @curlTls -X POST -o $tmpOut -w "%{http_code}" `
                -H "Authorization: Bearer $accessToken" `
                -F "file=@$yamlPath" `
                -F "additionalProperties=<$tmpProps" `
                "$base/api/am/publisher/v4/apis/import-openapi"
            $impRaw = Get-Content -Path $tmpOut -Raw
            if ([int]$impStatus.Trim() -ne 201) {
                throw "Failed importing $($spec.Name) (HTTP $impStatus): $impRaw"
            }
            $created = $impRaw | ConvertFrom-Json
            $apiId = $created.id
            $action = "CREATED"
        } finally {
            if (Test-Path $tmpProps) { Remove-Item $tmpProps -Force -ErrorAction SilentlyContinue }
            if (Test-Path $tmpOut) { Remove-Item $tmpOut -Force -ErrorAction SilentlyContinue }
        }
    }

    $needsRedeploy = $false
    if ($apiId -and $UpdateOpenApi -and $action -eq "EXISTED") {
        $yamlPath = Join-Path $ApisDir $spec.File
        if (-not (Test-Path $yamlPath)) {
            throw "OpenAPI file not found: $yamlPath"
        }
        $tmpOut = [System.IO.Path]::GetTempFileName()
        try {
            $updStatus = & $curl -sS @curlTls -X PUT -o $tmpOut -w "%{http_code}" `
                -H "Authorization: Bearer $accessToken" `
                -F "file=@$yamlPath" `
                "$base/api/am/publisher/v4/apis/$apiId/swagger"
            $updRaw = Get-Content -Path $tmpOut -Raw
            if ([int]$updStatus.Trim() -lt 200 -or [int]$updStatus.Trim() -ge 300) {
                throw "Failed updating OpenAPI for $($spec.Name) (HTTP $updStatus): $updRaw"
            }
            $action = "UPDATED"
            $needsRedeploy = $true
        } finally {
            if (Test-Path $tmpOut) { Remove-Item $tmpOut -Force -ErrorAction SilentlyContinue }
        }
    }

    # Inspect current API details to ensure default version, deployment, and PUBLISHED state
    $detailResp = Invoke-CurlJson -Method "GET" -Url "$base/api/am/publisher/v4/apis/$apiId" -ExtraArgs $authHeader
    $detail = $detailResp.Json

    # Check revisions / deployments
    $revListResp = Invoke-CurlJson -Method "GET" -Url "$base/api/am/publisher/v4/apis/$apiId/revisions" -ExtraArgs $authHeader
    $hasDeployedRev = $false
    if ($revListResp.Status -eq 200 -and $revListResp.Json.list) {
        foreach ($rev in $revListResp.Json.list) {
            if ($rev.deploymentInfo -and $rev.deploymentInfo.Count -gt 0) {
                $hasDeployedRev = $true
                break
            }
        }
    }

    if (-not $hasDeployedRev -or $needsRedeploy) {
        # Prune oldest undeployed revision if at WSO2 APIM's default 5-revision cap
        if ($revListResp.Status -eq 200 -and $revListResp.Json.list -and $revListResp.Json.list.Count -ge 5) {
            $undeployed = @($revListResp.Json.list | Where-Object { -not $_.deploymentInfo -or $_.deploymentInfo.Count -eq 0 })
            if ($undeployed.Count -gt 0) {
                $oldest = $undeployed | Sort-Object -Property createdTime | Select-Object -First 1
                Invoke-CurlJson -Method "DELETE" `
                    -Url "$base/api/am/publisher/v4/apis/$apiId/revisions/$($oldest.id)" `
                    -ExtraArgs $authHeader | Out-Null
            }
        }
        $revDesc = if ($needsRedeploy) { "Updated Invox OpenAPI specification" } else { "Initial Invox gateway revision" }
        $revBody = @{ description = $revDesc } | ConvertTo-Json -Compress
        $newRevResp = Invoke-CurlJson -Method "POST" -Url "$base/api/am/publisher/v4/apis/$apiId/revisions" `
            -ExtraArgs $authHeader -BodyJson $revBody
        if ($newRevResp.Status -ne 201) {
            throw "Failed creating revision for $($spec.Name) (HTTP $($newRevResp.Status)): $($newRevResp.Raw)"
        }
        $revId = $newRevResp.Json.id
        $deployBody = @(
            @{
                name               = $GatewayEnv
                vhost              = $GatewayVhost
                displayOnDevportal = $true
            }
        ) | ConvertTo-Json -Compress
        if (-not $deployBody.StartsWith("[")) { $deployBody = "[$deployBody]" }

        $depResp = Invoke-CurlJson -Method "POST" -Url "$base/api/am/publisher/v4/apis/$apiId/deploy-revision?revisionId=$revId" `
            -ExtraArgs $authHeader -BodyJson $deployBody
        if ($depResp.Status -lt 200 -or $depResp.Status -ge 300) {
            throw "Failed deploying revision for $($spec.Name) (HTTP $($depResp.Status)): $($depResp.Raw)"
        }
    }

    if ($detail.lifeCycleStatus -ne "PUBLISHED") {
        $pubResp = Invoke-CurlJson -Method "POST" `
            -Url "$base/api/am/publisher/v4/apis/change-lifecycle?apiId=$apiId&action=Publish" `
            -ExtraArgs $authHeader
        if ($pubResp.Status -lt 200 -or $pubResp.Status -ge 300) {
            throw "Failed publishing $($spec.Name) (HTTP $($pubResp.Status)): $($pubResp.Raw)"
        }
        $detail.lifeCycleStatus = "PUBLISHED"
    }

    $resolvedApis += [pscustomobject]@{
        Id               = $apiId
        Name             = $detail.name
        Context          = $detail.context
        IsDefaultVersion = [bool]$detail.isDefaultVersion
        Lifecycle        = $detail.lifeCycleStatus
        Action           = $action
    }
    Write-Host ("  [{0,-7}] {1,-22} {2,-22} defaultVer={3,-5} state={4}" -f $action, $detail.name, $detail.context, $detail.isDefaultVersion, $detail.lifeCycleStatus) -ForegroundColor Green
}

# 4. Subscribe DevPortal Application to all 8 Invox APIs
Write-Host "`n=== Subscribing DevPortal Application '$ApplicationName' ===" -ForegroundColor Cyan
$appResp = Invoke-CurlJson -Method "GET" -Url "$base/api/am/devportal/v3/applications?query=$([Uri]::EscapeDataString($ApplicationName))" -ExtraArgs $authHeader
$app = $appResp.Json.list | Where-Object { $_.name -eq $ApplicationName } | Select-Object -First 1
if (-not $app) {
    Write-Host "DevPortal application '$ApplicationName' not found. Create it in DevPortal first." -ForegroundColor Red
    exit 1
}

$subListResp = Invoke-CurlJson -Method "GET" -Url "$base/api/am/devportal/v3/subscriptions?applicationId=$($app.applicationId)&limit=100" -ExtraArgs $authHeader
$subscribedApiIds = @{}
foreach ($sub in $subListResp.Json.list) {
    $subscribedApiIds[$sub.apiId] = $sub.status
}

foreach ($api in $resolvedApis) {
    if ($subscribedApiIds.ContainsKey($api.Id)) {
        Write-Host ("  [ALREADY] {0,-22} status={1}" -f $api.Name, $subscribedApiIds[$api.Id]) -ForegroundColor Gray
    } else {
        $subBody = @{
            applicationId    = $app.applicationId
            apiId            = $api.Id
            throttlingPolicy = $SubscriptionPolicy
        } | ConvertTo-Json -Compress
        $subResp = Invoke-CurlJson -Method "POST" -Url "$base/api/am/devportal/v3/subscriptions" `
            -ExtraArgs $authHeader -BodyJson $subBody
        if ($subResp.Status -lt 200 -or $subResp.Status -ge 300) {
            throw "Failed subscribing $ApplicationName to $($api.Name) (HTTP $($subResp.Status)): $($subResp.Raw)"
        }
        Write-Host ("  [SUBSCR ] {0,-22} plan={1} status={2}" -f $api.Name, $SubscriptionPolicy, $subResp.Json.status) -ForegroundColor Green
    }
}

# Also inspect InvoxWebApp key mappings (without printing secrets)
$keysResp = Invoke-CurlJson -Method "GET" -Url "$base/api/am/devportal/v3/applications/$($app.applicationId)/oauth-keys" -ExtraArgs $authHeader
Write-Host "`n=== '$ApplicationName' Key Manager Mappings ===" -ForegroundColor Cyan
foreach ($k in $keysResp.Json.list) {
    Write-Host ("  KeyManager={0,-16} KeyType={1,-10} ConsumerKey={2}" -f $k.keyManager, $k.keyType, $k.consumerKey) -ForegroundColor Cyan
}

Write-Host "`nAll 8 Invox APIs are deployed, published, and subscribed cleanly." -ForegroundColor Green
