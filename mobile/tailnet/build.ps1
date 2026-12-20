# PowerShell 7. Supply explicit paths or set the corresponding toolchain variables.
param(
    [string]$GoRoot = $env:GOROOT,
    [string]$GoPath = $env:GOPATH,
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$Jdk = $env:JAVA_HOME
)
$ErrorActionPreference = 'Stop'
if (-not $Sdk -or -not $Jdk) { throw 'Set ANDROID_HOME and JAVA_HOME or supply -Sdk and -Jdk.' }
if (-not $GoRoot) { $GoRoot = go env GOROOT }
if (-not $GoRoot -or -not (Test-Path -LiteralPath "$GoRoot/bin")) { throw 'Set -GoRoot to your Go installation.' }
$env:GOROOT = $GoRoot
$env:PATH = "$GoRoot/bin;$env:PATH"
if (-not $GoPath) { $GoPath = go env GOPATH }
if (-not $GoPath) { throw 'Set -GoPath to your Go workspace.' }
$env:GOPATH = $GoPath
$env:PATH = "$GoPath/bin;$Jdk/bin;$env:PATH"
$env:JAVA_HOME = $Jdk
$env:ANDROID_HOME = $Sdk
$env:ANDROID_NDK_HOME = "$Sdk/ndk/27.2.12479018"
Push-Location $PSScriptRoot
try {
    go mod download
    if ($LASTEXITCODE) { throw 'Go dependency resolution failed' }
    go install golang.org/x/mobile/cmd/gomobile@v0.0.0-20261117202452-47699113848a
    if ($LASTEXITCODE) { throw 'gomobile install failed' }
    gomobile init
    if ($LASTEXITCODE) { throw 'gomobile initialization failed' }
    go test ./...
    if ($LASTEXITCODE) { throw 'Tailnet tests failed' }
    New-Item -ItemType Directory -Force '../android/tailnet' | Out-Null
    gomobile bind '-target=android/arm64,android/amd64' -androidapi 26 '-ldflags=-s -w -extldflags=-Wl,-z,max-page-size=16384' -o ../android/tailnet/pebrel-tailnet.aar .
    if ($LASTEXITCODE) { throw 'Native build failed' }
    python collect_licenses.py
    if ($LASTEXITCODE) { throw 'License collection failed' }
} finally { Pop-Location }
