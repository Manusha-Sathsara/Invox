# Permanently delete the Invox Azure demo Resource Group (rg-invox-demo) to stop all billing.
param(
    [string]$ResourceGroup = "rg-invox-demo",
    [switch]$ConfirmDelete
)

$ErrorActionPreference = "Stop"

if (-not (Get-Command az -ErrorAction SilentlyContinue)) {
    Write-Host "Azure CLI (az) is not installed." -ForegroundColor Red
    exit 1
}

if (-not $ConfirmDelete) {
    Write-Host "WARNING: This permanently deletes Resource Group '$ResourceGroup' and ALL resources inside it (PostgreSQL database, Container Apps, logs)." -ForegroundColor Red
    $typed = Read-Host "Type '$ResourceGroup' to confirm permanent deletion"
    if ($typed -ne $ResourceGroup) {
        Write-Host "Aborted. Resource Group '$ResourceGroup' was NOT deleted." -ForegroundColor Yellow
        exit 0
    }
}

Write-Host "Deleting Resource Group '$ResourceGroup'..." -ForegroundColor Yellow
az group delete --name $ResourceGroup --yes --no-wait
if ($LASTEXITCODE -ne 0) { exit 1 }

Write-Host "Deletion initiated for '$ResourceGroup'. Verify completion in Azure Portal or with: az group show -n $ResourceGroup" -ForegroundColor Green
