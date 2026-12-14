# Removes the Vendor Platform services, backup task and shortcut. Started by the uninstaller as Administrator.
# The data (C:\ProgramData\MedClinicVendor: database, license signing key, backups, settings) is NEVER deleted here:
# losing the signing key means re-issuing every clinic's license. Installing again reuses it.
# Plain ASCII on purpose (Windows PowerShell 5.1).
[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $AppDir,
    [string] $DataDir = (Join-Path $env:ProgramData 'MedClinicVendor')
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')

$logDir = Join-Path $DataDir 'logs'
New-Item -ItemType Directory -Force -Path $logDir | Out-Null
Start-Transcript -Path (Join-Path $logDir ("uninstall-{0:yyyyMMdd-HHmmss}.log" -f (Get-Date))) | Out-Null
try {
    Write-Step 'Stopping and removing the services'
    Remove-ServiceIfPresent 'MedClinicVendor'
    Remove-ServiceIfPresent 'MedClinicVendorDB'

    Write-Step 'Backup task and shortcut'
    Unregister-ScheduledTask -TaskName 'MedClinic Vendor backup' -Confirm:$false -ErrorAction SilentlyContinue
    Remove-Item (Join-Path ([Environment]::GetFolderPath('CommonDesktopDirectory')) 'MedClinic Vendor.url') -ErrorAction SilentlyContinue

    Write-Step 'Program files'
    foreach ($d in @('server', 'server.previous', 'pgsql', 'pgsql.previous', 'staging')) {
        $path = Join-Path $AppDir $d
        if (Test-Path $path) { Remove-Item $path -Recurse -Force }
    }
    Write-Step "Done. The vendor data and the license signing key were kept in $DataDir"
    exit 0
} catch {
    Write-Host "FAILED: $($_.Exception.Message)"
    exit 1
} finally {
    Stop-Transcript | Out-Null
}
