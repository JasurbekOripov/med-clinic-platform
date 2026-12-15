# Adds a list of price-list groups and services (price-lists\*.json) to a running Clinic Server through its
# public HTTP API, signed in as the Admin: every change is checked and audited exactly as in the browser.
#
# - New services get price 0 and are INACTIVE, so nobody can order them before the Admin sets the price and
#   switches them on in "Narxlar". New services added later are added one by one in "Narxlar" as usual.
# - Safe to run again: a group or service that already exists (same name, case and spaces ignored; a service
#   within its group) is left untouched, whatever its price or state.
#
# Run on the server:   add-services.bat            (or: add-services.bat price-lists\other-list.json)
#
# Plain ASCII on purpose (Windows PowerShell 5.1 reads scripts without a BOM in the ANSI code page);
# all names live in the JSON file (UTF-8).
param(
    [string]$File = (Join-Path $PSScriptRoot 'price-lists\services.json'),
    [string]$ClinicUrl = 'https://localhost',
    [string]$Login
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version 2
. (Join-Path $PSScriptRoot 'clinic-api.ps1')

# --- input ------------------------------------------------------------------------------------------------

if (-not (Test-Path -LiteralPath $File)) { throw "File not found: $File" }
$data = Get-Content -Raw -Encoding UTF8 -LiteralPath $File | ConvertFrom-Json

$problems = @()
$seenGroups = @{}
foreach ($g in @($data.groups)) {
    if ([string]::IsNullOrWhiteSpace($g.name) -or $g.name.Length -gt 100) { $problems += "group name empty or over 100 characters: '$($g.name)'" }
    if ($seenGroups.ContainsKey((Key $g.name))) { $problems += "group twice in the file: '$($g.name)'" }
    $seenGroups[(Key $g.name)] = $true
    $seen = @{}
    foreach ($s in @($g.services)) {
        if ([string]::IsNullOrWhiteSpace($s) -or $s.Length -gt 200) { $problems += "service name empty or over 200 characters: '$s'" }
        if ($seen.ContainsKey((Key $s))) { $problems += "service twice in group '$($g.name)': '$s'" }
        $seen[(Key $s)] = $true
    }
}
if ($problems) { throw "Nothing was changed. Fix the file first:`n  " + ($problems -join "`n  ") }

$me = Connect-Clinic $Login @('PRICE_LIST_MANAGE')

# --- add what is missing ----------------------------------------------------------------------------------

Step "Price list from $(Split-Path -Leaf $File)"
$groups = @(Invoke-Api GET '/api/v1/catalog/groups')
$services = @(Invoke-Api GET '/api/v1/catalog/services')
$nextOrder = 10
if ($groups.Count -gt 0) { $nextOrder = [int](@($groups | ForEach-Object { $_.sortOrder }) | Measure-Object -Maximum).Maximum + 10 }

$addedGroups = 0; $added = 0; $kept = 0
foreach ($g in @($data.groups)) {
    $group = $groups | Where-Object { (Key $_.name) -eq (Key $g.name) } | Select-Object -First 1
    if ($group) {
        Say "group '$($g.name)': already there"
    } else {
        $group = Invoke-Api POST '/api/v1/catalog/groups' @{ name = $g.name; sortOrder = $nextOrder }
        $nextOrder += 10
        $addedGroups++
        Say "group '$($g.name)': added"
    }
    $inGroup = @($services | Where-Object { $_.groupId -eq $group.id } | ForEach-Object { Key $_.name })
    foreach ($name in @($g.services)) {
        if ($inGroup -contains (Key $name)) { $kept++; continue }
        Invoke-Api POST '/api/v1/catalog/services' @{
            groupId = $group.id; code = $null; name = $name; price = 0
            perDoctor = $false; doctorPrices = @(); active = $false
        } | Out-Null
        $added++
    }
}

Disconnect-Clinic

Step 'Done'
Say "$addedGroups new groups, $added new services (price 0, inactive), $kept already there and left as they were."
if ($added -gt 0) { Say 'Next: in "Narxlar" set each new service''s price and switch it on; only then can it be ordered.' }
