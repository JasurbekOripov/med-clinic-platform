# HTTPS inside the clinic network, without the internet and without buying a certificate: the server gets its own
# certificate authority (CA) and a server certificate signed by it. Staff computers trust the CA once (a one-click
# file the installer leaves in Public Documents); the server certificate is then renewed here, silently, for years.
#
#   CA          LocalMachine\My, key NOT exportable, 10 years. Name constraints: it can only vouch for "localhost" and
#               private network addresses, so even a stolen CA key cannot impersonate a real website to staff PCs.
#   Server      <DataDir>\config\tls\server.p12 (random password in clinic.properties, readable by the app account).
#               Renewed when under $RenewBeforeDays days are left or the server's network addresses changed; the app
#               reloads the file by itself (spring.ssl.bundle ... reload-on-update), no restart.
#
# ASSUMPTION: Chrome and Edge accept certificates of a locally installed CA for up to 825 days (the 398-day and shorter
# limits apply to publicly trusted CAs only). Firefox uses the Windows store only with security.enterprise_roots.enabled.
# Dot-sourced after common.ps1. Plain ASCII on purpose (Windows PowerShell 5.1).

$script:CaFriendlyName = 'MedClinic Local CA'
$script:ServerFriendlyName = 'MedClinic Server'
$script:TlsBundleKey = 'spring.ssl.bundle.jks.clinic'
$script:RenewTaskName = 'MedClinic certificate renewal'
$script:ServerCertDays = 825
$script:RenewBeforeDays = 180
# The only networks the CA may vouch for (name constraints), as address + mask. 127.x is for the server itself.
$script:PermittedNetworks = @(
    @('10.0.0.0', '255.0.0.0'), @('172.16.0.0', '255.240.0.0'), @('192.168.0.0', '255.255.0.0'), @('127.0.0.0', '255.0.0.0')
)

function Test-PermittedAddress([string] $ip) {
    $a = [Net.IPAddress]::Parse($ip).GetAddressBytes()
    foreach ($n in $PermittedNetworks) {
        $net = [Net.IPAddress]::Parse($n[0]).GetAddressBytes()
        $mask = [Net.IPAddress]::Parse($n[1]).GetAddressBytes()
        $match = $true
        for ($i = 0; $i -lt 4; $i++) { if (($a[$i] -band $mask[$i]) -ne $net[$i]) { $match = $false } }
        if ($match) { return $true }
    }
    return $false
}

# The names the server certificate covers, sorted: localhost, 127.0.0.1 and this computer's private IPv4 addresses.
function Get-ServerNames {
    $ips = @(Get-LanAddresses | Where-Object { $_ -and (Test-PermittedAddress $_) }) + '127.0.0.1'
    return @('DNS:localhost') + @($ips | Sort-Object -Unique | ForEach-Object { "IP:$_" })
}

# DER (ASN.1) helpers: .NET Framework has no builder for the name constraints extension. The leading comma keeps
# PowerShell from unrolling the returned byte array into separate objects.
function ConvertTo-Der([int] $tag, [byte[]] $content) {
    $n = $content.Length
    if ($n -lt 0x80) { $len = @($n) }
    elseif ($n -lt 0x100) { $len = @(0x81, $n) }
    else { $len = @(0x82, ($n -shr 8), ($n -band 0xFF)) }
    return , [byte[]](@($tag) + $len + $content)
}

function New-NameConstraintsExtension {
    # GeneralSubtree ::= SEQUENCE { base GeneralName }; dNSName is [2] IA5String, iPAddress is [7] address + mask.
    $subtrees = New-Object System.Collections.Generic.List[byte]
    $subtrees.AddRange((ConvertTo-Der 0x30 (ConvertTo-Der 0x82 ([Text.Encoding]::ASCII.GetBytes('localhost')))))
    foreach ($n in $PermittedNetworks) {
        $bytes = [byte[]]([Net.IPAddress]::Parse($n[0]).GetAddressBytes() + [Net.IPAddress]::Parse($n[1]).GetAddressBytes())
        $subtrees.AddRange((ConvertTo-Der 0x30 (ConvertTo-Der 0x87 $bytes)))
    }
    # NameConstraints ::= SEQUENCE { permittedSubtrees [0] }; RFC 5280 wants it critical.
    $der = ConvertTo-Der 0x30 (ConvertTo-Der 0xA0 $subtrees.ToArray())
    return New-Object System.Security.Cryptography.X509Certificates.X509Extension('2.5.29.30', $der, $true)
}

