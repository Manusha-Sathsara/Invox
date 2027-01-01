# Configure $20 / $50 / $80 Azure Consumption Budget alerts BEFORE deploying compute.
# Protects your $100 Azure for Students / Edu credit from unexpected spend.
param(
    [Parameter(Mandatory = $true)]
    [string]$AlertEmail,
    [string]$BudgetName = "invox-edu-budget",
    [int]$BudgetAmount = 100
)

$ErrorActionPreference = "Stop"

# PowerShell 5.1-safe native az query wrapper (prevents stderr 2>$null NativeCommandError)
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
    Write-Host "Azure CLI (az) is not installed. Install via: winget install Microsoft.AzureCLI" -ForegroundColor Red
    exit 1
}

$accountJson = Invoke-AzQuery @("account", "show", "--output", "json")
if ([string]::IsNullOrWhiteSpace($accountJson)) {
    Write-Host "Not signed in to Azure CLI. Run 'az login' first." -ForegroundColor Red
    exit 1
}
$account = $accountJson | ConvertFrom-Json

$subId = $account.id
$startDate = (Get-Date -Day 1).ToString("yyyy-MM-dd")
$endDate = (Get-Date -Day 1).AddYears(1).ToString("yyyy-MM-dd")

Write-Host "Configuring `$$BudgetAmount monthly budget '$BudgetName' on subscription '$($account.name)' ($subId)..." -ForegroundColor Cyan

$body = @{
    properties = @{
        category      = "Cost"
        amount        = $BudgetAmount
        timeGrain     = "Monthly"
        timePeriod    = @{
            startDate = $startDate
            endDate   = $endDate
        }
        notifications = @{
            Actual_20_Percent = @{
                enabled       = $true
                operator      = "GreaterThanOrEqualTo"
                threshold     = 20
                contactEmails = @($AlertEmail)
                thresholdType = "Actual"
            }
            Actual_50_Percent = @{
                enabled       = $true
                operator      = "GreaterThanOrEqualTo"
                threshold     = 50
                contactEmails = @($AlertEmail)
                thresholdType = "Actual"
            }
            Actual_80_Percent = @{
                enabled       = $true
                operator      = "GreaterThanOrEqualTo"
                threshold     = 80
                contactEmails = @($AlertEmail)
                thresholdType = "Actual"
            }
        }
    }
} | ConvertTo-Json -Depth 8

$tmpJson = [System.IO.Path]::GetTempFileName()
try {
    [System.IO.File]::WriteAllText($tmpJson, $body, (New-Object System.Text.UTF8Encoding($false)))
    $uri = "https://management.azure.com/subscriptions/$subId/providers/Microsoft.Consumption/budgets/${BudgetName}?api-version=2023-11-01"
    $prev = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        az rest --method put --uri $uri --body "@$tmpJson" --output none
        $restExit = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prev
    }
    if ($restExit -ne 0) {
        Write-Host ""
        Write-Host "NOTE: Some Azure for Students offers restrict API budget creation." -ForegroundColor Yellow
        Write-Host "Create the exact same `$20 / `$50 / `$80 alerts in Azure Portal:" -ForegroundColor Yellow
        Write-Host "  Portal -> Cost Management + Billing -> Budgets -> + Add -> Monthly `$100 -> Alerts at 20%, 50%, 80%." -ForegroundColor Yellow
        exit 1
    }
    Write-Host "Budget '$BudgetName' active: email alerts set at 20% (`$$([math]::Round($BudgetAmount * 0.2))), 50% (`$$([math]::Round($BudgetAmount * 0.5))), and 80% (`$$([math]::Round($BudgetAmount * 0.8)))." -ForegroundColor Green
} finally {
    if (Test-Path $tmpJson) { Remove-Item $tmpJson -Force -ErrorAction SilentlyContinue }
}
