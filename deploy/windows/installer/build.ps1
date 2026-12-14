# Builds MedClinicServer-Setup-<version>.exe (default) or MedClinicVendor-Setup-<version>.exe (-Product Vendor) on a
# Windows build machine (or the CI runner). Both bring the same pinned JRE, PostgreSQL and WinSW (components.psd1).
# Needs: JDK 21, Node 22 + pnpm (corepack), Inno Setup 6.3+, internet for the pinned downloads.
#   powershell -ExecutionPolicy Bypass -File deploy\windows\installer\build.ps1 [-Product Vendor]
# Output: deploy\windows\installer\out\MedClinic<Server|Vendor>-Setup-<version>.exe
# Plain ASCII on purpose (Windows PowerShell 5.1).
[CmdletBinding()]
param(
    [ValidateSet('Clinic', 'Vendor')] [string] $Product = 'Clinic',
    [string] $Version,
    # Use an already built clinic-server.jar / vendor-platform.jar instead of building it here.
    [string] $JarPath,
    # A release build must trust at least one vendor license key; test builds may skip that.
    [switch] $AllowNoLicenseKeys,
    # Print the checksum of components without one in components.psd1 instead of stopping.
    [switch] $AllowUnpinned
)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'   # Invoke-WebRequest is many times slower with the progress bar.
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$here = $PSScriptRoot
$root = (Resolve-Path (Join-Path $here '..\..\..')).Path
$work = Join-Path $here 'build'
$downloads = Join-Path $work 'downloads'
$stage = Join-Path $work 'stage'
$p = if ($Product -eq 'Vendor') {
    @{ Name = 'MedClinic Vendor Platform'; Web = 'vendor-console'; Gradle = ':vendor-platform:backend:bootJar'
       Jar = 'vendor-platform\backend\build\libs\vendor-platform.jar'; JarName = 'vendor-platform.jar'
       Service = 'MedClinicVendor'; ServiceXml = 'vendor\MedClinicVendor.xml'; Iss = 'vendor\MedClinicVendor.iss'; Setup = 'MedClinicVendor-Setup' }
} else {
    @{ Name = 'MedClinic Server'; Web = 'clinic-web'; Gradle = ':clinic-server:backend:bootJar'
       Jar = 'clinic-server\backend\build\libs\clinic-server.jar'; JarName = 'clinic-server.jar'
       Service = 'MedClinicServer'; ServiceXml = 'scripts\MedClinicServer.xml'; Iss = 'MedClinicServer.iss'; Setup = 'MedClinicServer-Setup' }
}
function Step([string] $text) { Write-Host ''; Write-Host "==> $text" -ForegroundColor Cyan }
function Run([string] $exe, [string[]] $arguments) {
    & $exe @arguments
    if ($LASTEXITCODE -ne 0) { throw "$exe $($arguments -join ' ') failed (exit code $LASTEXITCODE)" }
}

if (-not $Version) {
    $line = Select-String -Path (Join-Path $root 'gradle.properties') -Pattern '^version=(.+)$' | Select-Object -First 1
    $Version = $line.Matches[0].Groups[1].Value.Trim()
}
if ($Version -notmatch '^\d+\.\d+\.\d+$') { throw "Version must be x.y.z, got '$Version'" }
Write-Host "$($p.Name) $Version"

# 1. Licensing: a clinic build without the vendor's public key cannot accept any license. (The vendor makes its key
# at install time; nothing to check for it.)
$keyring = Join-Path $root 'clinic-server\backend\src\main\resources\license\keyring.properties'
$keys = @(Get-Content $keyring | Where-Object { $_ -match '^\s*[^#\s]' })
if ($Product -eq 'Clinic' -and $keys.Count -eq 0) {
    if (-not $AllowNoLicenseKeys) { throw "No vendor license key in $keyring. Add it before a release build (or pass -AllowNoLicenseKeys for a test build)." }
    Write-Warning 'TEST BUILD: no vendor license key is trusted; a clinic cannot be licensed with this installer.'
}

# 2. Application jar (React app inside).
if (-not $JarPath) {
    Step 'Building the web app and the server'
    Push-Location $root
    try {
        Run 'corepack' @('enable')
        Run 'pnpm' @('install', '--frozen-lockfile', '--filter', "$($p.Web)...")
        Run 'pnpm' @('--filter', $p.Web, 'build')
        Run (Join-Path $root 'gradlew.bat') @($p.Gradle, '-x', 'test', '--no-daemon')
    } finally { Pop-Location }
    $JarPath = Join-Path $root $p.Jar
}
if (-not (Test-Path $JarPath)) { throw "No jar at $JarPath" }

