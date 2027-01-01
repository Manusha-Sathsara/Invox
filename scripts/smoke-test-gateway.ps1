# Smoke-test Invox local services (8081-8086) and optional WSO2 APIM Gateway (8243).
# Verifies health probes, tenant-service JWKS, and fail-closed 401 behavior with zero secrets.
param(
    [switch]$IncludeGateway,
    [string]$GatewayBaseUrl = "https://localhost:8243",
    [switch]$AllowSelfSigned
)

$ErrorActionPreference = "Stop"
$services = @(
    @{ Name = "tenant-service";           Url = "http://localhost:8081"; Check = "/api/v1/tenants/current" },
    @{ Name = "customer-service";         Url = "http://localhost:8082"; Check = "/api/v1/customers" },
    @{ Name = "product-service";          Url = "http://localhost:8083"; Check = "/api/v1/products" },
    @{ Name = "invoice-service";          Url = "http://localhost:8084"; Check = "/api/v1/invoices" },
    @{ Name = "payment-service";          Url = "http://localhost:8085"; Check = "/api/v1/payments" },
    @{ Name = "notification-pdf-service"; Url = "http://localhost:8086"; Check = "/api/v1/notifications/emails" }
)

if ($AllowSelfSigned) {
    [System.Net.ServicePointManager]::ServerCertificateValidationCallback = { $true }
}

function Get-HttpStatus([string]$Url) {
    if ($AllowSelfSigned -and $Url.StartsWith("https://", [System.StringComparison]::OrdinalIgnoreCase)) {
        $curl = (Get-Command curl.exe -ErrorAction SilentlyContinue).Source
        if ($curl) {
            $codeText = & $curl -sk --max-time 5 -o NUL -w "%{http_code}" $Url
            if ($LASTEXITCODE -eq 0 -and $codeText -match "^\d{3}$") {
                return [int]$codeText
            }
            return -1
        }
    }
    try {
        $resp = Invoke-WebRequest -Uri $Url -Method Get -UseBasicParsing -TimeoutSec 5
        return [int]$resp.StatusCode
    } catch {
        if ($_.Exception.Response) {
            return [int]$_.Exception.Response.StatusCode
        }
        return -1
    }
}

$failed = $false
Write-Host "=== Invox Microservice Health & Fail-Closed Auth Checks ===" -ForegroundColor Cyan
foreach ($svc in $services) {
    $health = Get-HttpStatus "$($svc.Url)/actuator/health/readiness"
    $unauth = Get-HttpStatus "$($svc.Url)$($svc.Check)"
    $ok = ($health -eq 200) -and ($unauth -eq 401)
    if (-not $ok) { $failed = $true }
    $color = if ($ok) { "Green" } else { "Red" }
    Write-Host ("{0,-26} readiness={1,3}  unauth={2,3}  {3}" -f $svc.Name, $health, $unauth, $(if ($ok) { "PASS" } else { "FAIL" })) -ForegroundColor $color
}

$jwksStatus = Get-HttpStatus "http://localhost:8081/.well-known/jwks.json"
if ($jwksStatus -ne 200) { $failed = $true }
$jwksLabel = if ($jwksStatus -eq 200) { "PASS" } else { "FAIL" }
$jwksColor = if ($jwksStatus -eq 200) { "Green" } else { "Red" }
Write-Host ("{0,-26} status={1,3}     {2}" -f "tenant JWKS endpoint", $jwksStatus, $jwksLabel) -ForegroundColor $jwksColor

if ($IncludeGateway) {
    Write-Host "`n=== WSO2 APIM Gateway Unauthenticated Reject Check ===" -ForegroundColor Cyan
    $gw = Get-HttpStatus "$GatewayBaseUrl/api/v1/tenants/my-workspaces"
    $gwOk = ($gw -eq 401) -or ($gw -eq 403)
    if (-not $gwOk) { $failed = $true }
    $gwLabel = if ($gwOk) { "PASS" } else { "FAIL" }
    $gwColor = if ($gwOk) { "Green" } else { "Red" }
    Write-Host ("{0,-26} status={1,3}     {2}" -f "APIM /api/v1/tenants", $gw, $gwLabel) -ForegroundColor $gwColor
}

if ($failed) { exit 1 }
exit 0
