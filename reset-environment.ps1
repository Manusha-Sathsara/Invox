# INVOX SaaS - Local Database Reset Script
# Truncates data tables across all 6 per-service PostgreSQL schemas while
# preserving Flyway's flyway_schema_history tables.
#
# Usage:
#   $env:DB_PASSWORD = "..."
#   .\reset-environment.ps1               # Truncate data tables in existing schemas (keeps Flyway history)
#   .\reset-environment.ps1 -DropSchemas  # Full clean slate: drop all 6 schemas (Flyway recreates on startup)

param(
    [switch]$DropSchemas
)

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

$modeLabel = if ($DropSchemas) { "DROP SCHEMAS (full clean slate)" } else { "TRUNCATE data tables (preserve flyway_schema_history)" }
Write-Host "`n[1/1] Resetting Local PostgreSQL Database ($dbName on ${dbHost}:${dbPort}) - $modeLabel..." -ForegroundColor Yellow

$previousPgPassword = $env:PGPASSWORD
$env:PGPASSWORD = $env:DB_PASSWORD

$resetSql = if ($DropSchemas) {
    "DROP SCHEMA IF EXISTS tenant, customer, product, invoice, payment, notification CASCADE;"
} else {
    @'
DO $$
DECLARE
    truncate_list text;
BEGIN
    SELECT string_agg(format('%I.%I', schemaname, tablename), ', ' ORDER BY schemaname, tablename)
      INTO truncate_list
      FROM pg_tables
     WHERE schemaname IN ('tenant', 'customer', 'product', 'invoice', 'payment', 'notification')
       AND tablename <> 'flyway_schema_history';

    IF truncate_list IS NULL THEN
        RAISE NOTICE 'No Invox data tables found to truncate.';
    ELSE
        EXECUTE 'TRUNCATE TABLE ' || truncate_list || ' RESTART IDENTITY CASCADE';
        RAISE NOTICE 'Truncated tables: %', truncate_list;
    END IF;
END $$;
'@
}

try {
    psql -U $dbUser -h $dbHost -p $dbPort -d $dbName -v ON_ERROR_STOP=1 -c $resetSql
    if ($LASTEXITCODE -ne 0) {
        Write-Error "PostgreSQL reset failed with exit code $LASTEXITCODE."
        exit $LASTEXITCODE
    }
    if ($DropSchemas) {
        Write-Host "[SUCCESS] Dropped schemas: tenant, customer, product, invoice, payment, notification. Flyway will recreate them on next startup." -ForegroundColor Green
    } else {
        Write-Host "[SUCCESS] Truncated data tables across all 6 schemas (flyway_schema_history preserved)." -ForegroundColor Green
    }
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