# 3. Third-party parts, each checked against its pinned SHA-256.
$components = Import-PowerShellDataFile (Join-Path $here 'components.psd1')
New-Item -ItemType Directory -Force -Path $downloads | Out-Null
function Get-Component([string] $name) {
    $c = $components[$name]
    $file = Join-Path $downloads ([IO.Path]::GetFileName(([Uri]$c.Url).LocalPath))
    if (-not (Test-Path $file)) {
        Step "Downloading $name $($c.Version)"
        Invoke-WebRequest -Uri $c.Url -OutFile "$file.part" -UseBasicParsing
        Move-Item "$file.part" $file -Force
    }
    $actual = (Get-FileHash -Algorithm SHA256 -Path $file).Hash.ToLowerInvariant()
    if (-not $c.Sha256) {
        $message = "$name has no pinned checksum. Downloaded file: $actual  -> put it in components.psd1"
        if (-not $AllowUnpinned) { Remove-Item $file; throw $message }
        Write-Warning $message
    } elseif ($actual -ne $c.Sha256.ToLowerInvariant()) {
        Remove-Item $file
        throw "$name checksum mismatch: expected $($c.Sha256), got $actual. The download was deleted."
    }
    return $file
}
$jreZip = Get-Component 'Jre'
$pgZip = Get-Component 'Postgres'
$winsw = Get-Component 'WinSW'

# 4. Staging folder = what the setup copies.
Step 'Staging'
if (Test-Path $stage) { Remove-Item $stage -Recurse -Force }
$server = Join-Path $stage 'server'
New-Item -ItemType Directory -Force -Path (Join-Path $server 'app') | Out-Null
Copy-Item $JarPath (Join-Path $server "app\$($p.JarName)")
Copy-Item $winsw (Join-Path $server "$($p.Service).exe")
Copy-Item (Join-Path $here $p.ServiceXml) (Join-Path $server "$($p.Service).xml")
Copy-Item (Join-Path $here 'THIRD-PARTY-NOTICES.txt') (Join-Path $server 'THIRD-PARTY-NOTICES.txt')

$unzip = Join-Path $work 'unzip'
if (Test-Path $unzip) { Remove-Item $unzip -Recurse -Force }
Expand-Archive -Path $jreZip -DestinationPath (Join-Path $unzip 'jre')
$jreHome = Get-ChildItem (Join-Path $unzip 'jre') -Directory | Select-Object -First 1
Move-Item $jreHome.FullName (Join-Path $server 'jre')

# PostgreSQL: only the server and its tools (bin, lib, share); pgAdmin, StackBuilder, docs and headers are left out.
Expand-Archive -Path $pgZip -DestinationPath (Join-Path $unzip 'pg')
$pgRoot = Join-Path $unzip 'pg\pgsql'
$pgStage = Join-Path $stage 'pgsql'
New-Item -ItemType Directory -Force -Path $pgStage | Out-Null
foreach ($d in @('bin', 'lib', 'share')) { Move-Item (Join-Path $pgRoot $d) (Join-Path $pgStage $d) }
foreach ($tool in @('postgres', 'pg_ctl', 'initdb', 'psql', 'pg_dump', 'pg_restore', 'pg_isready', 'createdb', 'dropdb')) {
    if (-not (Test-Path (Join-Path $pgStage "bin\$tool.exe"))) { throw "PostgreSQL bundle has no $tool.exe" }
}
Remove-Item $unzip -Recurse -Force

# 5. Setup program.
Step 'Compiling the setup'
$iscc = (Get-Command 'ISCC.exe' -ErrorAction SilentlyContinue).Source
if (-not $iscc) { $iscc = Join-Path ${env:ProgramFiles(x86)} 'Inno Setup 6\ISCC.exe' }
if (-not (Test-Path $iscc)) { throw 'Inno Setup 6 (ISCC.exe) not found' }
Push-Location $here
try { Run $iscc @("/DAppVersion=$Version", "/DStage=$stage", $p.Iss) } finally { Pop-Location }
$setup = Join-Path $here "out\$($p.Setup)-$Version.exe"
Write-Host ''
Write-Host "Built $setup ($([math]::Round((Get-Item $setup).Length / 1MB)) MB)" -ForegroundColor Green
