# Stops the local trial. Data is kept; pass -Reset to delete all trial data as well.
param([switch]$Reset)
$compose = Join-Path (Resolve-Path (Join-Path $PSScriptRoot '..\..')) 'deploy\local\docker-compose.yml'
if ($Reset) {
    $answer = Read-Host 'Delete ALL trial data (clinics, patients, payments)? Type yes'
    if ($answer -ne 'yes') { exit 0 }
    docker compose -f $compose down -v
} else {
    docker compose -f $compose down
}
Read-Host 'Stopped. Press Enter to close'
