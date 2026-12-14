# Installs or updates the Clinic Server on this Windows computer. Started by the setup program (setup.exe) as
# Administrator after it copied the new files to <AppDir>\staging. Every step is safe to repeat, so running setup.exe
# again repairs a broken install or updates an old one.
#
#   <AppDir>  = C:\Program Files\MedClinic       programs: server\ (Java + app + service wrapper), pgsql\ (PostgreSQL)
#   <DataDir> = C:\ProgramData\MedClinic         data: pgdata\ (database), config\, data\, backups\, logs\
#
# Services: MedClinicDB (PostgreSQL, account NetworkService, localhost only) and MedClinicServer (the app, account
# LocalService, depends on MedClinicDB). Both start with Windows. Uninstalling never deletes DataDir.
#
# Web: https with the clinic's own certificate (tls.ps1) on 443, plain http only redirects there (80). A new install
# gets https; an existing one keeps what it has unless setup.exe is started with /HTTPS=on or /HTTPS=off.
#
# Update: stop the app -> database copy into DataDir\pre-update -> swap the program files (the old ones are kept) ->
# start -> wait until healthy. If the new version does not become healthy, the database copy and the old program files
# are put back and the old version is started again.
#
# Plain ASCII on purpose (Windows PowerShell 5.1).
[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $AppDir,
    [Parameter(Mandatory)] [string] $Version,
    [string] $DataDir = (Join-Path $env:ProgramData 'MedClinic'),
    # 0 = choose: 80 when free (shortest address for the staff), otherwise 8081.
    [int] $Port = 0,
    # auto = https on a new install, otherwise as before; on/off switch an existing install (setup.exe /HTTPS=on).
    [ValidateSet('auto', 'on', 'off')] [string] $Https = 'auto',
    [int] $HealthTimeoutSeconds = 600
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')
. (Join-Path $PSScriptRoot 'tls.ps1')
. (Join-Path $PSScriptRoot 'setup-lib.ps1')
# Windows PowerShell 5.1 may not offer TLS 1.2 by itself; the health check talks https to the app.
[Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12

$staging = Join-Path $AppDir 'staging'
$serverDir = Join-Path $AppDir 'server'
$pgsqlDir = Join-Path $AppDir 'pgsql'
$dirs = @{
    Config    = Join-Path $DataDir 'config'
    Data      = Join-Path $DataDir 'data'
    Backups   = Join-Path $DataDir 'backups'
    Logs      = Join-Path $DataDir 'logs'
    Tmp       = Join-Path $DataDir 'tmp'
    PgData    = Join-Path $DataDir 'pgdata'
    PreUpdate = Join-Path $DataDir 'pre-update'
}
$appConfig = Join-Path $dirs.Config 'clinic.properties'
$adminSecret = Join-Path $dirs.Config 'db-admin.properties'
$script:DbName = 'clinic'
$resultFile = Join-Path $DataDir 'install-result.txt'
$addressFile = Join-Path $DataDir 'address.txt'

New-Item -ItemType Directory -Force -Path $DataDir, $dirs.Logs | Out-Null
$transcript = Join-Path $dirs.Logs ("install-{0:yyyyMMdd-HHmmss}.log" -f (Get-Date))
Start-Transcript -Path $transcript | Out-Null
Remove-Item $resultFile -ErrorAction SilentlyContinue

try {
    Write-Host "MedClinic Server $Version - setup started $(Get-Date -Format o)"
    if (-not (Test-Path (Join-Path $staging 'server\app\clinic-server.jar'))) { throw "No new files in $staging" }

    # 1. Folders and permissions. DataDir: Administrators and SYSTEM only; the app account gets exactly what it needs.
    Write-Step 'Folders and permissions'
    foreach ($d in $dirs.Values) { New-Item -ItemType Directory -Force -Path $d | Out-Null }
    Set-Acl-Grants $DataDir @("$($Sid.System):(OI)(CI)F", "$($Sid.Administrators):(OI)(CI)F") -Reset
    Set-Acl-Grants $dirs.Config @("$($Sid.LocalService):(OI)(CI)RX")
    foreach ($d in @($dirs.Data, $dirs.Backups, $dirs.Logs, $dirs.Tmp)) { Set-Acl-Grants $d @("$($Sid.LocalService):(OI)(CI)M") }
    Set-Acl-Grants $dirs.PgData @("$($Sid.NetworkService):(OI)(CI)M")

    # 2. Settings: kept from an earlier install, created otherwise. Passwords are random and never shown.
    Write-Step 'Settings'
    Initialize-DbAdmin $adminSecret
    $app = Read-Properties $appConfig

    # Web ports. The port the staff used so far keeps answering: over http it redirects to https.
    $wasTls = $app['server.ssl.bundle'] -eq 'clinic'
    $script:useTls = switch ($Https) { 'on' { $true } 'off' { $false } default { $wasTls -or -not $app.ContainsKey('server.port') } }
    $oldHttpPort = if ($wasTls) { $app['clinic.tls.http-redirect-port'] } else { $app['server.port'] }
    $redirectPort = 0
    if ($script:useTls) {
        $webPort = if ($wasTls) { [int]$app['server.port'] } elseif ($Port -gt 0) { $Port } else { Select-Port @(443, 8443) }
        $redirectPort = if ($oldHttpPort) { [int]$oldHttpPort } elseif (Test-PortFree 80) { 80 } else { 0 }
        if (-not $redirectPort) {
            $holder = Get-NetTCPConnection -State Listen -LocalPort 80 -ErrorAction SilentlyContinue | Select-Object -First 1
            Write-Host "    port 80 is used by process $($holder.OwningProcess) ($((Get-Process -Id $holder.OwningProcess -ErrorAction SilentlyContinue).ProcessName)): no http redirect, staff type https://"
        }
        if ($redirectPort -eq $webPort) { $redirectPort = 0 }
    } else {
        $webPort = if ($oldHttpPort) { [int]$oldHttpPort } elseif ($Port -gt 0) { $Port } else { Select-Port @(80, 8081) }
    }
    $tlsPassword = if ($app["$TlsBundleKey.keystore.password"]) { $app["$TlsBundleKey.keystore.password"] } else { New-Secret }
    $appPassword = if ($app.ContainsKey('spring.datasource.password')) { $app['spring.datasource.password'] } else { New-Secret }
    $dataUrl = $DataDir.Replace('\', '/')
    # The technician may point backups at the second disk (see docs); that choice survives updates.
    $backupDir = if ($app.ContainsKey('clinic.backup.directory')) { $app['clinic.backup.directory'] } else { "$dataUrl/backups" }
    $props = @(
        '# Written by the MedClinic installer; it is kept on updates. Restart the "MedClinic Server" service after a change.',
        "server.port=$webPort",
        "spring.datasource.url=jdbc:postgresql://localhost:$($script:dbPort)/clinic",
        'spring.datasource.username=clinic',
        "spring.datasource.password=$appPassword",
        "clinic.vendor.secret-key-path=$dataUrl/data/secret.key",
        "clinic.backup.directory=$backupDir",
        "clinic.backup.command=$($pgsqlDir.Replace('\', '/'))/bin/pg_dump.exe"
    )
    if ($script:useTls) {
        $props += @(
            '# https with the clinic''s own certificate, renewed by a scheduled task; the app reloads the file by itself.',
            'server.ssl.bundle=clinic',
            "$TlsBundleKey.keystore.location=file:$dataUrl/config/tls/server.p12",
            "$TlsBundleKey.keystore.type=PKCS12",
            "$TlsBundleKey.keystore.password=$tlsPassword",
            "$TlsBundleKey.reload-on-update=true",
            'clinic.security.session-cookie-secure=true'
        )
        if ($redirectPort) { $props += "clinic.tls.http-redirect-port=$redirectPort" }
    } else {
        $props += @('# Plain http (setup.exe /HTTPS=off): a Secure cookie would not be sent over http.',
            'clinic.security.session-cookie-secure=false')
    }
    # Lines the technician added by hand (e.g. clinic.backup.mirror-directory) are kept.
    $managed = @('server.port', 'spring.datasource.url', 'spring.datasource.username', 'spring.datasource.password',
        'clinic.vendor.secret-key-path', 'clinic.backup.directory', 'clinic.backup.command', 'clinic.security.session-cookie-secure',
        'server.ssl.bundle', "$TlsBundleKey.keystore.location", "$TlsBundleKey.keystore.type", "$TlsBundleKey.keystore.password",
        "$TlsBundleKey.reload-on-update", 'clinic.tls.http-redirect-port')
    foreach ($key in ($app.Keys | Sort-Object)) { if ($managed -notcontains $key) { $props += "$key=$($app[$key])" } }
    Write-TextFile $appConfig (($props -join "`r`n") + "`r`n")
    Write-Host ("    web port $webPort" + $(if ($script:useTls) { ' (https)' } else { ' (http)' }) +
        $(if ($redirectPort) { ", http $redirectPort redirects to it" } else { '' }) + ", database port $($script:dbPort)")

    # 2b. https certificate (before anything is stopped: a failure here leaves the running version untouched).
    $staffDir = $null
    if ($script:useTls) {
        Write-Step 'HTTPS certificate'
        $staffDir = Publish-ClinicCa (Initialize-ClinicCa)
        if (-not (Update-ServerCertificate (Join-Path $dirs.Config 'tls') $tlsPassword)) { Write-Host '    server certificate is current' }
    }

    # 3. A different PostgreSQL major version is refused before anything is touched.
    $newPg = Assert-SamePgMajor
    $hadData = Test-Path (Join-Path $dirs.PgData 'PG_VERSION')

    # 4. A running older version stops here; the database is copied once it runs again (step 7).
    if (Get-ServiceOrNull $AppService) {
        Write-Step 'Stopping the running version'
        Stop-ServiceIfRunning $AppService
    }

    # 5. Program files.
    Write-Step 'Program files'
    Install-PgFiles $newPg
    Install-ServerFiles
    Write-Host "    MedClinic Server $Version"

    # 6. A new database: shared_buffers 1/8 of the RAM (128 MB - 2 GB).
    if (-not $hadData) {
        $ramMb = [math]::Floor((Get-CimInstance Win32_ComputerSystem).TotalPhysicalMemory / 1MB)
        New-DatabaseCluster ([math]::Max(128, [math]::Min(2048, [math]::Floor($ramMb / 8))))
    }

    # 7. Database service. Existing data is copied before the new version migrates it, so a failed update can be undone.
    Start-DbService
    $dbCopy = $null
    if ($hadData -and (Test-AppDatabase)) {
        Write-Step 'Copying the database before the update'
        $dbCopy = Save-DatabaseCopy 'before-update'
        Write-Host "    $dbCopy"
    }

    # 8. Application database user and database.
    Initialize-AppDatabase $appPassword

    # 9. Application service.
    Register-AppService

    # 10. Firewall: only computers of the clinic's own network may open the web app.
    Write-Step 'Firewall'
    Get-NetFirewallRule -Name $FirewallRule -ErrorAction SilentlyContinue | Remove-NetFirewallRule
    New-NetFirewallRule -Name $FirewallRule -DisplayName 'MedClinic Server (web app)' -Direction Inbound -Action Allow `
        -Protocol TCP -LocalPort (@($webPort, $redirectPort) | Where-Object { $_ }) -RemoteAddress LocalSubnet -Profile Any | Out-Null

    # Certificate renewal (weekly and at startup) while https is on.
    if ($script:useTls) { Register-RenewTask $AppDir $DataDir } else { Unregister-RenewTask }

    # 11. Start and wait until the app answers. Database migrations of an update run now.
    Write-Step 'Starting MedClinic Server'
    Start-AppOrRollBack $webPort $HealthTimeoutSeconds $dbCopy 'MedClinic Server'

    # 12. Desktop shortcut and the addresses for the staff computers.
    $shortcut = Join-Path ([Environment]::GetFolderPath('CommonDesktopDirectory')) 'MedClinic.url'
    Write-TextFile $shortcut ("[InternetShortcut]`r`nURL={0}`r`n" -f (Get-Url 'localhost' $webPort -Tls:$script:useTls))
    $lan = @(Get-LanAddresses | ForEach-Object { Get-Url $_ $webPort -Tls:$script:useTls })
    Write-TextFile $addressFile (((@(Get-Url 'localhost' $webPort -Tls:$script:useTls) + $lan) -join "`r`n") + "`r`n")
    Write-TextFile (Join-Path $dirs.Config 'installed-version.txt') $Version

    Remove-Item $staging -Recurse -Force -ErrorAction SilentlyContinue
    Write-Step ("Done. Staff computers open: " + $(if ($lan.Count) { $lan -join ', ' } else { '(no network address found)' }))
    if ($staffDir) { Write-Host "    each staff computer once: run install-clinic-certificate.cmd from $staffDir as administrator" }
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
