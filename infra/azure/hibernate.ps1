# Put Invox Azure demo into near-$0 hibernation between demo sessions.
# Stops PostgreSQL Flexible Server compute billing and ensures all 7 ACA apps have minReplicas = 0.
param(
    [string]$ResourceGroup = "rg-invox-demo",
    [string]$PgServerName = "invox-pg-demo"
)

$ErrorActionPreference = "Stop"

# PowerShell 5.1-safe native az probe & query helpers (prevents stderr 2>$null NativeCommandError)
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

if (-not (Get-Command az -ErrorAction SilentlyContinue)) {
    Write-Host "Azure CLI (az) is not installed." -ForegroundColor Red
    exit 1
}

Write-Host "Hibernating Invox resources in Resource Group '$ResourceGroup'..." -ForegroundColor Cyan

$apps = @(
    "ca-tenant",
    "ca-customer",
    "ca-product",
    "ca-invoice",
    "ca-payment",
    "ca-notification-pdf",
    "ca-wso2-apim"
)

foreach ($app in $apps) {
    if (Invoke-AzProbe @("containerapp", "show", "--resource-group", $ResourceGroup, "--name", $app, "--output", "none")) {
        az containerapp update --resource-group $ResourceGroup --name $app --min-replicas 0 --output none
        if ($LASTEXITCODE -ne 0) { exit 1 }
        Write-Host "  [SCALE-0] $app (minReplicas = 0)" -ForegroundColor Green
    }
}

$pgState = Invoke-AzQuery @("postgres", "flexible-server", "show", "--resource-group", $ResourceGroup, "--name", $PgServerName, "--query", "state", "-o", "tsv")
if (-not [string]::IsNullOrWhiteSpace($pgState)) {
    if ($pgState -ne "Stopped") {
        Write-Host "Stopping Azure PostgreSQL Flexible Server '$PgServerName' (cuts DB compute billing to `$0)..." -ForegroundColor Cyan
        az postgres flexible-server stop --resource-group $ResourceGroup --name $PgServerName --output none
        if ($LASTEXITCODE -ne 0) { exit 1 }
        Write-Host "  [STOPPED] $PgServerName" -ForegroundColor Green
    } else {
        Write-Host "  [STOPPED] $PgServerName (already stopped)" -ForegroundColor Gray
    }
}

Write-Host ""
Write-Host "IMPORTANT AZURE 7-DAY AUTO-RESTART NOTICE:" -ForegroundColor Yellow
Write-Host "  Azure automatically restarts stopped PostgreSQL Flexible Servers after 7 days." -ForegroundColor Yellow
Write-Host "  Re-run .\infra\azure\hibernate.ps1 once a week while keeping the demo around," -ForegroundColor Yellow
Write-Host "  or run .\infra\azure\teardown.ps1 to delete '$ResourceGroup' permanently." -ForegroundColor Yellow
