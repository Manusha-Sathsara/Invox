# Export the WSO2 APIM public X.509 signing certificate (NO private key!)
# so Invox microservices can verify X-JWT-Assertion signatures offline.
param(
    [string]$ApimHome = "D:\dev\wso2am-4.7.0",
    [string]$Alias = "wso2carbon",
    [string]$OutputPath = "d:\dev\Invox\gateway\certs\apim-public.pem",
    [string]$StorePassword = $env:WSO2_KEYSTORE_PASSWORD
)

if ([string]::IsNullOrWhiteSpace($StorePassword)) {
    Write-Host "WSO2_KEYSTORE_PASSWORD not set. Default WSO2 local dev keystore password must be passed explicitly via -StorePassword or `$env:WSO2_KEYSTORE_PASSWORD." -ForegroundColor Red
    exit 1
}

$keystore = Join-Path $ApimHome "repository\resources\security\wso2carbon.jks"
if (-not (Test-Path $keystore)) {
    Write-Host "Keystore not found at: $keystore" -ForegroundColor Red
    exit 1
}

$keytool = (Get-Command keytool -ErrorAction SilentlyContinue).Source
if (-not $keytool -and $env:JAVA_HOME) {
    $candidate = Join-Path $env:JAVA_HOME "bin\keytool.exe"
    if (Test-Path $candidate) { $keytool = $candidate }
}
if (-not $keytool) {
    $javaCmd = (Get-Command java -ErrorAction SilentlyContinue).Source
    if ($javaCmd) {
        $candidate = Join-Path (Split-Path $javaCmd -Parent) "keytool.exe"
        if (Test-Path $candidate) { $keytool = $candidate }
    }
}
if (-not $keytool) {
    Write-Host "keytool not found. Install JDK 21+ or set JAVA_HOME." -ForegroundColor Red
    exit 1
}

$outDir = Split-Path $OutputPath -Parent
New-Item -ItemType Directory -Force $outDir | Out-Null

& $keytool -exportcert -rfc -alias $Alias -keystore $keystore -storepass $StorePassword -file $OutputPath
if ($LASTEXITCODE -ne 0) {
    Write-Host "keytool export failed ($LASTEXITCODE)." -ForegroundColor Red
    exit $LASTEXITCODE
}

Write-Host "Exported APIM public certificate to $OutputPath" -ForegroundColor Green
Write-Host "Set APIM_ASSERTION_PUBLIC_KEY_PATH=$OutputPath in your local .env (public cert only; git-ignored)." -ForegroundColor Cyan
