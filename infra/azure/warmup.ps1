# Pre-demo warm-up script for Invox on Azure Container Apps (scale-to-zero).
# 1. Starts PostgreSQL Flexible Server (if hibernated) and waits until Ready.
# 2. Wakes ca-wso2-apim (with its own fresh timeout budget) and polls /api/v1/tenants/my-workspaces
#    until HTTP 401/403 confirms both APIM startup and automated API bootstrap completed.
# 3. Wakes all 6 internal backend Container Apps via a single-line base64-encoded POSIX command
#    executed inside ca-wso2-apim (PowerShell 5.1 az.cmd-safe) and verifies all 6 [READY] responses.
param(
    [string]$ResourceGroup = "rg-invox-demo",
    [string]$PgServerName = "invox-pg-demo",
    [int]$TimeoutSeconds = 300
)

$ErrorActionPreference = "Stop"
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

if (-not (Get-Command az -ErrorAction SilentlyContinue)) {
    Write-Host "Azure CLI (az) is not installed." -ForegroundColor Red
    exit 1
}

# 1. Start PostgreSQL Flexible Server if stopped
Write-Host "=== 1. Checking PostgreSQL Flexible Server '$PgServerName' ===" -ForegroundColor Cyan
$pgState = (az postgres flexible-server show --resource-group $ResourceGroup --name $PgServerName --query state -o tsv).Trim()
if ($pgState -eq "Stopped") {
    Write-Host "Starting PostgreSQL server '$PgServerName'..." -ForegroundColor Yellow
    az postgres flexible-server start --resource-group $ResourceGroup --name $PgServerName --output none
    if ($LASTEXITCODE -ne 0) { exit 1 }
}

$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
while ((Get-Date) -lt $deadline) {
    $pgState = (az postgres flexible-server show --resource-group $ResourceGroup --name $PgServerName --query state -o tsv).Trim()
    if ($pgState -eq "Ready") {
        Write-Host "  [READY] PostgreSQL '$PgServerName'" -ForegroundColor Green
        break
    }
    Write-Host "  Waiting for PostgreSQL (state=$pgState)..." -ForegroundColor Gray
    Start-Sleep -Seconds 8
}
if ($pgState -ne "Ready") {
    Write-Host "Timed out waiting for PostgreSQL '$PgServerName' to become Ready." -ForegroundColor Red
    exit 1
}

# 2. Wake WSO2 APIM Gateway with a fresh timeout budget until HTTP 401/403 proves APIs are published
Write-Host "`n=== 2. Waking WSO2 APIM Gateway (ca-wso2-apim) ===" -ForegroundColor Cyan
$gwFqdn = (az containerapp show --resource-group $ResourceGroup --name ca-wso2-apim --query properties.configuration.ingress.fqdn -o tsv).Trim()
$probeUrl = "https://$gwFqdn/api/v1/tenants/my-workspaces"
$gwReady = $false
$deadline = (Get-Date).AddSeconds($TimeoutSeconds)

while ((Get-Date) -lt $deadline) {
    $status = -1
    try {
        $resp = Invoke-WebRequest -Uri $probeUrl -Method Get -UseBasicParsing -TimeoutSec 15
        $status = [int]$resp.StatusCode
    } catch {
        if ($_.Exception.Response) {
            $status = [int]$_.Exception.Response.StatusCode
        }
    }
    if ($status -eq 401 -or $status -eq 403) {
        Write-Host "  [READY] WSO2 APIM Gateway responding ($status fail-closed auth confirmed): https://$gwFqdn" -ForegroundColor Green
        $gwReady = $true
        break
    }
    Write-Host "  Warming WSO2 APIM + bootstrap (HTTP $status; 404 = still publishing APIs)..." -ForegroundColor Gray
    Start-Sleep -Seconds 10
}
if (-not $gwReady) {
    Write-Host "Timed out waiting for WSO2 APIM Gateway to publish APIs." -ForegroundColor Red
    exit 1
}

# 3. Wake all 6 internal backend Container Apps over internal ACA DNS using a single-line base64 payload
#    (avoids Windows PowerShell 5.1 / az.cmd newline and nested-quote tokenization bugs)
Write-Host "`n=== 3. Waking all 6 internal backend Container Apps ===" -ForegroundColor Cyan
$backendApps = @("ca-tenant", "ca-customer", "ca-product", "ca-invoice", "ca-payment", "ca-notification-pdf")
$remoteScript = @'
set -eu
for svc in ca-tenant ca-customer ca-product ca-invoice ca-payment ca-notification-pdf; do
  ok=0
  code=000
  for i in 1 2 3 4 5 6 7 8 9 10 11 12; do
    code=$(curl -sS -o /dev/null -w "%{http_code}" --max-time 10 "http://${svc}/actuator/health/readiness" 2>/dev/null || echo 000)
    if [ "$code" = "200" ]; then
      echo "[READY] ${svc}"
      ok=1
      break
    fi
    sleep 5
  done
  if [ "$ok" != "1" ]; then
    echo "[FAIL] ${svc} last_http=${code}"
    exit 1
  fi
done
'@
$remoteLf = $remoteScript.Replace("`r`n", "`n")
$b64 = [Convert]::ToBase64String([System.Text.Encoding]::UTF8.GetBytes($remoteLf))
$singleLineCmd = "sh -c 'echo $b64 | base64 -d | sh'"

$execOut = & az containerapp exec --resource-group $ResourceGroup --name ca-wso2-apim --command $singleLineCmd
$execExit = $LASTEXITCODE
$execText = ($execOut | Out-String)
Write-Host $execText

# Explicitly verify all 6 [READY] lines (az containerapp exec does not always propagate remote non-zero exits)
$missing = @()
foreach ($svc in $backendApps) {
    if ($execText -notmatch [regex]::Escape("[READY] $svc")) {
        $missing += $svc
    }
}
if ($execExit -ne 0 -or $missing.Count -gt 0) {
    Write-Host "Failed warming backend Container Apps: $($missing -join ', ')" -ForegroundColor Red
    exit 1
}

Write-Host "`nDemo ready! PostgreSQL, WSO2 APIM 4.7.0 (https://$gwFqdn), and all 6 microservices are warm." -ForegroundColor Green
