# Switches on every lab form that has a price but is still switched off (owner, 2026-12-17: "mark all lab tests with
# prices as active"), so Reception can order its test. Works through the Clinic Server's public HTTP API, signed in as
# the Admin or a lab worker who manages forms: every change is validated and audited as when the lab ticks "active"
# in the form editor.
#
# - A form counts as priced when each of its tests has a price above 0. Forms at price 0 are left off.
# - Nothing else of the form changes (name, rows, norms, prices); the form's tests go on sale with it.
# - Safe to run again: forms already on are skipped.
#
# Run on the server:   activate-priced-lab-forms.bat
#
# Plain ASCII on purpose (Windows PowerShell 5.1).
param(
    [string]$ClinicUrl = 'https://localhost',
    [string]$Login
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version 2
. (Join-Path $PSScriptRoot 'clinic-api.ps1')

$null = Connect-Clinic $Login @('LAB_TEMPLATES_MANAGE')
try {
    Step 'Lab forms with a price that are switched off'
    $templates = @(Invoke-Api GET '/api/v1/lab/templates')
    $todo = @($templates | Where-Object {
        $prices = @($_.prices)
        -not $_.active -and $prices.Count -gt 0 -and -not ($prices | Where-Object { $null -eq $_.price -or $_.price -le 0 })
    })
    if ($todo.Count -eq 0) {
        Say 'none: every priced form is already on'
    }
    foreach ($t in $todo) {
        $body = @{
            name = $t.name; sectionId = $t.sectionId; tubeTypeId = $t.tubeTypeId
            services = @(@($t.services) | ForEach-Object { @{ serviceId = $_.serviceId; rowIds = $_.rowIds } })
            rows = @($t.rows); columns = @($t.columns); active = $true; version = $t.version
        }
        Invoke-Api PUT "/api/v1/lab/templates/$($t.id)" $body | Out-Null
        $sum = (@($t.prices) | Measure-Object -Property price -Sum).Sum
        Say "'$($t.name)': switched on ($sum sum)"
    }
    Step 'Done'
    Say "$($todo.Count) form(s) switched on, $(@($templates).Count) forms in all."
} finally {
    Disconnect-Clinic
}
