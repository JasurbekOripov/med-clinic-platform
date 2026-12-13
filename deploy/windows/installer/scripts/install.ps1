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
$resultFile = Join-Path $DataDir 'install-result.txt'
$addressFile = Join-Path $DataDir 'address.txt'

New-Item -ItemType Directory -Force -Path $DataDir, $dirs.Logs | Out-Null
$transcript = Join-Path $dirs.Logs ("install-{0:yyyyMMdd-HHmmss}.log" -f (Get-Date))
Start-Transcript -Path $transcript | Out-Null
Remove-Item $resultFile -ErrorAction SilentlyContinue

function Pg([string] $tool) { Join-Path $pgsqlDir "bin\$tool.exe" }

function Get-PgMajor([string] $binDir) {
    $text = (Invoke-Native -Exe (Join-Path $binDir 'pg_ctl.exe') -Arguments @('-V') -Quiet) -join ' '
    if ($text -notmatch 'PostgreSQL\)\s+(\d+)\.(\d+)') { throw "Cannot read the PostgreSQL version from '$text'" }
    return @{ Major = [int]$Matches[1]; Full = "$($Matches[1]).$($Matches[2])" }
}

function Invoke-Psql([string] $sql, [string] $database = 'postgres') {
    Invoke-Native -Exe (Pg 'psql') -Arguments @('-h', 'localhost', '-p', $script:dbPort, '-U', 'postgres', '-d', $database,
        '-v', 'ON_ERROR_STOP=1', '-X', '-q', '-A', '-t', '-f', '-') -InputText $sql -Quiet
}

function Wait-Database {
    $deadline = (Get-Date).AddMinutes(2)
    do {
        & (Pg 'pg_isready') -h localhost -p $script:dbPort -q
        if ($LASTEXITCODE -eq 0) { return }
        Start-Sleep -Seconds 2
    } while ((Get-Date) -lt $deadline)
    throw 'The database did not start. See the PostgreSQL log in ' + (Join-Path $dirs.PgData 'log')
}

# Asks the app's health endpoint directly (no system proxy: a proxy set for the internet must not see this request).
# Over https the certificate is checked like a browser does (the clinic CA is trusted on this computer, 127.0.0.1 is in it).
function Get-Health([int] $port) {
    $scheme = if ($script:useTls) { 'https' } else { 'http' }
    $request = [System.Net.HttpWebRequest]::Create("${scheme}://127.0.0.1:$port/actuator/health")
    $request.Proxy = $null
    $request.Timeout = 5000
    $response = $request.GetResponse()
    try {
        $reader = New-Object System.IO.StreamReader($response.GetResponseStream())
        return @{ Status = [int]$response.StatusCode; Body = $reader.ReadToEnd() }
    } finally { $response.Close() }
}

function Wait-Healthy([int] $port, [int] $seconds) {
    $deadline = (Get-Date).AddSeconds($seconds)
    $lastError = ''
    do {
        Start-Sleep -Seconds 5
        try {
            $r = Get-Health $port
            if ($r.Status -eq 200 -and $r.Body -match '"UP"') { return $true }
            $lastError = "HTTP $($r.Status): $($r.Body)"
        } catch {
            $e = $_.Exception
            while ($e.InnerException) { $e = $e.InnerException }
            $lastError = $e.Message
        }
    } while ((Get-Date) -lt $deadline)
    # Enough detail in the log to see why without logging into the server.
    Write-Host "    no healthy answer on port ${port}: $lastError"
    Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue | ForEach-Object {
        $owner = (Get-Process -Id $_.OwningProcess -ErrorAction SilentlyContinue).Path
        Write-Host "    listening: $($_.LocalAddress):$($_.LocalPort) by $owner"
    }
    $tcp = New-Object System.Net.Sockets.TcpClient
    try { $tcp.Connect('127.0.0.1', $port); Write-Host '    plain TCP connect to 127.0.0.1 works' }
    catch { Write-Host "    plain TCP connect to 127.0.0.1 fails: $($_.Exception.InnerException.Message)" }
    finally { $tcp.Close() }
    return $false
}

# Starts the app and waits until it is healthy. A version that cannot even start (Windows reports the service start
# as failed) counts as not healthy, so the caller can roll back instead of stopping with an error.
function Start-AppHealthy([int] $port, [int] $seconds) {
    try { Start-Service $AppService } catch { Write-Host "    the service did not start: $($_.Exception.Message)"; return $false }
    return (Wait-Healthy $port $seconds)
}

