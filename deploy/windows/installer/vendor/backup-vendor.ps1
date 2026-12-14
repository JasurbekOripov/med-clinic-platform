# Nightly copy of the Vendor Platform database (clinics, licenses, devices: no patient data). Run by the scheduled task
# "MedClinic Vendor backup" as SYSTEM at 02:15, and after a missed night once the server is on again. A technician may
# run it by hand as Administrator. Settings: <DataDir>\config\backup.properties (directory, keep-days, mirror-directory).
#
# Each run: pg_dump (custom format) to vendor-<time>.dump, checked with pg_restore --list; a copy of the license signing
# key in <directory>\signing-key (needed together with the dump to rebuild the vendor on another computer); the same
# to mirror-directory when set; copies older than keep-days removed, the 7 newest always kept.
# The result line is in <DataDir>\last-backup.txt (OK or FAILED), the details in <DataDir>\logs\backup.log.
# Plain ASCII on purpose (Windows PowerShell 5.1).
[CmdletBinding()]
param(
    [string] $AppDir = (Split-Path $PSScriptRoot -Parent),
    [string] $DataDir = (Join-Path $env:ProgramData 'MedClinicVendor')
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')

$logFile = Join-Path $DataDir 'logs\backup.log'
$resultFile = Join-Path $DataDir 'last-backup.txt'
if ((Test-Path $logFile) -and (Get-Item $logFile).Length -gt 5MB) { Move-Item $logFile "$logFile.old" -Force }
Start-Transcript -Path $logFile -Append | Out-Null

# Administrators and SYSTEM only: the folder holds the signing key and the business data.
function Protect-Folder([string] $path) {
    New-Item -ItemType Directory -Force -Path $path | Out-Null
    Set-Acl-Grants $path @("$($Sid.System):(OI)(CI)F", "$($Sid.Administrators):(OI)(CI)F") -Reset
}

# The mirror keeps the permissions of where it is (a share's are set on the other computer, for this computer's account).
function Copy-Backup([string] $dump, [string] $keys, [string] $target, [switch] $Protect) {
    if ($Protect) { Protect-Folder $target; Protect-Folder (Join-Path $target 'signing-key') }
    else { New-Item -ItemType Directory -Force -Path (Join-Path $target 'signing-key') | Out-Null }
    # The main folder already holds the dump (it was written there); only a mirror gets a copy.
    $copy = Join-Path $target ([IO.Path]::GetFileName($dump))
    if ([IO.Path]::GetFullPath($copy) -ne [IO.Path]::GetFullPath($dump)) { Copy-Item $dump $copy -Force }
    Get-ChildItem $keys -File | ForEach-Object { Copy-Item $_.FullName (Join-Path $target "signing-key\$($_.Name)") -Force }
}

function Remove-OldCopies([string] $folder, [int] $keepDays) {
    $limit = (Get-Date).AddDays(-$keepDays)
    Get-ChildItem $folder -Filter 'vendor-*.dump' | Sort-Object LastWriteTime -Descending | Select-Object -Skip 7 |
        Where-Object { $_.LastWriteTime -lt $limit } | Remove-Item -Force
    Get-ChildItem $folder -Filter 'vendor-*.dump.part' | Remove-Item -Force
}

try {
    $admin = Read-Properties (Join-Path $DataDir 'config\db-admin.properties')
    $settings = Read-Properties (Join-Path $DataDir 'config\backup.properties')
    if (-not $admin['password']) { throw 'No database settings: is the Vendor Platform installed?' }
    $directory = if ($settings['directory']) { $settings['directory'].Replace('/', '\') } else { Join-Path $DataDir 'backups' }
    $mirror = if ($settings['mirror-directory']) { $settings['mirror-directory'].Replace('/', '\') } else { '' }
    $keepDays = if ($settings['keep-days'] -match '^\d+$') { [math]::Max(1, [int]$settings['keep-days']) } else { 30 }
    $pgBin = Join-Path $AppDir 'pgsql\bin'
    $keys = Join-Path $DataDir 'keys'
    $env:PGPASSWORD = $admin['password']

    Protect-Folder $directory
    # Written under a temporary name: a copy cut off by a power cut is never taken for a good one.
    $name = 'vendor-{0:yyyyMMdd-HHmmss}.dump' -f (Get-Date)
    $part = Join-Path $directory "$name.part"
    Invoke-Native -Exe (Join-Path $pgBin 'pg_dump.exe') -Arguments @('-h', 'localhost', '-p', $admin['port'], '-U', 'postgres',
        '--format=custom', '--file', $part, 'vendor') -Quiet | Out-Null
    $toc = Invoke-Native -Exe (Join-Path $pgBin 'pg_restore.exe') -Arguments @('--list', $part) -Quiet
    if (-not ($toc -match 'TABLE DATA public license ')) { throw "The copy $part does not contain the license table" }
    $dump = Join-Path $directory $name
    Move-Item $part $dump
    Copy-Backup $dump $keys $directory -Protect
    Remove-OldCopies $directory $keepDays
    $size = [math]::Round((Get-Item $dump).Length / 1KB)
    Write-Host "backup $dump ($size KB)"

    $note = ''
    if ($mirror) {
        # A mirror that is not there (USB disk unplugged, other computer off) does not fail the backup itself.
        try {
            Copy-Backup $dump $keys $mirror
            Remove-OldCopies $mirror $keepDays
            Write-Host "mirror $mirror"
        } catch {
            $note = " (mirror failed: $($_.Exception.Message))"
            Write-Host "mirror $mirror FAILED: $($_.Exception.Message)"
        }
    }
    Write-TextFile $resultFile ("OK {0:o} {1}{2}`r`n" -f (Get-Date), $dump, $note)
    exit 0
} catch {
    Write-Host "FAILED: $($_.Exception.Message)"
    Write-TextFile $resultFile ("FAILED {0:o} {1}`r`n" -f (Get-Date), $_.Exception.Message)
    exit 1
} finally {
    Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue
    Stop-Transcript | Out-Null
}
