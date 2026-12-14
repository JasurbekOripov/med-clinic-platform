# Installs or updates the Vendor Platform on this Windows computer, without Docker. Started by the setup program
# (MedClinicVendor-Setup.exe) as Administrator after it copied the new files to <AppDir>\staging. Every step is safe to
# repeat, so running the setup again repairs a broken install or updates an old one.
#
#   <AppDir>  = C:\Program Files\MedClinicVendor     programs: server\ (Java + app + service wrapper), pgsql\ (PostgreSQL)
#   <DataDir> = C:\ProgramData\MedClinicVendor       data: pgdata\, config\, keys\ (license signing key), backups\, logs\
#
# Services: MedClinicVendorDB (PostgreSQL, NetworkService, localhost only) and MedClinicVendor (the app, LocalService,
# depends on the database). Both start with Windows, before anyone signs in, and Windows restarts them after a crash.
# The app listens on 127.0.0.1 only and gets no firewall rule: the console is opened on this computer (remote desktop)
# and the Clinic Server on the same computer pairs with http://localhost:8080.
#
# License signing key: created once on a new install (keys\vendor-license.pem, never replaced afterwards), or brought
# from an earlier vendor server with -KeyFolder (setup.exe /KEYS=<folder>). keys\keyring-line.txt is the public key
# line Clinic Server release builds trust (clinic-server/.../license/keyring.properties).
#
# Update: stop the app -> database copy -> swap the program files (old ones kept) -> start -> wait until healthy;
# a version that does not become healthy is rolled back (database copy and old files put back). Same steps as the
# Clinic Server (setup-lib.ps1). Uninstalling never deletes DataDir.
#
# Plain ASCII on purpose (Windows PowerShell 5.1).
[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $AppDir,
    [Parameter(Mandatory)] [string] $Version,
    [string] $DataDir = (Join-Path $env:ProgramData 'MedClinicVendor'),
    # A folder holding vendor-license.pem, vendor-license.pem.pub and keyring-line.txt from an earlier vendor server.
    [string] $KeyFolder = '',
    [int] $HealthTimeoutSeconds = 600
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')
. (Join-Path $PSScriptRoot 'setup-lib.ps1')
$script:AppService = 'MedClinicVendor'
$script:DbService = 'MedClinicVendorDB'
$script:DbName = 'vendor'
$script:useTls = $false
$BackupTaskName = 'MedClinic Vendor backup'
$KeyFiles = @('vendor-license.pem', 'vendor-license.pem.pub', 'keyring-line.txt')
$KeyGenerator = 'uz.medclinic.vendor.licensing.infrastructure.SigningKeyGenerator'

$staging = Join-Path $AppDir 'staging'
$serverDir = Join-Path $AppDir 'server'
$pgsqlDir = Join-Path $AppDir 'pgsql'
$dirs = @{
    Config    = Join-Path $DataDir 'config'
    Keys      = Join-Path $DataDir 'keys'
    Backups   = Join-Path $DataDir 'backups'
    Logs      = Join-Path $DataDir 'logs'
    Tmp       = Join-Path $DataDir 'tmp'
    PgData    = Join-Path $DataDir 'pgdata'
    PreUpdate = Join-Path $DataDir 'pre-update'
}
$appConfig = Join-Path $dirs.Config 'vendor.properties'
$backupConfig = Join-Path $dirs.Config 'backup.properties'
$adminSecret = Join-Path $dirs.Config 'db-admin.properties'
$firstLogin = Join-Path $DataDir 'first-login.txt'
$resultFile = Join-Path $DataDir 'install-result.txt'
$addressFile = Join-Path $DataDir 'address.txt'

New-Item -ItemType Directory -Force -Path $DataDir, $dirs.Logs | Out-Null
$transcript = Join-Path $dirs.Logs ("install-{0:yyyyMMdd-HHmmss}.log" -f (Get-Date))
Start-Transcript -Path $transcript | Out-Null
Remove-Item $resultFile -ErrorAction SilentlyContinue

# keyId=base64 SPKI, as SigningKeyGenerator writes it; the base64 must be the public key file's own content.
function Read-KeyringLine([string] $folder) {
    $line = ([IO.File]::ReadAllText((Join-Path $folder 'keyring-line.txt'))).Trim()
    if ($line -notmatch '^([A-Za-z0-9][A-Za-z0-9._-]{0,63})=([A-Za-z0-9+/=]+)$') { throw "keyring-line.txt in $folder is not keyId=base64" }
    $keyId, $base64 = $Matches[1], $Matches[2]
    $pem = [IO.File]::ReadAllLines((Join-Path $folder 'vendor-license.pem.pub')) | Where-Object { $_ -and $_ -notlike '-----*' }
    if (($pem -join '') -ne $base64) { throw "keyring-line.txt and vendor-license.pem.pub in $folder are different keys" }
    return @{ KeyId = $keyId; Line = $line }
}

# The key is the most valuable secret of the business: an existing one is never replaced or overwritten.
function Initialize-SigningKey {
    $keys = $dirs.Keys
    $present = @($KeyFiles | Where-Object { Test-Path (Join-Path $keys $_) })
    if ($present.Count -eq $KeyFiles.Count) {
        $current = Read-KeyringLine $keys
        if ($KeyFolder -and (Read-KeyringLine $KeyFolder).Line -ne $current.Line) {
            throw "This server already has license signing key $($current.KeyId); a different key from $KeyFolder is not put over it."
        }
        Write-Host "    license signing key $($current.KeyId) kept"
        return $current
    }
    if ($present.Count -gt 0) {
        throw "Incomplete license signing key in $keys (has $($present -join ', ')). Restore all three files from the offline copy."
    }
    if ($KeyFolder) {
        foreach ($f in $KeyFiles) {
            if (-not (Test-Path (Join-Path $KeyFolder $f))) { throw "$f is missing in $KeyFolder" }
        }
        $imported = Read-KeyringLine $KeyFolder
        foreach ($f in $KeyFiles) { Copy-Item (Join-Path $KeyFolder $f) (Join-Path $keys $f) }
        Write-Host "    license signing key $($imported.KeyId) brought from $KeyFolder"
        return $imported
    }
    # A new key, made by the app's own code with the JRE this setup brings (no OpenSSL on Windows). The id has a random
    # part: a key made by a second install must never share an id with one Clinic Server builds already trust.
    $keyId = 'vk-{0:yyyy}-{1}' -f (Get-Date), (New-Secret).Substring(0, 6)
    $java = Join-Path $staging 'server\jre\bin\java.exe'
    $jar = Join-Path $staging 'server\app\vendor-platform.jar'
    Invoke-Native -Exe $java -Arguments @('-cp', $jar, "-Dloader.main=$KeyGenerator",
        'org.springframework.boot.loader.launch.PropertiesLauncher', $keys, $keyId) | Out-Null
    $created = Read-KeyringLine $keys
    Write-Host "    NEW license signing key $($created.KeyId): copy $keys to an offline USB stick now"
    return $created
}

# The owner's starting password stays in the config only until the owner has set their own (OwnerBootstrap uses it
# only while there is no staff at all).
function Test-OwnerPasswordSet {
    if ((Get-PsqlValue "select count(*) from pg_tables where schemaname = 'public' and tablename = 'vendor_staff';" 'vendor') -ne '1') { return $false }
    return [int](Get-PsqlValue 'select count(*) from vendor_staff where not must_change_password;' 'vendor') -gt 0
}

function Write-AppConfig($app) {
    $props = @(
        '# Written by the MedClinic Vendor installer; it is kept on updates. Restart the "MedClinic Vendor Platform" service after a change.',
        '# 127.0.0.1 only: never change this to a network address (use a remote-desktop session to open the console).',
        'server.address=127.0.0.1'
    )
    $managed = @('server.address')
    foreach ($key in @('server.port', 'spring.datasource.url', 'spring.datasource.username', 'spring.datasource.password',
            'vendor.licensing.signing.key-id', 'vendor.licensing.signing.private-key-path', 'vendor.licensing.signing.generate-if-missing',
            'vendor.security.bootstrap-owner.login', 'vendor.security.bootstrap-owner.password')) {
        $managed += $key
        if ($app.ContainsKey($key)) { $props += "$key=$($app[$key])" }
    }
    # Lines the technician added by hand are kept.
    foreach ($key in ($app.Keys | Sort-Object)) { if ($managed -notcontains $key) { $props += "$key=$($app[$key])" } }
    Write-TextFile $appConfig (($props -join "`r`n") + "`r`n")
}

function Register-BackupTask {
    $script = Join-Path $AppDir 'scripts\backup-vendor.ps1'
    $action = New-ScheduledTaskAction -Execute "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" `
        -Argument "-NoProfile -ExecutionPolicy Bypass -File `"$script`" -AppDir `"$AppDir`" -DataDir `"$DataDir`""
    $nightly = New-ScheduledTaskTrigger -Daily -At '02:15'
    $principal = New-ScheduledTaskPrincipal -UserId 'S-1-5-18' -LogonType ServiceAccount -RunLevel Highest
    # StartWhenAvailable: a night the server was off is made up for after it starts again.
    $settings = New-ScheduledTaskSettingsSet -StartWhenAvailable -ExecutionTimeLimit (New-TimeSpan -Hours 1)
    Register-ScheduledTask -TaskName $BackupTaskName -Action $action -Trigger $nightly -Principal $principal `
        -Settings $settings -Description 'Nightly copy of the MedClinic Vendor Platform database.' -Force | Out-Null
}

try {
    Write-Host "MedClinic Vendor Platform $Version - setup started $(Get-Date -Format o)"
    if (-not (Test-Path (Join-Path $staging 'server\app\vendor-platform.jar'))) { throw "No new files in $staging" }

    # 1. Folders and permissions. DataDir: Administrators and SYSTEM only; the app account reads its config and key and
    # writes its logs and temp files. Backups are written by SYSTEM (scheduled task): the app cannot read them.
    Write-Step 'Folders and permissions'
    foreach ($d in $dirs.Values) { New-Item -ItemType Directory -Force -Path $d | Out-Null }
    Set-Acl-Grants $DataDir @("$($Sid.System):(OI)(CI)F", "$($Sid.Administrators):(OI)(CI)F") -Reset
    Set-Acl-Grants $dirs.Config @("$($Sid.LocalService):(OI)(CI)RX")
    Set-Acl-Grants $dirs.Keys @("$($Sid.LocalService):(OI)(CI)R")
    foreach ($d in @($dirs.Logs, $dirs.Tmp)) { Set-Acl-Grants $d @("$($Sid.LocalService):(OI)(CI)M") }
    Set-Acl-Grants $dirs.PgData @("$($Sid.NetworkService):(OI)(CI)M")

    # 2. Settings and the signing key, before anything is stopped: a failure here leaves the running version untouched.
    Write-Step 'Settings'
    Initialize-DbAdmin $adminSecret
    $app = Read-Properties $appConfig
    $fresh = -not $app.ContainsKey('spring.datasource.password')
    $key = Initialize-SigningKey
    $webPort = if ($app['server.port']) { [int]$app['server.port'] } else { Select-Port @(8080, 8090, 18080) }
    $app['server.port'] = "$webPort"
    $app['spring.datasource.url'] = "jdbc:postgresql://localhost:$($script:dbPort)/vendor"
    $app['spring.datasource.username'] = 'vendor'
    if ($fresh) { $app['spring.datasource.password'] = New-Secret }
    $app['vendor.licensing.signing.key-id'] = $key.KeyId
    $app['vendor.licensing.signing.private-key-path'] = (Join-Path $dirs.Keys 'vendor-license.pem').Replace('\', '/')
    $app['vendor.licensing.signing.generate-if-missing'] = 'false'
    $consoleUrl = Get-Url 'localhost' $webPort
    if ($fresh) {
        # The first owner signs in with this once and must set their own password; the file is for Administrators only.
        # 64 random bits: enough for a password that must be changed at its first use, short enough to type.
        $ownerPassword = (New-Secret).Substring(0, 16)
        $app['vendor.security.bootstrap-owner.login'] = 'owner'
        $app['vendor.security.bootstrap-owner.password'] = $ownerPassword
        Write-TextFile $firstLogin (("MedClinic Vendor Platform - first sign-in`r`n`r`nOpen: {0}`r`nLogin: owner`r`n" +
            "Starting password: {1}`r`n`r`nYou must set your own password at the first sign-in. Delete this file afterwards.`r`n") -f $consoleUrl, $ownerPassword)
    }
    Write-AppConfig $app
    if (-not (Test-Path $backupConfig)) {
        Write-TextFile $backupConfig ("# Nightly vendor database backup (task '$BackupTaskName'). Point directory at a second disk;`r`n" +
            "# mirror-directory (optional) gets a second copy, e.g. a USB disk or another computer's share.`r`n" +
            "directory=$($dirs.Backups.Replace('\', '/'))`r`nkeep-days=30`r`nmirror-directory=`r`n")
    }
    Write-Host "    console $consoleUrl (this computer only), database port $($script:dbPort)"

    # 3. A different PostgreSQL major version is refused before anything is touched.
    $newPg = Assert-SamePgMajor
    $hadData = Test-Path (Join-Path $dirs.PgData 'PG_VERSION')

    # 4. A running older version stops here.
    if (Get-ServiceOrNull $AppService) {
        Write-Step 'Stopping the running version'
        Stop-ServiceIfRunning $AppService
    }

    # 5. Program files.
    Write-Step 'Program files'
    Install-PgFiles $newPg
    Install-ServerFiles
    Write-Host "    MedClinic Vendor Platform $Version"

    # 6. A new database: small (a few hundred clinics at most); the Clinic Server on the same computer needs the memory.
    if (-not $hadData) { New-DatabaseCluster 128 }

    # 7. Database service; existing data is copied before the new version migrates it.
    Start-DbService
    $dbCopy = $null
    if ($hadData -and (Test-AppDatabase)) {
        Write-Step 'Copying the database before the update'
        $dbCopy = Save-DatabaseCopy 'before-update'
        Write-Host "    $dbCopy"
    }

    # 8. Application database user and database.
    Initialize-AppDatabase $app['spring.datasource.password']

    # 9. Application service and the nightly backup. No firewall rule: nothing listens on the network.
    Register-AppService
    Register-BackupTask

    # 10. Start and wait until the app answers.
    Write-Step 'Starting MedClinic Vendor Platform'
    Start-AppOrRollBack $webPort $HealthTimeoutSeconds $dbCopy 'MedClinic Vendor Platform'

    # 11. Once the owner has their own password, the starting password is removed (takes effect at the next start;
    # unused meanwhile because staff exist).
    if ($app.ContainsKey('vendor.security.bootstrap-owner.password') -and (Test-OwnerPasswordSet)) {
        $app.Remove('vendor.security.bootstrap-owner.password')
        Write-AppConfig $app
        Remove-Item $firstLogin -Force -ErrorAction SilentlyContinue
        Write-Host '    the owner has set a password: starting password removed'
    }

    # 12. Shortcut for the administrators of this computer and the address the Clinic Server pairs with.
    $shortcut = Join-Path ([Environment]::GetFolderPath('CommonDesktopDirectory')) 'MedClinic Vendor.url'
    Write-TextFile $shortcut ("[InternetShortcut]`r`nURL={0}`r`n" -f $consoleUrl)
    Write-TextFile $addressFile ($consoleUrl + "`r`n")
    Write-TextFile (Join-Path $dirs.Config 'installed-version.txt') $Version

    Remove-Item $staging -Recurse -Force -ErrorAction SilentlyContinue
    Write-Step "Done. Vendor console: $consoleUrl (this computer only)"
    if (Test-Path $firstLogin) { Write-Host "    first sign-in: see $firstLogin" }
    Write-Host "    license public key line for Clinic Server builds: $(Join-Path $dirs.Keys 'keyring-line.txt')"
    Write-TextFile $resultFile "OK`r`n"
    exit 0
} catch {
    Write-Host ''
    Write-Host "FAILED: $($_.Exception.Message)"
    Write-Host $_.ScriptStackTrace
    Write-TextFile $resultFile ("FAILED: {0}`r`nLog: {1}`r`n" -f $_.Exception.Message, $transcript)
    exit 1
} finally {
    Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue
    Stop-Transcript | Out-Null
}
