# Fills the local trial with a demo clinic (deploy/windows/demo-data.json) through the public HTTP API,
# exactly as a person would in the browser: vendor creates clinic + licence + pairing code, the clinic pairs,
# staff, prices, lab forms, patients and paid visits are added. Every change is audited like a real one.
#
# Safe to run again: a clinic that is already set up and has services is left untouched.
# A run that failed half-way: double-click reset.bat, then demo.bat again.
#
# Plain ASCII on purpose (Windows PowerShell 5.1 reads scripts without a BOM in the ANSI code page);
# all Uzbek text lives in demo-data.json (UTF-8).
param(
    [string]$VendorUrl = 'http://localhost:8080',
    [string]$ClinicUrl = 'http://localhost:8081',
    # How the clinic container reaches the vendor container (docker compose service name).
    [string]$VendorUrlFromClinic = 'http://vendor:8080',
    [string]$VendorOwnerPassword = 'Change-Me-Now-2026'
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version 2

# Windows PowerShell 5.1 serialises arrays as {"value":[..],"Count":n} unless this type data is removed.
if ($PSVersionTable.PSVersion.Major -lt 6) { Remove-TypeData System.Array -ErrorAction SilentlyContinue }

$data = Get-Content -Raw -Encoding UTF8 -Path (Join-Path $PSScriptRoot 'demo-data.json') | ConvertFrom-Json
$password = $data.password

function Say($text) { Write-Host "    $text" }
function Step($text) { Write-Host ''; Write-Host "==> $text" -ForegroundColor Cyan }

# --- HTTP client: cookie session + CSRF token, JSON in UTF-8 ---------------------------------------------

function New-Api([string]$base) {
    [pscustomobject]@{ Base = $base; Session = New-Object Microsoft.PowerShell.Commands.WebRequestSession }
}

# Cookie-to-header CSRF, as the browser does: the XSRF-TOKEN cookie goes back in the X-XSRF-TOKEN header.
# The server replaces the cookie on login, so it is read before every request.
function Get-CsrfToken($api) {
    $find = { $api.Session.Cookies.GetCookies([Uri]$api.Base) | Where-Object { $_.Name -eq 'XSRF-TOKEN' } | Select-Object -First 1 }
    $cookie = & $find
    if (-not $cookie) {
        Invoke-RestMethod -Uri "$($api.Base)/api/v1/auth/csrf" -WebSession $api.Session -UseBasicParsing | Out-Null
        $cookie = & $find
    }
    if (-not $cookie) { throw "$($api.Base) did not set a CSRF cookie" }
    $cookie.Value
}

function Invoke-Api($api, [string]$method, [string]$path, $body = $null) {
    $headers = @{}
    if ($method -ne 'GET') { $headers['X-XSRF-TOKEN'] = Get-CsrfToken $api }
    $request = @{ Uri = "$($api.Base)$path"; Method = $method; WebSession = $api.Session; Headers = $headers; UseBasicParsing = $true }
    if ($null -ne $body) {
        # Bytes, not a string: 5.1 would send a string body in ISO-8859-1 and break Uzbek letters.
        $request.Body = [Text.Encoding]::UTF8.GetBytes(($body | ConvertTo-Json -Depth 20 -Compress))
        $request.ContentType = 'application/json; charset=utf-8'
    }
    try {
        # Assigned first: emitting the variable unrolls a JSON array, so @(...) at the call site counts its items
        # (an empty array would otherwise arrive as one item).
        $result = Invoke-RestMethod @request
    } catch {
        $detail = if ($_.ErrorDetails) { $_.ErrorDetails.Message } else { '' }
        throw "$method $($api.Base)$path failed: $($_.Exception.Message) $detail"
    }
    $result
}

# Logs in; when the account must change its password first (new staff, vendor owner), sets $newPassword.
# A password change ends the server session, so the account logs in again with the new password.
function Connect-As([string]$base, [string]$login, [string]$pass, [string]$newPassword = $null) {
    $api = New-Api $base
    $me = Invoke-Api $api POST '/api/v1/auth/login' @{ login = $login; password = $pass }
    if ($me.mustChangePassword -and $newPassword) {
        Invoke-Api $api POST '/api/v1/auth/password' @{ currentPassword = $pass; newPassword = $newPassword } | Out-Null
        $api = New-Api $base
        Invoke-Api $api POST '/api/v1/auth/login' @{ login = $login; password = $newPassword } | Out-Null
    }
    $api
}

function Try-Connect([string]$base, [string]$login, [string]$pass) {
    try { Connect-As $base $login $pass } catch { $null }
}

function Today { (Get-Date).ToString('yyyy-MM-dd') }

# --- 1. Vendor: clinic, branch, licence, pairing code ------------------------------------------------------

function New-PairingCode {
    Step 'Vendor Platform: demo clinic, licence, pairing code'
    $vendor = Try-Connect $VendorUrl 'owner' $password
    if (-not $vendor) { $vendor = Connect-As $VendorUrl 'owner' $VendorOwnerPassword $password }

    $v = $data.vendor
    $clinic = Invoke-Api $vendor POST '/api/v1/clinics' $v.clinic
    $branch = Invoke-Api $vendor POST "/api/v1/clinics/$($clinic.id)/branches" $v.branch
    $catalog = Invoke-Api $vendor GET '/api/v1/license-catalog'
    Invoke-Api $vendor POST "/api/v1/clinics/$($clinic.id)/licenses" @{
        plan = $v.license.plan; modules = @($catalog.modules); maxUsers = $v.license.maxUsers; maxBranches = $v.license.maxBranches
        startsOn = Today; endsOn = (Get-Date).AddDays($v.license.days).ToString('yyyy-MM-dd'); expiryGraceDays = $v.license.expiryGraceDays
    } | Out-Null
    $pairing = Invoke-Api $vendor POST "/api/v1/branches/$($branch.id)/pairing-codes"
    Say "clinic '$($v.clinic.name)' with a $($v.license.days)-day licence"
    $pairing.code
}

# --- 2. Clinic: pair + first admin ----------------------------------------------------------------------

$setup = New-Api $ClinicUrl
$status = Invoke-Api $setup GET '/api/v1/setup/status'

if (-not $status.paired) {
    $code = New-PairingCode
    Step 'Clinic Server: pairing with the Vendor Platform'
    Invoke-Api $setup POST '/api/v1/setup/pair' @{ vendorUrl = $VendorUrlFromClinic; code = $code } | Out-Null
    Say 'paired'
}
if (-not $status.hasAdmin) {
    Step 'Clinic Server: administrator'
    Invoke-Api $setup POST '/api/v1/setup/admin' @{ fullName = $data.admin.fullName; login = $data.admin.login; password = $password; vendorSupportPassword = $null } | Out-Null
    Say "login '$($data.admin.login)'"
}

$admin = Connect-As $ClinicUrl $data.admin.login $password
if (@(Invoke-Api $admin GET '/api/v1/catalog/services').Count -gt 0) {
    Step 'The demo clinic already has data: nothing to add.'
    return
}

# --- 3. Settings + staff ---------------------------------------------------------------------------------

Step 'Clinic settings and staff'
$current = Invoke-Api $admin GET '/api/v1/settings'
$settings = @{}
foreach ($p in $current.PSObject.Properties) { $settings[$p.Name] = $p.Value }
foreach ($p in $data.settings.PSObject.Properties) { $settings[$p.Name] = $p.Value }
Invoke-Api $admin PUT '/api/v1/settings' $settings | Out-Null

$roles = @(Invoke-Api $admin GET '/api/v1/roles')
$staffIds = @{}
$users = @{ $data.admin.login = $admin }
foreach ($s in $data.staff) {
    $role = $roles | Where-Object { $_.template -eq $s.template } | Select-Object -First 1
    if (-not $role) { throw "No role with template $($s.template)" }
    $created = Invoke-Api $admin POST '/api/v1/staff' @{
        login = $s.login; password = $password; fullName = $s.fullName; position = $s.position; phone = $s.phone
        roleId = $role.id; granted = @(); denied = @()
    }
    $staffIds[$s.login] = $created.id
    $users[$s.login] = Connect-As $ClinicUrl $s.login $password
    Say "$($s.login) ($($s.position))"
}

# --- 4. Catalog, discounts, agents, queues, wards -----------------------------------------------------------

Step 'Prices, discounts, referral agents, queues, wards'
$serviceIds = @{}
$order = 0
foreach ($g in $data.groups) {
    $order += 10
    $group = Invoke-Api $admin POST '/api/v1/catalog/groups' @{ name = $g.name; sortOrder = $order }
    foreach ($s in $g.services) {
        $doctors = @()
        if ($s.PSObject.Properties['doctors']) {
            $doctors = @($s.doctors | ForEach-Object { @{ staffId = $staffIds[$_.login]; price = $_.price } })
        }
        $service = Invoke-Api $admin POST '/api/v1/catalog/services' @{
            groupId = $group.id; code = $s.code; name = $s.name; price = $s.price
            perDoctor = ($doctors.Count -gt 0); doctorPrices = $doctors; active = $true
            doctorIds = @($doctors | ForEach-Object { $_.staffId })
        }
        $serviceIds[$s.code] = $service.id
    }
}
$discountIds = @{}
foreach ($d in $data.discounts) {
    $discountIds[$d.name] = (Invoke-Api $admin POST '/api/v1/catalog/discounts' @{ name = $d.name; percent = $d.percent; active = $true }).id
}
$agentIds = @{}
foreach ($a in $data.agents) {
    $agentIds[$a.name] = (Invoke-Api $admin POST '/api/v1/agents' @{ name = $a.name; phone = $a.phone; fee = $a.fee; notes = $a.notes; active = $true }).id
}
foreach ($q in $data.queues) {
    Invoke-Api $admin POST '/api/v1/queues' @{
        name = $q.name; prefix = $q.prefix; room = $q.room; doctorId = $staffIds[$q.doctor]
        serviceIds = @($q.services | ForEach-Object { $serviceIds[$_] }); active = $true
    } | Out-Null
}
foreach ($w in $data.wards) {
    Invoke-Api $admin POST '/api/v1/inpatient/wards' @{ name = $w.name; beds = $w.beds; price = $w.price; active = $true } | Out-Null
}
Say "$($serviceIds.Count) services in $(@($data.groups).Count) groups"

# --- 5. Lab: sections, tubes, forms (made by the lab user, as in real life) ---------------------------------

Step 'Lab: sections, tubes, result forms'
$lab = $users['lab']
$sectionIds = @{}
foreach ($name in $data.lab.sections) { $sectionIds[$name] = (Invoke-Api $lab POST '/api/v1/lab/sections' @{ name = $name }).id }
$tubeIds = @{}
foreach ($t in $data.lab.tubes) { $tubeIds[$t.key] = (Invoke-Api $lab POST '/api/v1/lab/tubes' @{ name = $t.name; color = $t.color }).id }

$formTube = @{}   # form name -> tube type id; each demo form has its own tube, which is how results are found later
foreach ($f in $data.lab.forms) {
    $rows = @($f.rows | ForEach-Object {
        $row = @{ id = $_.id; kind = $_.kind; name = $_.name; decimals = 0; options = @(); normalPositive = $false; ranges = @() }
        foreach ($p in $_.PSObject.Properties) { $row[$p.Name] = $p.Value }
        $row
    })
    $links = @($f.services | ForEach-Object {
        $link = @{ serviceId = $serviceIds[$_.code] }
        if ($_.PSObject.Properties['rowIds']) { $link.rowIds = @($_.rowIds) }
        $link
    })
    Invoke-Api $lab POST '/api/v1/lab/templates' @{
        name = $f.name; sectionId = $sectionIds[$f.section]; tubeTypeId = $tubeIds[$f.tube]
        services = $links; rows = $rows; active = $true
    } | Out-Null
    $formTube[$f.name] = $tubeIds[$f.tube]
}
Say "$(@($data.lab.forms).Count) forms"

# --- 6. Patients, visits, payments, lab work ---------------------------------------------------------------

Step 'Patients, visits, payments, lab work'
$reception = $users['reception']; $cashier = $users['cashier']; $nurse = $users['nurse']
Invoke-Api $cashier POST '/api/v1/cashier/shifts' @{ openingCash = 500000 } | Out-Null

foreach ($p in $data.patients) {
    $patient = Invoke-Api $reception POST '/api/v1/patients' @{
        lastName = $p.lastName; firstName = $p.firstName; patronymic = $p.patronymic; gender = $p.gender
        birthDate = $p.birthDate; phone = $p.phone; address = $p.address; confirmedNotDuplicate = $true
    }
    if (-not $p.PSObject.Properties['visit']) { continue }
    $v = $p.visit
    $order = @{
        patientId = $patient.id
        services = @($v.services | ForEach-Object {
            $item = @{ serviceId = $serviceIds[$_.code] }
            if ($_.PSObject.Properties['doctor']) { $item.doctorId = $staffIds[$_.doctor] }
            $item
        })
    }
    if ($v.PSObject.Properties['discount']) { $order.discountTypeId = $discountIds[$v.discount] }
    if ($v.PSObject.Properties['agent']) { $order.agentId = $agentIds[$v.agent] }
    $visit = Invoke-Api $reception POST '/api/v1/visits' $order
    if (-not $v.pay) { Say "$($p.lastName): visit waits at the cashier"; continue }

    $amount = [long]0
    foreach ($i in $visit.items) { $amount += [long]$i.amount }
    Invoke-Api $cashier POST '/api/v1/cashier/payments' @{ visitId = $visit.id; itemIds = @($visit.items | ForEach-Object { $_.id }); method = 'CASH'; amount = $amount } | Out-Null
    Say "$($p.lastName): paid $amount UZS"

    if (-not $v.PSObject.Properties['lab']) { continue }
    $tubes = @((@(Invoke-Api $nurse GET '/api/v1/lab/collection') | Where-Object { $_.visitId -eq $visit.id }).tubes)
    foreach ($entry in $v.lab.PSObject.Properties) {
        $tube = $tubes | Where-Object { $_.tubeTypeId -eq $formTube[$entry.Name] } | Select-Object -First 1
        if (-not $tube) { throw "No lab work for form '$($entry.Name)' on $($p.lastName)'s visit" }
        $ids = @($tube.resultIds)
        Invoke-Api $nurse POST '/api/v1/lab/collection' @{ resultIds = $ids } | Out-Null
        if ($entry.Value.status -eq 'COLLECTED') { continue }
        foreach ($id in $ids) {
            $result = Invoke-Api $lab GET "/api/v1/lab/results/$id"
            $saved = Invoke-Api $lab PUT "/api/v1/lab/results/$id" @{ state = 'NONE'; values = $entry.Value.values; version = $result.version }
            if ($entry.Value.status -eq 'READY') {
                Invoke-Api $lab POST "/api/v1/lab/results/$id/ready" @{ version = $saved.version } | Out-Null
            }
        }
    }
}

# A fresh install has never been backed up, and the home page would greet the demo with that warning.
try { Invoke-Api $admin POST '/api/v1/backups/run' | Out-Null; Say 'first backup made' }
catch { Write-Host "    first backup skipped: $($_.Exception.Message)" -ForegroundColor Yellow }

Step 'Demo clinic is ready'
