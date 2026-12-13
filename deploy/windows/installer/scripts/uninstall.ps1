# Removes the Clinic Server services, firewall rule and shortcut. Started by the uninstaller as Administrator.
# The clinic's data (C:\ProgramData\MedClinic: database, backups, recovery-key-protected files, settings) is NEVER
# deleted here: patient records must survive a mistaken uninstall. Installing again reuses it.
# Plain ASCII on purpose (Windows PowerShell 5.1).
[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $AppDir,
    [string] $DataDir = (Join-Path $env:ProgramData 'MedClinic')
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')
. (Join-Path $PSScriptRoot 'tls.ps1')

$logDir = Join-Path $DataDir 'logs'
New-Item -ItemType Directory -Force -Path $logDir | Out-Null
Start-Transcript -Path (Join-Path $logDir ("uninstall-{0:yyyyMMdd-HHmmss}.log" -f (Get-Date))) | Out-Null
try {
    Write-Step 'Stopping and removing the services'
    Remove-ServiceIfPresent $AppService
    Remove-ServiceIfPresent $DbService

    # The clinic CA stays in the certificate store, like the data: installing again keeps staff computers trusting it.
    Write-Step 'Firewall rule, certificate renewal task and shortcut'
    Unregister-RenewTask
    Get-NetFirewallRule -Name $FirewallRule -ErrorAction SilentlyContinue | Remove-NetFirewallRule
    Remove-Item (Join-Path ([Environment]::GetFolderPath('CommonDesktopDirectory')) 'MedClinic.url') -ErrorAction SilentlyContinue

    Write-Step 'Program files'
    foreach ($d in @('server', 'server.previous', 'pgsql', 'pgsql.previous', 'staging')) {
        $path = Join-Path $AppDir $d
        if (Test-Path $path) { Remove-Item $path -Recurse -Force }
    }
    Write-Step "Done. The clinic's data was kept in $DataDir"
    exit 0
} catch {
    Write-Host "FAILED: $($_.Exception.Message)"
    exit 1
} finally {
    Stop-Transcript | Out-Null
}
