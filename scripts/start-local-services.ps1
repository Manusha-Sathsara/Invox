# Start all 6 Invox Spring Boot microservices locally (ports 8081-8086) using pre-built JARs.
# Reads local config from root .env via Spring Boot config import. Press Ctrl+C to stop all 6.
param(
    [string]$LogDir = (Join-Path $env:TEMP "invox-local-logs"),
    [switch]$Rebuild
)

$ErrorActionPreference = "Stop"
$repoRoot = Split-Path $PSScriptRoot -Parent
$servicesDir = Join-Path $repoRoot "services"
New-Item -ItemType Directory -Force $LogDir | Out-Null

$services = @(
    @{ Name = "tenant-service";           Port = 8081 },
    @{ Name = "customer-service";         Port = 8082 },
    @{ Name = "product-service";          Port = 8083 },
    @{ Name = "invoice-service";          Port = 8084 },
    @{ Name = "payment-service";          Port = 8085 },
    @{ Name = "notification-pdf-service"; Port = 8086 }
)

$missingJar = $false
foreach ($svc in $services) {
    $jar = Join-Path $servicesDir "$($svc.Name)\target\$($svc.Name)-1.0.0-SNAPSHOT.jar"
    if (-not (Test-Path $jar)) { $missingJar = $true }
}

if ($Rebuild -or $missingJar) {
    Write-Host "Building Invox microservice JARs (skipping tests)..." -ForegroundColor Cyan
    Push-Location $servicesDir
    try {
        & ".\mvnw.cmd" -DskipTests package
        if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    } finally {
        Pop-Location
    }
}

$procs = @()
try {
    foreach ($svc in $services) {
        $jar = Join-Path $servicesDir "$($svc.Name)\target\$($svc.Name)-1.0.0-SNAPSHOT.jar"
        $outLog = Join-Path $LogDir "$($svc.Name).out.log"
        $errLog = Join-Path $LogDir "$($svc.Name).err.log"
        $p = Start-Process -FilePath "java" `
            -ArgumentList @("-Xms64m", "-Xmx256m", "-jar", $jar) `
            -WorkingDirectory $repoRoot `
            -RedirectStandardOutput $outLog `
            -RedirectStandardError $errLog `
            -NoNewWindow `
            -PassThru
        $procs += $p
        Write-Host ("Started {0,-26} port={1}  PID={2}" -f $svc.Name, $svc.Port, $p.Id) -ForegroundColor Green
    }
    Write-Host "Logs directory: $LogDir" -ForegroundColor Cyan
    Write-Host "All 6 microservices running. Stop this task or press Ctrl+C to shut them down." -ForegroundColor Yellow

    # Keep daemon alive while any child service is running
    while ($true) {
        $alive = $procs | Where-Object { -not $_.HasExited }
        if ($alive.Count -eq 0) {
            Write-Host "All microservice processes have exited." -ForegroundColor Red
            exit 1
        }
        Start-Sleep -Seconds 5
    }
} finally {
    foreach ($p in $procs) {
        if ($p -and -not $p.HasExited) {
            Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue
        }
    }
}
