# Renews the Clinic Server https certificate when it is due (under 180 days left) or when the server's network
# addresses changed. Run by the scheduled task "MedClinic certificate renewal" as SYSTEM, weekly and at startup; the
# app reloads the new file by itself. -Force renews now (technician, tests). Does nothing while https is off.
# Plain ASCII on purpose (Windows PowerShell 5.1).
[CmdletBinding()]
param(
    [string] $DataDir = (Join-Path $env:ProgramData 'MedClinic'),
    [switch] $Force
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')
. (Join-Path $PSScriptRoot 'tls.ps1')

$log = Join-Path $DataDir 'logs\certificate-renewal.log'
Start-Transcript -Path $log | Out-Null
try {
    $app = Read-Properties (Join-Path $DataDir 'config\clinic.properties')
    $password = $app["$TlsBundleKey.keystore.password"]
    if ($app['server.ssl.bundle'] -ne 'clinic' -or -not $password) { Write-Host 'https is off: nothing to do'; exit 0 }
    $renewed = Update-ServerCertificate (Join-Path $DataDir 'config\tls') $password -Force:$Force
    Write-Host $(if ($renewed) { 'renewed' } else { 'still valid, nothing to do' })
    exit 0
} catch {
    Write-Host "FAILED: $($_.Exception.Message)"
    Write-Host $_.ScriptStackTrace
    exit 1
} finally {
    Stop-Transcript | Out-Null
}
