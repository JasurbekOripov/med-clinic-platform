# Local trial on Windows: checks Docker, builds and starts Vendor Platform + Clinic Server, opens the browser.
# Run by double-clicking start.bat (it bypasses the PowerShell script policy for this file only).
# -Demo (demo.bat): also fills the trial with a demo clinic (seed-demo.ps1) and prints the demo logins.
# Plain ASCII on purpose: Windows PowerShell 5.1 reads scripts without a BOM in the ANSI code page.
# 'Continue': in Windows PowerShell 5.1, 'Stop' turns any stderr line of docker (progress, warnings) into a fatal error.
# Failures are checked explicitly through $LASTEXITCODE instead.
param([switch]$Demo)
$ErrorActionPreference = 'Continue'
$repo = Resolve-Path (Join-Path $PSScriptRoot '..\..')
$compose = Join-Path $repo 'deploy\local\docker-compose.yml'

function Step($text) { Write-Host ''; Write-Host "==> $text" -ForegroundColor Cyan }
function Fail($text) { Write-Host ''; Write-Host $text -ForegroundColor Red; Read-Host 'Press Enter to close'; exit 1 }

function Test-Url($url) {
    try { (Invoke-WebRequest -Uri $url -UseBasicParsing -TimeoutSec 3).StatusCode -eq 200 } catch { $false }
}

# 1. Docker installed?
Step 'Checking Docker'
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    Write-Host 'Docker Desktop is not installed.' -ForegroundColor Yellow
    if (Get-Command winget -ErrorAction SilentlyContinue) {
        $answer = Read-Host 'Install it now with winget? Windows will ask for permission. (y/n)'
        if ($answer -eq 'y') {
            winget install -e --id Docker.DockerDesktop --accept-package-agreements --accept-source-agreements
            Fail 'Docker Desktop installed. Restart Windows, start Docker Desktop once (accept its terms), then run start.bat again.'
        }
    }
    Fail 'Install Docker Desktop from https://www.docker.com/products/docker-desktop/ , restart Windows, then run start.bat again.'
}

# 2. Docker engine running? Start Docker Desktop and wait for it if not.
docker info *> $null
if ($LASTEXITCODE -ne 0) {
    $desktop = Join-Path $env:ProgramFiles 'Docker\Docker\Docker Desktop.exe'
    if (Test-Path $desktop) {
        Write-Host 'Starting Docker Desktop (can take a minute)...'
        Start-Process $desktop
    } else {
        Write-Host 'Please start Docker Desktop.' -ForegroundColor Yellow
    }
    $deadline = (Get-Date).AddMinutes(4)
    do {
        Start-Sleep -Seconds 5
        docker info *> $null
    } while ($LASTEXITCODE -ne 0 -and (Get-Date) -lt $deadline)
    if ($LASTEXITCODE -ne 0) {
        Fail 'Docker engine did not start. Open Docker Desktop and look at its message (WSL update or virtualization in BIOS are the usual causes).'
    }
}
Write-Host 'Docker is running.' -ForegroundColor Green

# 3. Ports free (ignore our own containers from an earlier run)?
$ours = docker compose -f $compose ps -q 2>$null
if (-not $ours) {
    foreach ($port in 8080, 8081) {
        if (Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue) {
            Fail "Port $port is used by another program. Close it and run start.bat again."
        }
    }
}

# 4. Build and start in the background.
Step 'Building and starting (first time 5-15 minutes, later seconds)'
docker compose -f $compose up --build -d
if ($LASTEXITCODE -ne 0) { Fail 'Build failed. Copy the red lines above and send them to the developer.' }

# 5. Wait until both servers answer.
Step 'Waiting for the servers'
$deadline = (Get-Date).AddMinutes(5)
$vendorUp = $false; $clinicUp = $false
while ((Get-Date) -lt $deadline -and -not ($vendorUp -and $clinicUp)) {
    Start-Sleep -Seconds 5
    if (-not $vendorUp) { $vendorUp = Test-Url 'http://localhost:8080/actuator/health' }
    if (-not $clinicUp) { $clinicUp = Test-Url 'http://localhost:8081/actuator/health' }
    Write-Host -NoNewline '.'
}
Write-Host ''
if (-not ($vendorUp -and $clinicUp)) {
    docker compose -f $compose logs --tail 40
    Fail 'Servers did not start in time. Send the lines above to the developer.'
}

if ($Demo) {
    try { & (Join-Path $PSScriptRoot 'seed-demo.ps1') }
    catch { Fail ("Demo data could not be added: $($_.Exception.Message)`nRun reset.bat, then demo.bat again. If it repeats, send this text to the developer.") }
    Start-Process 'http://localhost:8081'
    Write-Host ''
    Write-Host 'Demo clinic is ready!' -ForegroundColor Green
    Write-Host '  Clinic Server:   http://localhost:8081   password for every user: Demo-2026'
    Write-Host '    admin      - owner/administrator: everything, reports, prices, salaries'
    Write-Host '    reception  - patients, visits, queue'
    Write-Host '    cashier    - payments, shift, receipts'
    Write-Host '    kardiolog, nevrolog - doctors: queue, conclusions'
    Write-Host '    nurse      - sample collection (tubes), inpatients'
    Write-Host '    lab        - lab results, forms, tubes'
    Write-Host '  Vendor Platform: http://localhost:8080   login: owner / Demo-2026'
    Write-Host '  Stop:            double-click stop.bat (data is kept); start again with demo.bat'
    Read-Host 'Press Enter to close this window (the servers keep running)'
    exit 0
}

Start-Process 'http://localhost:8080'
Start-Process 'http://localhost:8081'
Write-Host ''
Write-Host 'Ready!' -ForegroundColor Green
Write-Host '  Vendor Platform: http://localhost:8080   login: owner / Change-Me-Now-2026'
Write-Host '  Clinic Server:   http://localhost:8081   first-run setup, vendor address: http://vendor:8080'
Write-Host '  Stop:            double-click stop.bat (your data is kept)'
Read-Host 'Press Enter to close this window (the servers keep running)'
