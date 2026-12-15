# Shared by add-services.ps1 and add-lab-forms.ps1 (dot-sourced): a small client for the Clinic Server's public HTTP
# API, used exactly as the browser uses it (cookie session, CSRF header, JSON in UTF-8). Expects $ClinicUrl to be set.
#
# Plain ASCII on purpose (Windows PowerShell 5.1 reads scripts without a BOM in the ANSI code page).

# Windows PowerShell 5.1 serialises arrays as {"value":[..],"Count":n} unless this type data is removed,
# and may not offer TLS 1.2 by default.
if ($PSVersionTable.PSVersion.Major -lt 6) {
    Remove-TypeData System.Array -ErrorAction SilentlyContinue
    [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
}
# The progress bar of Invoke-WebRequest makes 5.1 very slow and adds nothing here.
$ProgressPreference = 'SilentlyContinue'

function Say($text) { Write-Host "    $text" }
function Step($text) { Write-Host ''; Write-Host "==> $text" -ForegroundColor Cyan }

# Same cleaning as the server (trim, single spaces) plus case folding, for "already exists" checks only.
function Key([string]$name) { ($name -replace '\s+', ' ').Trim().ToLowerInvariant() }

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
        $request.Body = [Text.Encoding]::UTF8.GetBytes(($body | ConvertTo-Json -Depth 20 -Compress))
        $request.ContentType = 'application/json; charset=utf-8'
    }
    try {
        $response = Invoke-WebRequest @request
    } catch {
        $detail = if ($_.ErrorDetails) { $_.ErrorDetails.Message } else { '' }
        throw "$method $path failed: $($_.Exception.Message) $detail"
    }
    # Decoded as UTF-8 here: 5.1 guesses ISO-8859-1 when the reply names no charset, which breaks Cyrillic
    # names and with them the "already exists" checks.
    $text = [Text.Encoding]::UTF8.GetString($response.RawContentStream.ToArray())
    if ([string]::IsNullOrWhiteSpace($text)) { return $null }
    $result = $text | ConvertFrom-Json
    $result
}

# Asks for the password (never echoed, never stored), signs in and checks that the account holds every permission in
# $needed (any one of a 'A|B' entry). Returns the signed-in user.
function Connect-Clinic([string]$login, [string[]]$needed) {
    Step "Clinic Server at $ClinicUrl"
    if (-not $login) { $login = Read-Host '    Admin login' }
    $secure = Read-Host '    Password' -AsSecureString
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try {
        $me = Invoke-Api POST '/api/v1/auth/login' @{ login = $login; password = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) }
    } catch {
        throw "Sign-in failed (wrong login or password, or the server is not reachable at $ClinicUrl). $($_.Exception.Message)"
    } finally {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
    }
    if ($me.mustChangePassword) { throw 'Sign in once in the browser and set a new password first, then run this again.' }
    foreach ($entry in $needed) {
        $any = $entry -split '\|'
        if (-not (@($me.permissions) | Where-Object { $any -contains $_ })) {
            throw "'$login' lacks the permission $entry. Sign in as the Admin."
        }
    }
    Say "signed in as $($me.fullName)"
    $me
}

function Disconnect-Clinic {
    try { Invoke-Api POST '/api/v1/auth/logout' | Out-Null } catch { }
}
