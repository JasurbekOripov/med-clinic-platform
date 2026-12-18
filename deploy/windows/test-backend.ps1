# Runs the Clinic Server backend tests (or, with -Project vendor, the Vendor Platform's) on a Windows PC without
# Docker (such as the clinic server itself): starts a throwaway PostgreSQL 17 cluster with the PostgreSQL binaries the
# clinic installer ships, on its own port and folder, runs the tests against it and stops it again. The clinic's own
# database (MedClinicDB) is never touched.
#
#   powershell -ExecutionPolicy Bypass -File deploy\windows\test-backend.ps1
#   powershell -ExecutionPolicy Bypass -File deploy\windows\test-backend.ps1 -Tests '*Lab*'
#   powershell -ExecutionPolicy Bypass -File deploy\windows\test-backend.ps1 -Project vendor
#
# Needs JDK 21 (JAVA_HOME). The cluster lives in %TEMP%\medclinic-pgtest and is wiped on every run.
# Plain ASCII on purpose (Windows PowerShell 5.1).
param(
    [string]$PgBin = 'C:\Program Files\MedClinic\pgsql\bin',
    [int]$Port = 55432,
    [string]$Tests,
    [ValidateSet('clinic', 'vendor')][string]$Project = 'clinic',
    [string]$DataDir = (Join-Path $env:TEMP 'medclinic-pgtest')
)
# Continue: PowerShell 5.1 turns a native tool's stderr (pg_ctl's "no server running") into a fatal error under Stop;
# exit codes are checked by hand instead.
$ErrorActionPreference = 'Continue'
$root = Resolve-Path (Join-Path $PSScriptRoot '..\..')
foreach ($tool in 'initdb.exe', 'pg_ctl.exe', 'psql.exe') {
    if (-not (Test-Path (Join-Path $PgBin $tool))) { throw "$tool not found in $PgBin (pass -PgBin)" }
}
if (-not $env:JAVA_HOME) { $env:JAVA_HOME = [Environment]::GetEnvironmentVariable('JAVA_HOME', 'Machine') }

$pgCtl = Join-Path $PgBin 'pg_ctl.exe'
if (Test-Path $DataDir) {
    & $pgCtl stop -D $DataDir -m immediate 2>$null | Out-Null
    Remove-Item -Recurse -Force $DataDir
}
Write-Host "==> Throwaway PostgreSQL in $DataDir on port $Port"
& (Join-Path $PgBin 'initdb.exe') -D $DataDir -U test --auth=trust -E UTF8 --locale=C | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'initdb failed' }
# Output to a file, never a pipe: the server inherits pg_ctl's output handles and keeps them open, so PowerShell
# would wait on a pipe forever.
$ctlLog = Join-Path $env:TEMP 'medclinic-pgtest-ctl.log'
$serverLog = Join-Path $env:TEMP 'medclinic-pgtest.log'
cmd /c "`"$pgCtl`" start -D `"$DataDir`" -w -l `"$serverLog`" -o `"-p $Port -c listen_addresses=127.0.0.1`" > `"$ctlLog`" 2>&1"
if ($LASTEXITCODE -ne 0) { Get-Content $ctlLog; throw 'PostgreSQL did not start' }
try {
    & (Join-Path $PgBin 'psql.exe') -h 127.0.0.1 -p $Port -U test -d postgres -q -c "create database ${Project}_test" | Out-Null
    $env:CLINIC_TEST_EXTERNAL_DB = 'true'
    $env:VENDOR_TEST_EXTERNAL_DB = 'true'
    $env:SPRING_DATASOURCE_URL = "jdbc:postgresql://127.0.0.1:$Port/${Project}_test"
    $env:SPRING_DATASOURCE_USERNAME = 'test'
    $env:SPRING_DATASOURCE_PASSWORD = 'test'
    # UTC like CI: the JDBC driver gives each connection the JVM's time zone, and some tests read timestamps as text.
    $env:JAVA_TOOL_OPTIONS = '-Duser.timezone=UTC'
    $module = if ($Project -eq 'vendor') { 'vendor-platform' } else { 'clinic-server' }
    $gradleArgs = @(":$module`:backend:test", '--continue')
    if ($Tests) { $gradleArgs += @('--tests', $Tests) }
    Write-Host "==> Backend tests ($(if ($Tests) { $Tests } else { 'all' }))"
    Push-Location $root
    try { & .\gradlew.bat @gradleArgs; $code = $LASTEXITCODE } finally { Pop-Location }
    Write-Host "==> Report: $root\$module\backend\build\reports\tests\test\index.html"
} finally {
    & $pgCtl stop -D $DataDir -m fast | Out-Null
    Remove-Item Env:JAVA_TOOL_OPTIONS, Env:CLINIC_TEST_EXTERNAL_DB, Env:VENDOR_TEST_EXTERNAL_DB, Env:SPRING_DATASOURCE_URL, Env:SPRING_DATASOURCE_USERNAME, Env:SPRING_DATASOURCE_PASSWORD -ErrorAction SilentlyContinue
}
exit $code
