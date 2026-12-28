# Generate a local 2048-bit RSA PKCS#8 private key for tenant-service X-Workspace-Token signing.
# Output is written under gateway/certs/ which is git-ignored. NEVER commit private keys!
param(
    [string]$OutputPath = "d:\dev\Invox\gateway\certs\workspace-private.pem"
)

$openssl = (Get-Command openssl -ErrorAction SilentlyContinue).Source
if (-not $openssl) {
    $gitOpenssl = "C:\Program Files\Git\usr\bin\openssl.exe"
    if (Test-Path $gitOpenssl) { $openssl = $gitOpenssl }
}
if (-not $openssl) {
    Write-Host "openssl not found. Install OpenSSL or Git for Windows (includes openssl.exe)." -ForegroundColor Red
    exit 1
}

$outDir = Split-Path $OutputPath -Parent
New-Item -ItemType Directory -Force $outDir | Out-Null

if (Test-Path $OutputPath) {
    Write-Host "Key already exists at $OutputPath. Delete it first if you want to rotate." -ForegroundColor Yellow
    exit 0
}

& $openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out $OutputPath
if ($LASTEXITCODE -ne 0) {
    Write-Host "openssl key generation failed ($LASTEXITCODE)." -ForegroundColor Red
    exit $LASTEXITCODE
}

Write-Host "Generated PKCS#8 RSA-2048 private key at $OutputPath" -ForegroundColor Green
Write-Host "Set WORKSPACE_TOKEN_PRIVATE_KEY_PATH=$OutputPath in your local .env (git-ignored)." -ForegroundColor Cyan