function New-SanExtension([string[]] $names) {
    $builder = New-Object System.Security.Cryptography.X509Certificates.SubjectAlternativeNameBuilder
    foreach ($name in $names) {
        if ($name.StartsWith('DNS:')) { $builder.AddDnsName($name.Substring(4)) }
        else { $builder.AddIpAddress([Net.IPAddress]::Parse($name.Substring(3))) }
    }
    return $builder.Build($false)
}

function Get-ClinicCa {
    Get-ChildItem Cert:\LocalMachine\My | Where-Object {
        $_.FriendlyName -eq $CaFriendlyName -and $_.HasPrivateKey -and $_.NotAfter -gt (Get-Date).AddDays($ServerCertDays)
    } | Sort-Object NotAfter -Descending | Select-Object -First 1
}

# Returns the CA, creating it the first time. A new CA means staff computers must trust it again (they were told
# where the file is), so it is only created when none is usable.
function Initialize-ClinicCa {
    $ca = Get-ClinicCa
    if ($ca) { return $ca }
    Write-Host '    creating the clinic certificate authority'
    $basic = New-Object System.Security.Cryptography.X509Certificates.X509BasicConstraintsExtension($true, $true, 0, $true)
    return New-SelfSignedCertificate -Type Custom -Subject "CN=MedClinic Local CA ($env:COMPUTERNAME)" `
        -FriendlyName $CaFriendlyName -CertStoreLocation Cert:\LocalMachine\My `
        -KeyAlgorithm RSA -KeyLength 3072 -HashAlgorithm SHA256 -KeyExportPolicy NonExportable `
        -KeyUsage CertSign, CRLSign -KeyUsageProperty Sign -NotAfter (Get-Date).AddYears(10) `
        -Extension @($basic, (New-NameConstraintsExtension))
}

# Trust for the server itself (its own browser and the installer's health check) and the file for staff computers.
function Publish-ClinicCa($ca) {
    $root = Get-ChildItem Cert:\LocalMachine\Root | Where-Object { $_.Thumbprint -eq $ca.Thumbprint }
    if (-not $root) {
        $store = New-Object System.Security.Cryptography.X509Certificates.X509Store('Root', 'LocalMachine')
        $store.Open('ReadWrite')
        try { $store.Add((New-Object System.Security.Cryptography.X509Certificates.X509Certificate2(, $ca.RawData))) }
        finally { $store.Close() }
    }
    $dir = Join-Path ([Environment]::GetFolderPath('CommonDocuments')) 'MedClinic'
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    [IO.File]::WriteAllBytes((Join-Path $dir 'MedClinic-CA.cer'), $ca.RawData)
    $cmd = @(
        '@echo off',
        'rem Makes this computer trust the MedClinic server (https). Copy this folder to the computer, then right-click',
        'rem this file and choose "Run as administrator". Restart the browser afterwards.',
        'net session >nul 2>&1 || (echo Please right-click this file and choose "Run as administrator". & pause & exit /b 1)',
        'certutil -addstore -f Root "%~dp0MedClinic-CA.cer" || (pause & exit /b 1)',
        'echo Done. Restart the browser.',
        'pause'
    ) -join "`r`n"
    Write-TextFile (Join-Path $dir 'install-clinic-certificate.cmd') ($cmd + "`r`n")
    return $dir
}

