# Shared helpers for install.ps1 / uninstall.ps1. Plain ASCII on purpose (Windows PowerShell 5.1 reads scripts without a
# BOM in the ANSI code page). Accounts are given by SID, never by name: names are translated on Russian/Uzbek Windows.

$script:AppService = 'MedClinicServer'
$script:DbService = 'MedClinicDB'
$script:FirewallRule = 'MedClinicServer-HTTP'
$script:Sid = @{
    System         = '*S-1-5-18'
    LocalService   = '*S-1-5-19'
    NetworkService = '*S-1-5-20'
    Administrators = '*S-1-5-32-544'
}

function Write-Step([string] $text) { Write-Host ''; Write-Host "==> $text" }

# Runs a console program, echoes its output into the log and throws on a non-zero exit code.
# 'Continue' inside: in Windows PowerShell 5.1 a redirected stderr line would otherwise become a terminating error.
function Invoke-Native {
    param([Parameter(Mandatory)] [string] $Exe, [string[]] $Arguments = @(), [string] $InputText, [switch] $Quiet)
    $ErrorActionPreference = 'Continue'
    if ($PSBoundParameters.ContainsKey('InputText')) {
        $output = $InputText | & $Exe @Arguments 2>&1
    } else {
        $output = & $Exe @Arguments 2>&1
    }
    $code = $LASTEXITCODE
    if (-not $Quiet) { $output | ForEach-Object { Write-Host "    $_" } }
    if ($code -ne 0) { throw "$([IO.Path]::GetFileName($Exe)) failed (exit code $code)" }
    return $output
}

function New-Secret {
    $bytes = New-Object byte[] 24
    $rng = New-Object System.Security.Cryptography.RNGCryptoServiceProvider
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    return -join ($bytes | ForEach-Object { $_.ToString('x2') })
}

function Read-Properties([string] $path) {
    $map = @{}
    if (Test-Path $path) {
        foreach ($line in [IO.File]::ReadAllLines($path)) {
            if ($line -match '^\s*([^#!][^=]*?)\s*=\s*(.*)$') { $map[$Matches[1]] = $Matches[2] }
        }
    }
    return $map
}

function Write-TextFile([string] $path, [string] $text) {
    [IO.File]::WriteAllText($path, $text, (New-Object System.Text.UTF8Encoding($false)))
}

function Set-Acl-Grants([string] $path, [string[]] $grants, [switch] $Reset) {
    $arguments = @($path)
    if ($Reset) { $arguments += @('/inheritance:r', '/grant:r') } else { $arguments += '/grant' }
    $arguments += $grants
    Invoke-Native -Exe 'icacls.exe' -Arguments $arguments -Quiet | Out-Null
}

function Get-ServiceOrNull([string] $name) { Get-Service -Name $name -ErrorAction SilentlyContinue }

function Stop-ServiceIfRunning([string] $name) {
    $svc = Get-ServiceOrNull $name
    if ($svc -and $svc.Status -ne 'Stopped') {
        Write-Host "    stopping $name"
        Stop-Service -Name $name -Force
        $svc.WaitForStatus('Stopped', [TimeSpan]::FromMinutes(3))
    }
}

function Remove-ServiceIfPresent([string] $name) {
    if (Get-ServiceOrNull $name) {
        Stop-ServiceIfRunning $name
        Invoke-Native -Exe 'sc.exe' -Arguments @('delete', $name) | Out-Null
    }
}

# Windows starts a crashed service again after 10 s, 30 s, then every 60 s (counter reset after an hour). failureflag:
# also when the service stops itself with an error code, not only when its process disappears.
function Set-RestartOnFailure([string] $name) {
    Invoke-Native -Exe 'sc.exe' -Arguments @('failure', $name, 'reset=', '3600', 'actions=', 'restart/10000/restart/30000/restart/60000') -Quiet | Out-Null
    Invoke-Native -Exe 'sc.exe' -Arguments @('failureflag', $name, '1') -Quiet | Out-Null
}

function Test-PortFree([int] $port) {
    -not (Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue)
}

function Get-LanAddresses {
    Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
        Where-Object { $_.IPAddress -notlike '127.*' -and $_.IPAddress -notlike '169.254.*' } |
        Select-Object -ExpandProperty IPAddress
}

function Get-Url([string] $hostName, [int] $port, [switch] $Tls) {
    $scheme, $default = if ($Tls) { 'https', 443 } else { 'http', 80 }
    if ($port -eq $default) { "${scheme}://$hostName" } else { "${scheme}://${hostName}:$port" }
}
