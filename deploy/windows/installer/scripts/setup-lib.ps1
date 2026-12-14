# Steps shared by the Clinic Server and Vendor Platform installers: their own PostgreSQL (service, database, copy before
# an update) and their Java app as a WinSW service (program file swap, health wait, rollback).
# Dot-sourced after common.ps1. The caller's script sets, before calling these functions:
#   $AppService, $DbService      service names                $pgsqlDir, $serverDir, $staging   program folders
#   $dirs (PgData, PreUpdate)    data folders                 $script:dbPort, $script:DbName      database
#   $script:useTls               health check over https      $env:PGPASSWORD                     superuser password
# Plain ASCII on purpose (Windows PowerShell 5.1).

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

function Get-PsqlValue([string] $sql, [string] $database = 'postgres') { ((Invoke-Psql $sql $database) -join '').Trim() }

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

# The database superuser: kept from an earlier install, created otherwise (random password, never shown, Administrators
# only). Sets $script:dbPort and PGPASSWORD for the tools.
function Initialize-DbAdmin([string] $file) {
    $admin = Read-Properties $file
    if (-not $admin.ContainsKey('password')) {
        $port = (5432..5442 | Where-Object { Test-PortFree $_ } | Select-Object -First 1)
        if (-not $port) { throw 'No free port for the database (5432-5442 are all in use)' }
        $admin = @{ password = (New-Secret); port = "$port" }
        Write-TextFile $file ("# Database superuser. Administrators only.`r`npassword={0}`r`nport={1}`r`n" -f $admin.password, $admin.port)
        Set-Acl-Grants $file @("$($Sid.System):F", "$($Sid.Administrators):F") -Reset
    }
    $script:dbPort = [int]$admin.port
    $env:PGPASSWORD = $admin.password
}

function Save-DatabaseCopy([string] $label) {
    New-Item -ItemType Directory -Force -Path $dirs.PreUpdate | Out-Null
    $file = Join-Path $dirs.PreUpdate ("{0:yyyyMMdd-HHmmss}-{1}.dump" -f (Get-Date), $label)
    Invoke-Native -Exe (Pg 'pg_dump') -Arguments @('-h', 'localhost', '-p', $script:dbPort, '-U', 'postgres',
        '--format=custom', '--file', $file, $script:DbName) | Out-Null
    # Keep the two newest copies: enough to step back once, small enough not to fill the disk.
    Get-ChildItem $dirs.PreUpdate -Filter '*.dump' | Sort-Object LastWriteTime -Descending | Select-Object -Skip 2 |
        Remove-Item -Force
    return $file
}

function Restore-DatabaseCopy([string] $file) {
    $db = $script:DbName
    Invoke-Native -Exe (Pg 'dropdb') -Arguments @('-h', 'localhost', '-p', $script:dbPort, '-U', 'postgres', '--force', '--if-exists', $db) | Out-Null
    Invoke-Native -Exe (Pg 'createdb') -Arguments @('-h', 'localhost', '-p', $script:dbPort, '-U', 'postgres', '-O', $db, $db) | Out-Null
    Invoke-Native -Exe (Pg 'pg_restore') -Arguments @('-h', 'localhost', '-p', $script:dbPort, '-U', 'postgres', '-d', $db,
        '--no-owner', "--role=$db", '--exit-on-error', $file) | Out-Null
}

# The database major version cannot change in place (that needs pg_upgrade): refuse before touching anything.
function Assert-SamePgMajor {
    $versionFile = Join-Path $dirs.PgData 'PG_VERSION'
    $new = Get-PgMajor (Join-Path $staging 'pgsql\bin')
    if (Test-Path $versionFile) {
        $dataMajor = [int]([IO.File]::ReadAllText($versionFile).Trim())
        if ($dataMajor -ne $new.Major) {
            throw "The database is PostgreSQL $dataMajor, this setup brings $($new.Major). A major upgrade needs a manual migration."
        }
    }
    return $new
}

# PostgreSQL binaries are replaced only when the minor version changed (the services are stopped for that).
function Install-PgFiles($newPg) {
    $oldPg = if (Test-Path (Pg 'postgres')) { Get-PgMajor (Join-Path $pgsqlDir 'bin') } else { $null }
    if ($oldPg -and $oldPg.Full -eq $newPg.Full) { return }
    Stop-ServiceIfRunning $AppService
    Stop-ServiceIfRunning $DbService
    if (Test-Path "$pgsqlDir.previous") { Remove-Item "$pgsqlDir.previous" -Recurse -Force }
    if (Test-Path $pgsqlDir) { Rename-Item $pgsqlDir "$pgsqlDir.previous" }
    Move-Item (Join-Path $staging 'pgsql') $pgsqlDir
    Write-Host "    PostgreSQL $($newPg.Full)"
}