# Makes sure <tlsDir>\server.p12 holds a current certificate for this computer's addresses. $state remembers what the
# file holds (expiry and names), so nothing is renewed without a reason. Returns $true when the file was written.
function Update-ServerCertificate([string] $tlsDir, [string] $password, [switch] $Force) {
    $p12 = Join-Path $tlsDir 'server.p12'
    $stateFile = Join-Path $tlsDir 'server.state'
    $names = Get-ServerNames
    $state = Read-Properties $stateFile
    $due = $Force -or -not (Test-Path $p12) -or $state['names'] -ne ($names -join ',') -or
        $state['password'] -ne (Get-PasswordTag $password) -or
        -not $state['not-after'] -or [DateTime]::Parse($state['not-after'], [Globalization.CultureInfo]::InvariantCulture, 'RoundtripKind').ToUniversalTime() -lt (Get-Date).ToUniversalTime().AddDays($RenewBeforeDays)
    if (-not $due) { return $false }

    $ca = Initialize-ClinicCa
    $basic = New-Object System.Security.Cryptography.X509Certificates.X509BasicConstraintsExtension($false, $false, 0, $false)
    $oids = New-Object System.Security.Cryptography.OidCollection
    $oids.Add((New-Object System.Security.Cryptography.Oid('1.3.6.1.5.5.7.3.1'))) | Out-Null
    $eku = New-Object System.Security.Cryptography.X509Certificates.X509EnhancedKeyUsageExtension($oids, $false)
    $cert = New-SelfSignedCertificate -Type Custom -Subject "CN=MedClinic Server ($env:COMPUTERNAME)" `
        -FriendlyName $ServerFriendlyName -Signer $ca -CertStoreLocation Cert:\LocalMachine\My `
        -KeyAlgorithm RSA -KeyLength 2048 -HashAlgorithm SHA256 -KeyExportPolicy Exportable `
        -KeyUsage DigitalSignature, KeyEncipherment -NotBefore (Get-Date).AddDays(-1) -NotAfter (Get-Date).AddDays($ServerCertDays) `
        -Extension @($basic, $eku, (New-SanExtension $names))
    try {
        New-Item -ItemType Directory -Force -Path $tlsDir | Out-Null
        $tmp = "$p12.new"
        $secure = ConvertTo-SecureString $password -AsPlainText -Force
        $options = @{ Cert = $cert; FilePath = $tmp; Password = $secure; ChainOption = 'EndEntityCertOnly' }
        if ((Get-Command Export-PfxCertificate).Parameters.ContainsKey('CryptoAlgorithmOption')) { $options.CryptoAlgorithmOption = 'AES256_SHA256' }
        Export-PfxCertificate @options | Out-Null
        # Replace in one step: the running app may read the file at any moment. [NullString]: PowerShell would pass
        # $null to .NET as "" ("no backup file" must be a real null).
        if (Test-Path $p12) { [IO.File]::Replace($tmp, $p12, [NullString]::Value) } else { [IO.File]::Move($tmp, $p12) }
    } finally {
        # The file is the only copy the app needs; no exportable server key stays in the machine store.
        Remove-Item -Path "Cert:\LocalMachine\My\$($cert.Thumbprint)" -DeleteKey -ErrorAction SilentlyContinue
    }
    Write-TextFile $stateFile ("not-after={0}`r`nnames={1}`r`npassword={2}`r`n" -f
        $cert.NotAfter.ToUniversalTime().ToString('o'), ($names -join ','), (Get-PasswordTag $password))
    Write-Host "    server certificate for $($names -join ', '), valid until $($cert.NotAfter.ToString('yyyy-MM-dd'))"
    return $true
}

# A short fingerprint of the keystore password: a changed password in clinic.properties forces a new file, without
# writing the password itself into the state file.
function Get-PasswordTag([string] $password) {
    $sha = [Security.Cryptography.SHA256]::Create()
    try { return -join ($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($password))[0..7] | ForEach-Object { $_.ToString('x2') }) }
    finally { $sha.Dispose() }
}

# Weekly and at startup (a new IP address from the router), as SYSTEM: renews the server certificate when needed.
function Register-RenewTask([string] $appDir, [string] $dataDir) {
    $script = Join-Path $appDir 'scripts\renew-certificate.ps1'
    $action = New-ScheduledTaskAction -Execute "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" `
        -Argument "-NoProfile -ExecutionPolicy Bypass -File `"$script`" -DataDir `"$dataDir`""
    $startup = New-ScheduledTaskTrigger -AtStartup
    $startup.Delay = 'PT3M'
    $weekly = New-ScheduledTaskTrigger -Weekly -DaysOfWeek Sunday -At '03:30'
    $principal = New-ScheduledTaskPrincipal -UserId 'S-1-5-18' -LogonType ServiceAccount -RunLevel Highest
    $settings = New-ScheduledTaskSettingsSet -StartWhenAvailable -ExecutionTimeLimit (New-TimeSpan -Minutes 10)
    Register-ScheduledTask -TaskName $RenewTaskName -Action $action -Trigger @($startup, $weekly) -Principal $principal `
        -Settings $settings -Description 'Renews the MedClinic server https certificate when needed.' -Force | Out-Null
}

function Unregister-RenewTask {
    Unregister-ScheduledTask -TaskName $RenewTaskName -Confirm:$false -ErrorAction SilentlyContinue
}
