# Adds a list of price-list groups and services (price-lists\*.json) to a running Clinic Server through its
# public HTTP API, signed in as the Admin: every change is checked and audited exactly as in the browser.
#
# - New services get price 0 and are INACTIVE, so nobody can order them before the Admin sets the price and
#   switches them on in "Narxlar". New services added later are added one by one in "Narxlar" as usual.
# - A group marked "lab": true becomes a lab section (Laboratoriya -> Bo'limlar; its price-list group has the same
#   name) and every test in it gets a lab form of the same name, linked to its service. The form has one text row
#   named after the test and no unit or norm: the program ships with no medical values, so the lab completes the
#   form in the form editor. Prices stay with the Admin in "Narxlar".
# - Safe to run again: a group, section, service or form that already exists (same name, case and spaces ignored;
#   a service within its group) is left untouched, whatever its price or state; a service that already has a form
#   gets no second one.
#
# Run on the server:   add-services.bat            (or: add-services.bat price-lists\other-list.json)
#
# Plain ASCII on purpose (Windows PowerShell 5.1 reads scripts without a BOM in the ANSI code page);
# all names live in the JSON file (UTF-8).
param(
    [string]$File = (Join-Path $PSScriptRoot 'price-lists\lab-services.json'),
    [string]$ClinicUrl = 'https://localhost',
    [string]$Login
)
$ErrorActionPreference = 'Stop'
# The progress bar of Invoke-WebRequest makes 5.1 very slow and adds nothing here.
$ProgressPreference = 'SilentlyContinue'
Set-StrictMode -Version 2

