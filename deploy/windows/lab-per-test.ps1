# Switches the lab forms the clinic sells one test per line (owner, 2026-12-19, with the paper price list: Albumin,
# Glyukoza, ALT ... each on its own) from one price for the whole form to a price per test, every new test at price 0
# (owner: "keep prices 0, the Admin will set them"). Which forms, and which headings are sold as one test, is in
# price-lists\lab-per-test.json. Works through the Clinic Server's public HTTP API, signed in as the Admin: every change
# is validated and audited as when the lab chooses "Har bir ko'rsatkich" in the form editor.
#
# - A test at price 0 is not on sale: Reception sees it once the Admin (Narxlar, or the lab form editor) types its price.
#   The form's old one-price test goes off sale (past visits keep their own copy).
# - A test that already has a price keeps it. Safe to run again.
# - Forms not listed, or not found on this server, are left as they are (reported).
#
# Run on the server:   lab-per-test.bat
#
# Plain ASCII on purpose (Windows PowerShell 5.1).
param(
    [string]$ClinicUrl = 'https://localhost',
    [string]$Login,
    [string]$Plan = (Join-Path $PSScriptRoot 'price-lists\lab-per-test.json')
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version 2
. (Join-Path $PSScriptRoot 'clinic-api.ps1')

$config = Get-Content -Raw -Encoding UTF8 $Plan | ConvertFrom-Json
$null = Connect-Clinic $Login @('PRICE_LIST_MANAGE|LAB_PRICES_MANAGE')
try {
    Step 'Lab forms sold one test per line'
    $templates = @(Invoke-Api GET '/api/v1/lab/templates')
    $switched = 0
    $tests = 0
    foreach ($entry in @($config.forms)) {
        $t = $templates | Where-Object { (Key $_.name) -eq (Key $entry.form) } | Select-Object -First 1
        if (-not $t) { Say "'$($entry.form)': not on this server, skipped"; continue }
        if (-not $t.sectionId) { Say "'$($t.name)': has no section (category), skipped"; continue }

        # Prices already set on this form's tests stay (by the row or heading they are priced on).
        $kept = @{}
        if ($t.priceMode -eq 'ROWS') {
            foreach ($p in @($t.prices)) { if ($p.priceRow -and $null -ne $p.price) { $kept[[string]$p.priceRow] = [long]$p.price } }
        }
        $headings = @(@($entry.headings) | ForEach-Object { Key $_ })
        $rowPrices = [ordered]@{}
        $under = $false
        $missing = New-Object System.Collections.Generic.List[string]
        foreach ($h in $headings) {
            if (-not (@($t.rows) | Where-Object { $_.kind -eq 'HEADER' -and (Key $_.name) -eq $h })) { $missing.Add($h) }
        }
        foreach ($row in @($t.rows)) {
            if ($row.kind -eq 'HEADER') {
                $under = $headings -contains (Key $row.name)
                if ($under) { $rowPrices[[string]$row.id] = $(if ($kept.ContainsKey([string]$row.id)) { $kept[[string]$row.id] } else { 0 }) }
                continue
            }
            if ($under) { continue }
            $rowPrices[[string]$row.id] = $(if ($kept.ContainsKey([string]$row.id)) { $kept[[string]$row.id] } else { 0 })
        }
        foreach ($m in $missing) { Say "'$($t.name)': heading '$m' not found, its rows are sold one by one" }
        if ($rowPrices.Count -eq 0) { Say "'$($t.name)': no rows to sell, skipped"; continue }

        $body = @{ mode = 'ROWS'; rowPrices = $rowPrices; version = $t.version }
        Invoke-Api PUT "/api/v1/lab/templates/$($t.id)/prices" $body | Out-Null
        $priced = @($rowPrices.Values | Where-Object { $_ -gt 0 }).Count
        Say "'$($t.name)': $($rowPrices.Count) tests ($priced with a price, the rest at 0)"
        $switched++
        $tests += $rowPrices.Count
    }
    Step 'Done'
    Say "$switched form(s), $tests tests. Tests at 0 are not on sale until the Admin types their price in Narxlar (or in the lab form)."
} finally {
    Disconnect-Clinic
}