# The first free port of the list; the log says who holds the others.
function Select-Port([int[]] $candidates) {
    foreach ($p in $candidates) {
        if (Test-PortFree $p) { return $p }
        $holder = Get-NetTCPConnection -State Listen -LocalPort $p -ErrorAction SilentlyContinue | Select-Object -First 1
        Write-Host "    port $p is used by process $($holder.OwningProcess) ($((Get-Process -Id $holder.OwningProcess -ErrorAction SilentlyContinue).ProcessName))"
    }
    throw "No free web port (tried $($candidates -join ', '))"
}

function Save-DatabaseCopy([string] $label) {
    New-Item -ItemType Directory -Force -Path $dirs.PreUpdate | Out-Null
    $file = Join-Path $dirs.PreUpdate ("{0:yyyyMMdd-HHmmss}-{1}.dump" -f (Get-Date), $label)
    Invoke-Native -Exe (Pg 'pg_dump') -Arguments @('-h', 'localhost', '-p', $script:dbPort, '-U', 'postgres',
        '--format=custom', '--file', $file, 'clinic') | Out-Null
    # Keep the two newest copies: enough to step back once, small enough not to fill the disk.
    Get-ChildItem $dirs.PreUpdate -Filter '*.dump' | Sort-Object LastWriteTime -Descending | Select-Object -Skip 2 |
        Remove-Item -Force
    return $file
}

function Restore-DatabaseCopy([string] $file) {
    Invoke-Native -Exe (Pg 'dropdb') -Arguments @('-h', 'localhost', '-p', $script:dbPort, '-U', 'postgres', '--force', '--if-exists', 'clinic') | Out-Null
    Invoke-Native -Exe (Pg 'createdb') -Arguments @('-h', 'localhost', '-p', $script:dbPort, '-U', 'postgres', '-O', 'clinic', 'clinic') | Out-Null
    Invoke-Native -Exe (Pg 'pg_restore') -Arguments @('-h', 'localhost', '-p', $script:dbPort, '-U', 'postgres', '-d', 'clinic',
        '--no-owner', '--role=clinic', '--exit-on-error', $file) | Out-Null
}