# Windows PowerShell 5.1 serialises arrays as {"value":[..],"Count":n} unless this type data is removed,
# and may not offer TLS 1.2 by default.
if ($PSVersionTable.PSVersion.Major -lt 6) {
    Remove-TypeData System.Array -ErrorAction SilentlyContinue
    [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
}

function Say($text) { Write-Host "    $text" }
function Step($text) { Write-Host ''; Write-Host "==> $text" -ForegroundColor Cyan }

# --- input ------------------------------------------------------------------------------------------------

if (-not (Test-Path -LiteralPath $File)) { throw "File not found: $File" }
$data = Get-Content -Raw -Encoding UTF8 -LiteralPath $File | ConvertFrom-Json

# Same cleaning as the server (trim, single spaces) plus case folding, for "already exists" checks only.
function Key([string]$name) { ($name -replace '\s+', ' ').Trim().ToLowerInvariant() }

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

# --- HTTP client: cookie session + CSRF token, JSON in UTF-8 ---------------------------------------------

$session = New-Object Microsoft.PowerShell.Commands.WebRequestSession

# Cookie-to-header CSRF, as the browser does. The server replaces the cookie on login, so read it every time.
function Get-CsrfToken {
    $find = { $session.Cookies.GetCookies([Uri]$ClinicUrl) | Where-Object { $_.Name -eq 'XSRF-TOKEN' } | Select-Object -First 1 }
    $cookie = & $find
    if (-not $cookie) {
        Invoke-WebRequest -Uri "$ClinicUrl/api/v1/auth/csrf" -WebSession $session -UseBasicParsing | Out-Null
        $cookie = & $find
    }
    if (-not $cookie) { throw "$ClinicUrl did not set a CSRF cookie" }
    $cookie.Value
}

function Invoke-Api([string]$method, [string]$path, $body = $null) {
    $headers = @{}
    if ($method -ne 'GET') { $headers['X-XSRF-TOKEN'] = Get-CsrfToken }
    $request = @{ Uri = "$ClinicUrl$path"; Method = $method; WebSession = $session; Headers = $headers; UseBasicParsing = $true }
    if ($null -ne $body) {
        # Bytes, not a string: 5.1 would send a string body in ISO-8859-1 and break Cyrillic letters.
        $request.Body = [Text.Encoding]::UTF8.GetBytes(($body | ConvertTo-Json -Depth 10 -Compress))
        $request.ContentType = 'application/json; charset=utf-8'
    }
    try {
        $response = Invoke-WebRequest @request
    } catch {
        $detail = if ($_.ErrorDetails) { $_.ErrorDetails.Message } else { '' }
        throw "$method $path failed: $($_.Exception.Message) $detail"
    }
    # Decoded as UTF-8 here: 5.1 guesses ISO-8859-1 when the reply names no charset, which breaks Cyrillic
    # names and with them the "already exists" check.
    $text = [Text.Encoding]::UTF8.GetString($response.RawContentStream.ToArray())
    if ([string]::IsNullOrWhiteSpace($text)) { return $null }
    $result = $text | ConvertFrom-Json
    $result
}

# --- sign in ----------------------------------------------------------------------------------------------

Step "Clinic Server at $ClinicUrl"
if (-not $Login) { $Login = Read-Host '    Admin login' }
$secure = Read-Host '    Password' -AsSecureString
$password = [Runtime.InteropServices.Marshal]::PtrToStringBSTR([Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure))
try {
    $me = Invoke-Api POST '/api/v1/auth/login' @{ login = $Login; password = $password }
} catch {
    throw "Sign-in failed (wrong login or password, or the server is not reachable at $ClinicUrl). $($_.Exception.Message)"
} finally {
    $password = $null
}
if ($me.mustChangePassword) { throw "Sign in once in the browser and set a new password first, then run this again." }
if (@($me.permissions) -notcontains 'PRICE_LIST_MANAGE') {
    throw "'$Login' may not change the price list (permission PRICE_LIST_MANAGE). Sign in as the Admin."
}
$hasLab = @($data.groups | Where-Object { $_.PSObject.Properties['lab'] -and $_.lab }).Count -gt 0
if ($hasLab -and @($me.permissions) -notcontains 'LAB_TEMPLATES_MANAGE') {
    throw "'$Login' may not create lab forms (permission LAB_TEMPLATES_MANAGE). Sign in as the Admin."
}
Say "signed in as $($me.fullName)"

# --- add what is missing ----------------------------------------------------------------------------------

Step "Price list from $(Split-Path -Leaf $File)"
$groups = @(Invoke-Api GET '/api/v1/catalog/groups')
$services = @(Invoke-Api GET '/api/v1/catalog/services')
$nextOrder = 10
if ($groups.Count -gt 0) { $nextOrder = [int](@($groups | ForEach-Object { $_.sortOrder }) | Measure-Object -Maximum).Maximum + 10 }

$sections = @(); $forms = @()
if ($hasLab) {
    $sections = @(Invoke-Api GET '/api/v1/lab/sections')
    $forms = @(Invoke-Api GET '/api/v1/lab/templates')
}

$addedGroups = 0; $added = 0; $kept = 0; $addedSections = 0; $addedForms = 0; $keptForms = 0
foreach ($g in @($data.groups)) {
    $isLab = $g.PSObject.Properties['lab'] -and $g.lab
    $section = $null
    $group = $groups | Where-Object { (Key $_.name) -eq (Key $g.name) } | Select-Object -First 1
    if ($isLab) {
        $section = $sections | Where-Object { (Key $_.name) -eq (Key $g.name) } | Select-Object -First 1
        if ($section) {
            Say "lab section '$($g.name)': already there"
        } else {
            # The server gives the section its price-list group: the same-name group if there is one, else a new one.
            $section = Invoke-Api POST '/api/v1/lab/sections' @{ name = $g.name; active = $true }
            $addedSections++
            Say "lab section '$($g.name)': added"
        }
        if ($section.serviceGroupId) {
            $groups = @(Invoke-Api GET '/api/v1/catalog/groups')
            $group = $groups | Where-Object { $_.id -eq $section.serviceGroupId } | Select-Object -First 1
        }
    }
    if ($group) {
        if (-not $isLab) { Say "group '$($g.name)': already there" }
    } else {
        $group = Invoke-Api POST '/api/v1/catalog/groups' @{ name = $g.name; sortOrder = $nextOrder }
        $nextOrder += 10
        $addedGroups++
        Say "group '$($g.name)': added"
    }
    foreach ($name in @($g.services)) {
        $service = $services | Where-Object { $_.groupId -eq $group.id -and (Key $_.name) -eq (Key $name) } | Select-Object -First 1
        if ($service) {
            $kept++
        } else {
            $service = Invoke-Api POST '/api/v1/catalog/services' @{
                groupId = $group.id; code = $null; name = $name; price = 0
                perDoctor = $false; doctorPrices = @(); active = $false
            }
            $services += $service
            $added++
        }
        if (-not $isLab) { continue }
        $hasForm = $forms | Where-Object { (@($_.services) | Where-Object { $_.serviceId -eq $service.id }) -or (Key $_.name) -eq (Key $name) }
        if ($hasForm) { $keptForms++; continue }
        $form = Invoke-Api POST '/api/v1/lab/templates' @{
            name = $name; sectionId = $section.id; tubeTypeId = $null
            services = @(@{ serviceId = $service.id })
            rows = @(@{ id = [guid]::NewGuid().ToString(); kind = 'TEXT'; name = $name })
            columns = @(); active = $true
        }
        $forms += $form
        $addedForms++
    }
}

try { Invoke-Api POST '/api/v1/auth/logout' | Out-Null } catch { }

Step 'Done'
Say "$addedGroups new groups, $added new services (price 0, inactive), $kept already there and left as they were."
if ($hasLab) { Say "$addedSections new lab sections, $addedForms new lab forms, $keptForms tests already had a form." }
if ($added -gt 0) { Say 'Next: in "Narxlar" set each new service''s price and switch it on; only then can it be ordered.' }
if ($addedForms -gt 0) { Say 'Lab: in Laboratoriya -> Shakllar give each new form its indicators, units and norms.' }