function Install-ServerFiles {
    # The service keeps pointing at <AppDir>\server; the previous files stay in server.previous for a rollback.
    $previous = "$serverDir.previous"
    if (Test-Path $previous) { Remove-Item $previous -Recurse -Force }
    if (Test-Path $serverDir) { Rename-Item $serverDir $previous }
    Move-Item (Join-Path $staging 'server') $serverDir
    $xmlFile = Join-Path $serverDir "$AppService.xml"
    $xml = [IO.File]::ReadAllText($xmlFile)
    $xml = $xml.Replace('@DATA_URL@', $DataDir.Replace('\', '/')).Replace('@DATA@', $DataDir)
    Write-TextFile $xmlFile $xml
}

# A new database cluster: ICU locale, so Cyrillic/Latin case-insensitive search and sorting work on every Windows
# language (Windows locale names are not portable). initdb drops Administrator rights itself, so the installing user
# gets explicit rights on pgdata while it runs. Localhost only.
function New-DatabaseCluster([int] $sharedBuffersMb) {
    Write-Step 'Creating the database'
    $me = '*' + [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
    Set-Acl-Grants $dirs.PgData @("${me}:(OI)(CI)F")
    $pwFile = Join-Path $env:TEMP ("medclinic-{0}.tmp" -f [guid]::NewGuid())
    Write-TextFile $pwFile $env:PGPASSWORD
    try {
        Invoke-Native -Exe (Pg 'initdb') -Arguments @('-D', $dirs.PgData, '-U', 'postgres', "--pwfile=$pwFile",
            '-A', 'scram-sha-256', '--encoding=UTF8', '--locale=C', '--locale-provider=icu', '--icu-locale=und') | Out-Null
    } finally { Remove-Item $pwFile -Force -ErrorAction SilentlyContinue }
    Invoke-Native -Exe 'icacls.exe' -Arguments @($dirs.PgData, '/remove:g', $me, '/T', '/Q') -Quiet | Out-Null
    $conf = @(
        '', '# --- MedClinic installer ---',
        "listen_addresses = 'localhost'",
        "port = $($script:dbPort)",
        "shared_buffers = ${sharedBuffersMb}MB",
        'logging_collector = on',
        "log_directory = 'log'",
        "log_filename = 'postgresql-%a.log'",
        'log_truncate_on_rotation = on',
        "timezone = 'UTC'"
    ) -join "`r`n"
    Add-Content -Path (Join-Path $dirs.PgData 'postgresql.conf') -Value $conf -Encoding Ascii
}

function Start-DbService {
    if (-not (Get-ServiceOrNull $DbService)) {
        Write-Step 'Registering the database service'
        Invoke-Native -Exe (Pg 'pg_ctl') -Arguments @('register', '-N', $DbService, '-U', 'NT AUTHORITY\NetworkService',
            '-D', $dirs.PgData, '-S', 'auto') | Out-Null
    }
    Set-RestartOnFailure $DbService
    Start-Service $DbService
    Wait-Database
}

# The app's own database user and database, named $script:DbName (created the first time, password kept in step with
# the config file afterwards, e.g. after the file was restored from a copy).
function Initialize-AppDatabase([string] $password) {
    $db = $script:DbName
    if ((Get-PsqlValue "select count(*) from pg_roles where rolname = '$db';") -eq '0') {
        Write-Step 'Creating the application database'
        Invoke-Psql "create role $db login password '$password';" | Out-Null
        Invoke-Psql "create database $db owner $db;" | Out-Null
        Invoke-Psql "revoke all on database $db from public;" | Out-Null
    } else {
        Invoke-Psql "alter role $db password '$password';" | Out-Null
    }
}

function Test-AppDatabase { (Get-PsqlValue "select count(*) from pg_database where datname = '$($script:DbName)';") -eq '1' }

# The app service (WinSW). Runs as LocalService: no rights on the database files or the superuser password.
function Register-AppService {
    if (-not (Get-ServiceOrNull $AppService)) {
        Write-Step 'Registering the application service'
        Invoke-Native -Exe (Join-Path $serverDir "$AppService.exe") -Arguments @('install') | Out-Null
        $svc = Get-CimInstance Win32_Service -Filter "Name='$AppService'"
        $r = Invoke-CimMethod -InputObject $svc -MethodName Change -Arguments @{ StartName = 'NT AUTHORITY\LocalService'; StartPassword = '' }
        if ($r.ReturnValue -ne 0) { throw "Could not set the service account (code $($r.ReturnValue))" }
    }
    # WinSW's own <onfailure> is not enough: running as LocalService it cannot set its own recovery actions, so a
    # killed or crashed app stayed down (found by the CI power-cut test). Set here, as Administrator.
    Set-RestartOnFailure $AppService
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

# Starts the app and waits until it answers (database migrations of an update run now). If it does not, an update
# is undone: the database copy and the previous program files are put back and the old version is started again.
function Start-AppOrRollBack([int] $port, [int] $seconds, [string] $dbCopy, [string] $productName) {
    if (Start-AppHealthy $port $seconds) { return }
    if ($dbCopy -and (Test-Path "$serverDir.previous")) {
        Write-Step 'The new version did not start: restoring the previous version'
        Stop-AppForSure
        Restore-DatabaseCopy $dbCopy
        if (Restore-ServerFiles) {
            $back = Start-AppHealthy $port ([math]::Max($seconds, 600))
            throw ("Update to $Version failed; the previous version was restored" + $(if ($back) { ' and is running.' } else { ' but did not start either.' }))
        }
    }
    throw "$productName did not start within $seconds seconds. See $($dirs.Logs)"
}
