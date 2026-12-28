# INVOX SaaS - Local Database Reset Script
# Truncates local PostgreSQL tenant tables without embedding any credentials.

Write-Host "=====================================================" -ForegroundColor Cyan
Write-Host "       INVOX SaaS - Environment Reset Tool           " -ForegroundColor Cyan
Write-Host "=====================================================" -ForegroundColor Cyan

if ([string]::IsNullOrWhiteSpace($env:DB_PASSWORD)) {
    Write-Error "DB_PASSWORD environment variable is required and cannot be blank. Set `$env:DB_PASSWORD before running this script."
    exit 1
}

$dbHost = if (-not [string]::IsNullOrWhiteSpace($env:DB_HOST)) { $env:DB_HOST } else { "localhost" }
$dbPort = if (-not [string]::IsNullOrWhiteSpace($env:DB_PORT)) { $env:DB_PORT } else { "5432" }
$dbName = if (-not [string]::IsNullOrWhiteSpace($env:DB_NAME)) { $env:DB_NAME } else { "invox_db" }
$dbUser = if (-not [string]::IsNullOrWhiteSpace($env:DB_USERNAME)) { $env:DB_USERNAME } else { "postgres" }

Write-Host "`n[1/1] Resetting Local PostgreSQL Database ($dbName on ${dbHost}:${dbPort})..." -ForegroundColor Yellow

$previousPgPassword = $env:PGPASSWORD
$env:PGPASSWORD = $env:DB_PASSWORD

try {
    psql -U $dbUser -h $dbHost -p $dbPort -d $dbName -v ON_ERROR_STOP=1 -c "TRUNCATE TABLE tenant_users, tenants CASCADE;"
    if ($LASTEXITCODE -ne 0) {
        Write-Error "PostgreSQL reset failed with exit code $LASTEXITCODE."
        exit $LASTEXITCODE
    }
    Write-Host "[SUCCESS] Truncated 'tenants' and 'tenant_users' tables." -ForegroundColor Green
} catch {
    Write-Error "PostgreSQL error: $($_.Exception.Message)"
    exit 1
} finally {
    if ($null -eq $previousPgPassword) {
        Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue
    } else {
        $env:PGPASSWORD = $previousPgPassword
    }
}

Write-Host "`n=====================================================" -ForegroundColor Cyan
Write-Host "   Reset Complete! Clean slate ready for testing.    " -ForegroundColor Cyan
Write-Host "=====================================================" -ForegroundColor Cyan
