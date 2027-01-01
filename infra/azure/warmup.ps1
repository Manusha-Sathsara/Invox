# Pre-demo warm-up script for Invox on Azure Container Apps (scale-to-zero).
# 1. Starts PostgreSQL Flexible Server (if hibernated) and waits until Ready.
# 2. Wakes ca-wso2-apim and polls /api/v1/tenants/my-workspaces until HTTP 401 confirms
#    both APIM startup and automated API bootstrap completed.
# 3. Wakes all 6 internal backend Container Apps via internal /actuator/health/readiness pings
#    from inside the ACA environment so zero cold-start latency remains on first user click.
param(
    [string]$ResourceGroup = "rg-invox-demo",
    [string]$PgServerName = "invox-pg-demo",
    [int]$TimeoutSeconds = 300
)

$ErrorActionPreference = "Stop"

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

# 2. Wake WSO2 APIM Gateway and wait until HTTP 401 proves APIs are bootstrapped & published
Write-Host "`n=== 2. Waking WSO2 APIM Gateway (ca-wso2-apim) ===" -ForegroundColor Cyan
$gwFqdn = (az containerapp show --resource-group $ResourceGroup --name ca-wso2-apim --query properties.configuration.ingress.fqdn -o tsv).Trim()
$probeUrl = "https://$gwFqdn/api/v1/tenants/my-workspaces"
$gwReady = $false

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

# 3. Wake all 6 internal backend Container Apps over internal ACA DNS
Write-Host "`n=== 3. Waking all 6 internal backend Container Apps ===" -ForegroundColor Cyan
$wakeCmd = @'
sh -c '
for svc in ca-tenant ca-customer ca-product ca-invoice ca-payment ca-notification-pdf; do
  ok=0
  for i in 1 2 3 4 5 6 7 8 9 10; do
    code=$(curl -sS -o /dev/null -w "%{http_code}" --max-time 10 "http://${svc}/actuator/health/readiness" 2>/dev/null || echo 000)
    if [ "$code" = "200" ]; then
      echo "  [READY] ${svc} (HTTP 200)"
      ok=1
      break
    fi
    sleep 5
  done
  if [ "$ok" != "1" ]; then
    echo "  [WARN ] ${svc} last HTTP ${code}"
    exit 1
  fi
done
'
'@

az containerapp exec --resource-group $ResourceGroup --name ca-wso2-apim --command $wakeCmd
if ($LASTEXITCODE -ne 0) {
    Write-Host "One or more internal backend Container Apps did not report HTTP 200 readiness." -ForegroundColor Red
    exit 1
}

Write-Host "`nDemo ready! PostgreSQL, WSO2 APIM 4.7.0 (https://$gwFqdn), and all 6 microservices are warm." -ForegroundColor Green
