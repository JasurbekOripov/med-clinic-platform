# Adds the clinic's lab result forms (price-lists\lab-forms.json: sections, rows, units and the norms printed on the
# clinic's own forms) to a running Clinic Server through its public HTTP API, signed in as the Admin. Every change is
# validated and audited exactly as when the lab builds a form in the browser.
#
# - Each lab section becomes a price-list category; each form is priced as the lab does it on the form's price
#   screen, as the file says per form (owner, 2026-12-19, from the clinic's paper price list): "FORM" = the whole
#   form as one test, "ROWS" = one test per row marked "price": true. Every price is 0 until the Admin types it.
# - New forms are saved switched on (owner, 2026-12-19: "keep prices 0, the Admin will set them"): a test at price 0
#   is not on sale, and goes on sale as soon as the Admin types its price (lab form editor, or Narxlar + "Faol").
# - Safe to run again: a form that already exists (same name, case and spaces ignored) is left as it is; if it was
#   never priced (an earlier run stopped half-way), its prices are set.
# - Placeholder forms made by an earlier add-services.ps1 (one text row named after the test, linked to its service):
#   one with the same name as a form here gets this form's rows, keeping its service, price and on/off state. The
#   placeholders the file lists as replaced are offered for removal (with their services) when the service was
#   never priced or switched on; you confirm first. Anything else is left for the lab and the Admin.
#
# Run on the server:   add-lab-forms.bat
#
# Plain ASCII on purpose (Windows PowerShell 5.1); all names live in the JSON file (UTF-8).
param(
    [string]$File = (Join-Path $PSScriptRoot 'price-lists\lab-forms.json'),
    [string]$ClinicUrl = 'https://localhost',
    [string]$Login
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version 2
. (Join-Path $PSScriptRoot 'clinic-api.ps1')

function Prop($object, [string]$name) {
    $p = $object.PSObject.Properties[$name]
    if ($p) { $p.Value } else { $null }
}

# --- input ------------------------------------------------------------------------------------------------

if (-not (Test-Path -LiteralPath $File)) { throw "File not found: $File" }
$data = Get-Content -Raw -Encoding UTF8 -LiteralPath $File | ConvertFrom-Json
$forms = @($data.forms)

$problems = @()
$seenForms = @{}
foreach ($f in $forms) {
    if ([string]::IsNullOrWhiteSpace($f.name)) { $problems += 'a form without a name' ; continue }
    if ($seenForms.ContainsKey((Key $f.name))) { $problems += "form twice in the file: '$($f.name)'" }
    $seenForms[(Key $f.name)] = $true
    if ([string]::IsNullOrWhiteSpace($f.section)) { $problems += "form '$($f.name)' has no section" }
    if (@('FORM', 'ROWS') -notcontains $f.price) { $problems += "form '$($f.name)': price must be FORM or ROWS" }
    if ($f.price -eq 'ROWS' -and -not (@($f.rows) | Where-Object { Prop $_ 'price' })) { $problems += "form '$($f.name)': ROWS but no row has price: true" }
    if (@($f.rows).Count -eq 0) { $problems += "form '$($f.name)' has no rows" }
}
if ($problems) { throw "Nothing was changed. Fix the file first:`n  " + ($problems -join "`n  ") }

# One form of the file as the API takes it: new ids for rows and columns, norms per column by column id.
# Returns the request body and the ids of the rows the form is priced on (ROWS mode).
function Build-Form($f, [string]$sectionId) {
    $columns = @()
    $columnIds = @{}
    foreach ($name in @(Prop $f 'columns')) {
        if ($null -eq $name) { continue }
        $id = [guid]::NewGuid().ToString()
        $columns += @{ id = $id; name = $name }
        $columnIds[$name] = $id
    }
    $rows = @()
    $priced = @()
    foreach ($r in @($f.rows)) {
        $id = [guid]::NewGuid().ToString()
        $norms = @{}
        $columnNorms = Prop $r 'norms'
        if ($columnNorms) {
            foreach ($p in $columnNorms.PSObject.Properties) {
                if (-not $columnIds.ContainsKey($p.Name)) { throw "Form '$($f.name)', row '$($r.name)': no column '$($p.Name)'" }
                $norms[$columnIds[$p.Name]] = $p.Value
            }
        }
        $decimals = Prop $r 'decimals'
        $rows += @{
            id = $id; kind = $r.kind; name = $r.name; unit = (Prop $r 'unit')
            decimals = $(if ($null -ne $decimals) { [int]$decimals } else { 0 })
            options = @(Prop $r 'options' | Where-Object { $_ } | ForEach-Object { @{ label = $_.label; normal = [bool]$_.normal } })
            normalPositive = $false
            ranges = @(Prop $r 'ranges' | Where-Object { $_ })
            normalText = $(if ($columns.Count -eq 0) { Prop $r 'normal' } else { $null })
            columnNorms = $norms
            defaultText = $null
        }
        if (Prop $r 'price') { $priced += $id }
    }
    $body = @{ name = $f.name; sectionId = $sectionId; tubeTypeId = $null; services = @(); rows = $rows; columns = $columns; active = $true }
    [pscustomobject]@{ Body = $body; Priced = $priced }
}

# A form an earlier add-services.ps1 made: one text row named after the form, no columns, linked by hand to at most
# one service for the whole form, never priced by the lab.
function Test-Placeholder($t) {
    $rows = @($t.rows)
    $links = @($t.services)
    $rows.Count -eq 1 -and $rows[0].kind -eq 'TEXT' -and (Key $rows[0].name) -eq (Key $t.name) -and @($t.columns).Count -eq 0 -and
        $null -eq (Prop $t 'priceMode') -and $links.Count -le 1 -and -not ($links | Where-Object { $null -ne (Prop $_ 'rowIds') })
}

# Prices at 0, as the file says (owner, 2026-12-19, with the paper price list): FORM = the whole form as one test;
# ROWS = one test per row marked "price": true (a heading sells the rows under it together).
function Set-ZeroPrices($template, $f, [string[]]$pricedIds) {
    if ($f.price -eq 'ROWS') {
        $rowPrices = [ordered]@{}
        foreach ($id in $pricedIds) { $rowPrices[$id] = 0 }
        $body = @{ mode = 'ROWS'; formPrice = $null; rowPrices = $rowPrices; version = $template.version }
    } else {
        $body = @{ mode = 'FORM'; formPrice = 0; rowPrices = @{}; version = $template.version }
    }
    Invoke-Api PUT "/api/v1/lab/templates/$($template.id)/prices" $body | Out-Null
    if ($f.price -eq 'ROWS') { @($pricedIds).Count } else { 1 }
}

# --- sign in ----------------------------------------------------------------------------------------------

$me = Connect-Clinic $Login @('LAB_TEMPLATES_MANAGE', 'LAB_PRICES_MANAGE|PRICE_LIST_MANAGE')

# --- sections ---------------------------------------------------------------------------------------------

Step "Lab sections (each is a price-list category)"
$sections = @(Invoke-Api GET '/api/v1/lab/sections')
$sectionIds = @{}
$addedSections = 0
foreach ($name in @($forms | ForEach-Object { $_.section } | Select-Object -Unique)) {
    $found = $sections | Where-Object { (Key $_.name) -eq (Key $name) } | Select-Object -First 1
    if ($found) {
        if (-not $found.active) { Write-Host "    section '$name' exists but is switched off; its forms are added to it anyway" -ForegroundColor Yellow }
        $sectionIds[$name] = $found.id
        Say "'$name': already there"
    } else {
        $sectionIds[$name] = (Invoke-Api POST '/api/v1/lab/sections' @{ name = $name; active = $true }).id
        $addedSections++
        Say "'$name': added"
    }
}

# --- forms ------------------------------------------------------------------------------------------------

Step "Result forms from $(Split-Path -Leaf $File)"
$templates = @(Invoke-Api GET '/api/v1/lab/templates')
$addedForms = 0; $kept = 0; $tests = 0; $completed = 0
foreach ($f in $forms) {
    $existing = $templates | Where-Object { (Key $_.name) -eq (Key $f.name) } | Select-Object -First 1
    if ($existing) {
        if (Test-Placeholder $existing) {
            # Its service (and the Admin's price for it) stays; only the rows and columns are filled in.
            $body = (Build-Form $f $sectionIds[$f.section]).Body
            $body.services = @(@($existing.services) | ForEach-Object { @{ serviceId = $_.serviceId } })
            $body.active = [bool]$existing.active
            $body.version = $existing.version
            Invoke-Api PUT "/api/v1/lab/templates/$($existing.id)" $body | Out-Null
            $completed++
            Say "'$($f.name)': placeholder form completed with $(@($f.rows).Count) rows (its service and price kept)"
            continue
        }
        $kept++
        if ($null -eq (Prop $existing 'priceMode') -and @($existing.services).Count -eq 0) {
            # Rows of the file matched by name to the form's own rows (ROWS mode).
            $ids = @(@($f.rows) | Where-Object { Prop $_ 'price' } | ForEach-Object {
                $name = Key $_.name
                @($existing.rows) | Where-Object { (Key $_.name) -eq $name } | Select-Object -First 1 | ForEach-Object { [string]$_.id }
            })
            $n = Set-ZeroPrices $existing $f $ids
            $tests += $n
            Say "'$($f.name)': already there, priced now ($n tests)"
        } else {
            Say "'$($f.name)': already there, left as it is"
        }
        continue
    }
    $built = Build-Form $f $sectionIds[$f.section]
    $created = Invoke-Api POST '/api/v1/lab/templates' $built.Body
    $n = Set-ZeroPrices $created $f $built.Priced
    $tests += $n
    $addedForms++
    Say "'$($f.name)': added, $(@($f.rows).Count) rows, $n tests"
}

# --- placeholders these forms replace ----------------------------------------------------------------------

$replaced = @(Prop (Prop $data 'placeholders') 'replaced' | Where-Object { $_ } | ForEach-Object { Key $_ })
$removed = 0
if ($replaced) {
    $templates = @(Invoke-Api GET '/api/v1/lab/templates')
    $services = @(Invoke-Api GET '/api/v1/catalog/services')
    $unused = @(); $inUse = @()
    foreach ($t in $templates) {
        if ($replaced -notcontains (Key $t.name) -or -not (Test-Placeholder $t)) { continue }
        $serviceId = @($t.services | ForEach-Object { $_.serviceId }) | Select-Object -First 1
        $service = if ($serviceId) { $services | Where-Object { $_.id -eq $serviceId } | Select-Object -First 1 } else { $null }
        $sharedWith = @($templates | Where-Object { $_.id -ne $t.id -and (@($_.services) | Where-Object { $_.serviceId -eq $serviceId }) })
        if ($service -and ([long]$service.price -ne 0 -or $service.active -or $sharedWith)) { $inUse += $t.name }
        else { $unused += [pscustomobject]@{ Form = $t; Service = $service } }
    }
    if ($unused -or $inUse) { Step 'Placeholder forms replaced by the forms above' }
    foreach ($name in $inUse) {
        Write-Host "    '$name': its service has a price or is on sale, so it stays; the lab and Admin decide" -ForegroundColor Yellow
    }
    if ($unused) {
        foreach ($u in $unused) { Say "'$($u.Form.name)' (never priced, never on sale)" }
        $answer = Read-Host "    Remove these $($unused.Count) placeholder forms and their services? (y/n)"
        if ($answer -match '^\s*(y|yes|h|ha|\u0434|\u0434\u0430)\s*$') {
            foreach ($u in $unused) {
                Invoke-Api DELETE "/api/v1/lab/templates/$($u.Form.id)?version=$($u.Form.version)" | Out-Null
                if ($u.Service) { Invoke-Api DELETE "/api/v1/catalog/services/$($u.Service.id)?version=$($u.Service.version)" | Out-Null }
                $removed++
            }
            Say "$removed removed (soft delete: kept in the audit log)"
        } else {
            Say 'kept; the lab can remove them later in the form list'
        }
    }
}

Disconnect-Clinic

Step 'Done'
Say "$addedSections new sections, $addedForms new forms ($tests tests at price 0), $completed placeholders completed, $removed placeholders removed, $kept forms already there."
if ($addedForms -gt 0) { Say 'Next, as the Admin: type each test''s price (lab form editor, column Narx; or Narxlar). A test goes on sale once it has a price.' }
