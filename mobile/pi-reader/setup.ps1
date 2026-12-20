#requires -Version 7.4
[CmdletBinding()]
param(
    [string]$Address,
    [ValidateRange(1024,65535)][int]$Port = 47631,
    [string]$AgentDirectory = (Join-Path $env:USERPROFILE '.pi/agent'),
    [switch]$ConfigureOnly
)
$ErrorActionPreference = 'Stop'
$OutputEncoding = [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)
if (-not $Address) {
    $candidates = @(Get-NetIPAddress -AddressFamily IPv4 | Where-Object {
        $parts = $_.IPAddress.Split('.')
        $parts[0] -eq '100' -and [int]$parts[1] -ge 64 -and [int]$parts[1] -le 127
    } | Select-Object -ExpandProperty IPAddress -Unique)
    if ($candidates.Count -ne 1) { throw '请用 -Address 指定本机 Tailscale IPv4 地址。' }
    $Address = $candidates[0]
}
$ip = [Net.IPAddress]::Parse($Address)
if ($ip.Equals([Net.IPAddress]::Any) -or $ip.Equals([Net.IPAddress]::IPv6Any)) { throw '不能绑定所有网卡。' }
$configDirectory = [IO.Path]::GetFullPath((Join-Path $AgentDirectory 'mobile-reader'))
New-Item -ItemType Directory -Path $configDirectory -Force | Out-Null
# Credentials stay readable only by this account and SYSTEM. Never print them.
$acl = [Security.AccessControl.DirectorySecurity]::new()
$acl.SetAccessRuleProtection($true, $false)
$identity = [Security.Principal.WindowsIdentity]::GetCurrent().User
foreach ($sid in @($identity, [Security.Principal.SecurityIdentifier]::new('S-1-5-18'))) {
    $acl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new(
        $sid, 'FullControl', 'ContainerInherit,ObjectInherit', 'None', 'Allow'))
}
[IO.FileSystemAclExtensions]::SetAccessControl([IO.DirectoryInfo]::new($configDirectory), $acl)
$configPath = Join-Path $configDirectory 'config.json'
if (Test-Path -LiteralPath $configPath) {
    $existing = Get-Content -LiteralPath $configPath -Raw | ConvertFrom-Json
    if ($existing.address -ne $Address -or $existing.port -ne $Port) {
        throw '已有不同地址的阅读配置。请先备份并移走 mobile-reader 目录，再重新配对。'
    }
    foreach ($name in @('cert.pem','key.pem')) {
        if (-not (Test-Path -LiteralPath (Join-Path $configDirectory $name))) { throw "配置不完整：$name" }
    }
} else {
    $rsa = [Security.Cryptography.RSA]::Create(2048)
    try {
        $request = [Security.Cryptography.X509Certificates.CertificateRequest]::new(
            'CN=Pi Mobile Reader', $rsa, [Security.Cryptography.HashAlgorithmName]::SHA256,
            [Security.Cryptography.RSASignaturePadding]::Pkcs1)
        $san = [Security.Cryptography.X509Certificates.SubjectAlternativeNameBuilder]::new()
        $san.AddIpAddress($ip)
        $request.CertificateExtensions.Add($san.Build())
        $cert = $request.CreateSelfSigned([DateTimeOffset]::UtcNow.AddMinutes(-5), [DateTimeOffset]::UtcNow.AddYears(2))
        [IO.File]::WriteAllText((Join-Path $configDirectory 'cert.pem'), $cert.ExportCertificatePem())
        [IO.File]::WriteAllText((Join-Path $configDirectory 'key.pem'), $rsa.ExportPkcs8PrivateKeyPem())
        $token = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32)).TrimEnd('=').Replace('+','-').Replace('/','_')
        @{address=$Address;port=$Port;token=$token} | ConvertTo-Json | Set-Content -LiteralPath $configPath -Encoding utf8NoBOM
    } finally { $rsa.Dispose() }
}
if (-not $ConfigureOnly) {
    & node (Join-Path $PSScriptRoot 'install-question-bridge.mjs') $AgentDirectory check
    if ($LASTEXITCODE -ne 0) { throw '提问插件版本不匹配，未更新阅读扩展。' }
    $extension = Join-Path $AgentDirectory 'extensions/pebrel-mobile-reader'
    $files = @('index.ts','server.mjs','router.mjs','projection.mjs','actions.mjs','interactions.mjs','question-bridge.mjs','files.mjs')
    $receiptPath = Join-Path $extension 'installation.json'
    $receipt = if (Test-Path -LiteralPath $receiptPath) { Get-Content -LiteralPath $receiptPath -Raw | ConvertFrom-Json -AsHashtable } else { @{} }
    foreach ($name in $files) {
        $target = Join-Path $extension $name
        if (Test-Path -LiteralPath $target) {
            $actual = (Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash
            $incoming = (Get-FileHash -LiteralPath (Join-Path $PSScriptRoot $name) -Algorithm SHA256).Hash
            if ($actual -ne $incoming -and $actual -ne $receipt[$name]) {
                throw "保留已有或手动修改的扩展文件：$name。请先备份并移走扩展目录。"
            }
        }
    }
    New-Item -ItemType Directory -Path $extension -Force | Out-Null
    $hashes = @{}
    foreach ($name in $files) {
        Copy-Item -LiteralPath (Join-Path $PSScriptRoot $name) -Destination (Join-Path $extension $name) -Force
        $hashes[$name] = (Get-FileHash -LiteralPath (Join-Path $extension $name) -Algorithm SHA256).Hash
    }
    $hashes | ConvertTo-Json | Set-Content -LiteralPath $receiptPath -Encoding utf8NoBOM
    & node (Join-Path $PSScriptRoot 'install-question-bridge.mjs') $AgentDirectory
    if ($LASTEXITCODE -ne 0) { throw '阅读扩展已更新，但问卷桥接安装失败；请查看上方错误。' }
}
Write-Output "Pi 阅读配置已就绪：$Address`:$Port。没有修改 Windows Pebrel。"
Write-Output '在官方 Pebrel 内重新启动 Pi，输入 /mobile-reader，在手机当前 Pi 阅读页粘贴配对信息。'