function Install-ServerFiles {
    # The service keeps pointing at <AppDir>\server; the previous files stay in server.previous for a rollback.
    $previous = "$serverDir.previous"
    if (Test-Path $previous) { Remove-Item $previous -Recurse -Force }
    if (Test-Path $serverDir) { Rename-Item $serverDir $previous }
    Move-Item (Join-Path $staging 'server') $serverDir
    $xml = [IO.File]::ReadAllText((Join-Path $serverDir 'MedClinicServer.xml'))
    $xml = $xml.Replace('@DATA_URL@', $DataDir.Replace('\', '/')).Replace('@DATA@', $DataDir)
    Write-TextFile (Join-Path $serverDir 'MedClinicServer.xml') $xml
}

function Stop-AppForSure {
    # A crashing service may be restarted by Windows (its failure actions) while we work: stop it again and end any
    # Java process still running from the program folder, so its files are not locked.
    for ($i = 0; $i -lt 6; $i++) {
        Stop-ServiceIfRunning $AppService
        Get-Process java -ErrorAction SilentlyContinue | Where-Object { $_.Path -like "$serverDir\*" } | Stop-Process -Force
        Start-Sleep -Seconds 2
        if ((Get-Service $AppService).Status -eq 'Stopped') { return }
    }
}

function Restore-ServerFiles {
    $previous = "$serverDir.previous"
    if (-not (Test-Path $previous)) { return $false }
    for ($i = 0; ; $i++) {
        Stop-AppForSure
        try { Remove-Item $serverDir -Recurse -Force; break } catch { if ($i -ge 5) { throw } }
    }
    Rename-Item $previous $serverDir
    return $true
}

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
    $admin = Read-Properties $adminSecret
    $app = Read-Properties $appConfig
    $fresh = -not $admin.ContainsKey('password')
    if ($fresh) {
        $script:dbPort = (5432..5442 | Where-Object { Test-PortFree $_ } | Select-Object -First 1)
        if (-not $script:dbPort) { throw 'No free port for the database (5432-5442 are all in use)' }
        $admin = @{ password = (New-Secret); port = "$($script:dbPort)" }
        Write-TextFile $adminSecret ("# Database superuser. Administrators only.`r`npassword={0}`r`nport={1}`r`n" -f $admin.password, $admin.port)
        Set-Acl-Grants $adminSecret @("$($Sid.System):F", "$($Sid.Administrators):F") -Reset
    }
    $script:dbPort = [int]$admin.port
    $env:PGPASSWORD = $admin.password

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

    # 3. The database major version cannot change in place (that needs pg_upgrade): refuse before touching anything.
    $pgVersionFile = Join-Path $dirs.PgData 'PG_VERSION'
    $newPg = Get-PgMajor (Join-Path $staging 'pgsql\bin')
    if (Test-Path $pgVersionFile) {
        $dataMajor = [int]([IO.File]::ReadAllText($pgVersionFile).Trim())
        if ($dataMajor -ne $newPg.Major) {
            throw "The database is PostgreSQL $dataMajor, this setup brings $($newPg.Major). A major upgrade needs a manual migration."
        }
    }

    # 4. A running older version stops here; the database is copied once it runs again (step 7).
    $hadData = Test-Path $pgVersionFile
    if (Get-ServiceOrNull $AppService) {
        Write-Step 'Stopping the running version'
        Stop-ServiceIfRunning $AppService
    }

    # 5. Program files. PostgreSQL binaries are replaced only when the minor version changed.
    Write-Step 'Program files'
    $oldPg = if (Test-Path (Pg 'postgres')) { Get-PgMajor (Join-Path $pgsqlDir 'bin') } else { $null }
    if (-not $oldPg -or $oldPg.Full -ne $newPg.Full) {
        Stop-ServiceIfRunning $AppService
        Stop-ServiceIfRunning $DbService
        if (Test-Path "$pgsqlDir.previous") { Remove-Item "$pgsqlDir.previous" -Recurse -Force }
        if (Test-Path $pgsqlDir) { Rename-Item $pgsqlDir "$pgsqlDir.previous" }
        Move-Item (Join-Path $staging 'pgsql') $pgsqlDir
        Write-Host "    PostgreSQL $($newPg.Full)"
    }
    Install-ServerFiles
    Write-Host "    MedClinic Server $Version"

    # 6. A new database: ICU locale, so Cyrillic/Latin case-insensitive search and sorting work on every Windows
    # language (Windows locale names are not portable). initdb drops Administrator rights itself, so the installing
    # user gets explicit rights on pgdata while it runs.
    if (-not (Test-Path $pgVersionFile)) {
        Write-Step 'Creating the database'
        $me = '*' + [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
        Set-Acl-Grants $dirs.PgData @("${me}:(OI)(CI)F")
        $pwFile = Join-Path $env:TEMP ("medclinic-{0}.tmp" -f [guid]::NewGuid())
        Write-TextFile $pwFile $admin.password
        try {
            Invoke-Native -Exe (Pg 'initdb') -Arguments @('-D', $dirs.PgData, '-U', 'postgres', "--pwfile=$pwFile",
                '-A', 'scram-sha-256', '--encoding=UTF8', '--locale=C', '--locale-provider=icu', '--icu-locale=und') | Out-Null
        } finally { Remove-Item $pwFile -Force -ErrorAction SilentlyContinue }
        Invoke-Native -Exe 'icacls.exe' -Arguments @($dirs.PgData, '/remove:g', $me, '/T', '/Q') -Quiet | Out-Null
        $ramMb = [math]::Floor((Get-CimInstance Win32_ComputerSystem).TotalPhysicalMemory / 1MB)
        $sharedMb = [math]::Max(128, [math]::Min(2048, [math]::Floor($ramMb / 8)))
        $conf = @(
            '', '# --- MedClinic installer ---',
            "listen_addresses = 'localhost'",
            "port = $($script:dbPort)",
            "shared_buffers = ${sharedMb}MB",
            'logging_collector = on',
            "log_directory = 'log'",
            "log_filename = 'postgresql-%a.log'",
            'log_truncate_on_rotation = on',
            "timezone = 'UTC'"
        ) -join "`r`n"
        Add-Content -Path (Join-Path $dirs.PgData 'postgresql.conf') -Value $conf -Encoding Ascii
    }

    # 7. Database service.
    if (-not (Get-ServiceOrNull $DbService)) {
        Write-Step 'Registering the database service'
        Invoke-Native -Exe (Pg 'pg_ctl') -Arguments @('register', '-N', $DbService, '-U', 'NT AUTHORITY\NetworkService',
            '-D', $dirs.PgData, '-S', 'auto') | Out-Null
    }
    # A crashed database is started again by Windows (10 s, 30 s, then every 60 s), like the app (WinSW onfailure).
    # failureflag: also when the service stops itself with an error, not only when its process disappears.
    Invoke-Native -Exe 'sc.exe' -Arguments @('failure', $DbService, 'reset=', '3600', 'actions=', 'restart/10000/restart/30000/restart/60000') -Quiet | Out-Null
    Invoke-Native -Exe 'sc.exe' -Arguments @('failureflag', $DbService, '1') -Quiet | Out-Null
    Start-Service $DbService
    Wait-Database

    # Existing data: copy it before the new version migrates it, so a failed update can be undone.
    $dbCopy = $null
    if ($hadData -and ((Invoke-Psql "select count(*) from pg_database where datname = 'clinic';") -join '').Trim() -eq '1') {
        Write-Step 'Copying the database before the update'
        $dbCopy = Save-DatabaseCopy 'before-update'
        Write-Host "    $dbCopy"
    }

    # 8. Application database user and database (only the first time).
    $exists = (Invoke-Psql "select count(*) from pg_roles where rolname = 'clinic';") -join ''
    if ($exists.Trim() -eq '0') {
        Write-Step 'Creating the application database'
        Invoke-Psql "create role clinic login password '$appPassword';" | Out-Null
        Invoke-Psql 'create database clinic owner clinic;' | Out-Null
        Invoke-Psql 'revoke all on database clinic from public;' | Out-Null
    } else {
        # Keeps the role in step with the config file (e.g. after the file was restored from a copy).
        Invoke-Psql "alter role clinic password '$appPassword';" | Out-Null
    }

    # 9. Application service (WinSW). Runs as LocalService: no rights on the database files or the superuser password.
    if (-not (Get-ServiceOrNull $AppService)) {
        Write-Step 'Registering the application service'
        Invoke-Native -Exe (Join-Path $serverDir 'MedClinicServer.exe') -Arguments @('install') | Out-Null
        $svc = Get-CimInstance Win32_Service -Filter "Name='$AppService'"
        $r = Invoke-CimMethod -InputObject $svc -MethodName Change -Arguments @{ StartName = 'NT AUTHORITY\LocalService'; StartPassword = '' }
        if ($r.ReturnValue -ne 0) { throw "Could not set the service account (code $($r.ReturnValue))" }
    }

    # 10. Firewall: only computers of the clinic's own network may open the web app.
    Write-Step 'Firewall'
    Get-NetFirewallRule -Name $FirewallRule -ErrorAction SilentlyContinue | Remove-NetFirewallRule
    New-NetFirewallRule -Name $FirewallRule -DisplayName 'MedClinic Server (web app)' -Direction Inbound -Action Allow `
        -Protocol TCP -LocalPort (@($webPort, $redirectPort) | Where-Object { $_ }) -RemoteAddress LocalSubnet -Profile Any | Out-Null

    # Certificate renewal (weekly and at startup) while https is on.
    if ($script:useTls) { Register-RenewTask $AppDir $DataDir } else { Unregister-RenewTask }

    # 11. Start and wait until the app answers. Database migrations of an update run now.
    Write-Step 'Starting MedClinic Server'
    if (-not (Start-AppHealthy $webPort $HealthTimeoutSeconds)) {
        if ($dbCopy -and (Test-Path "$serverDir.previous")) {
            Write-Step 'The new version did not start: restoring the previous version'
            Stop-AppForSure
            Restore-DatabaseCopy $dbCopy
            if (Restore-ServerFiles) {
                $back = Start-AppHealthy $webPort ([math]::Max($HealthTimeoutSeconds, 600))
                throw ("Update to $Version failed; the previous version was restored" + $(if ($back) { ' and is running.' } else { ' but did not start either.' }))
            }
        }
        throw "MedClinic Server did not start within $HealthTimeoutSeconds seconds. See $($dirs.Logs)"
    }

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
