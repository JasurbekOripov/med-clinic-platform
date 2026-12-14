# Minimal JSON client for the installer CI checks (Windows PowerShell 5.1), talking to the apps like the browser does:
# cookies are kept by hand (.NET Framework's CookieContainer never sends a Secure cookie over http://localhost, which
# browsers do), and the XSRF-TOKEN cookie goes back as the X-XSRF-TOKEN header. No proxy: everything is on this computer.
# Test code only; plain ASCII on purpose.

function New-ApiSession([string] $base) { @{ Base = $base.TrimEnd('/'); Cookies = @{} } }

function Invoke-Api {
    param([Parameter(Mandatory)] $Session, [Parameter(Mandatory)] [string] $Method, [Parameter(Mandatory)] [string] $Path, $Body = $null)
    if (-not $Session.Cookies.ContainsKey('XSRF-TOKEN') -and $Path -ne '/api/v1/auth/csrf') {
        [void](Invoke-Api -Session $Session -Method GET -Path '/api/v1/auth/csrf')
    }
    $request = [Net.HttpWebRequest]::Create($Session.Base + $Path)
    $request.Method = $Method
    $request.Proxy = $null
    $request.AllowAutoRedirect = $false
    $request.Timeout = 60000
    $request.Accept = 'application/json'
    if ($Session.Cookies.Count) {
        $request.Headers['Cookie'] = (@($Session.Cookies.GetEnumerator() | ForEach-Object { "$($_.Key)=$($_.Value)" }) -join '; ')
    }
    if ($Session.Cookies.ContainsKey('XSRF-TOKEN')) { $request.Headers['X-XSRF-TOKEN'] = $Session.Cookies['XSRF-TOKEN'] }
    if ($null -ne $Body) {
        $bytes = [Text.Encoding]::UTF8.GetBytes((ConvertTo-Json $Body -Depth 10 -Compress))
        $request.ContentType = 'application/json'
        $request.ContentLength = $bytes.Length
        $stream = $request.GetRequestStream()
        try { $stream.Write($bytes, 0, $bytes.Length) } finally { $stream.Close() }
    } elseif ($Method -ne 'GET') {
        $request.ContentLength = 0
    }
    try { $response = $request.GetResponse() }
    catch [Net.WebException] { $response = $_.Exception.Response; if (-not $response) { throw } }
    try {
        $setCookies = $response.Headers.GetValues('Set-Cookie')
        foreach ($h in @($setCookies)) {
            if ($h -and $h -match '^\s*([^=;\s]+)=([^;]*)') {
                if ($Matches[2] -and $h -notmatch 'Max-Age=0') { $Session.Cookies[$Matches[1]] = $Matches[2] } else { $Session.Cookies.Remove($Matches[1]) }
            }
        }
        $reader = New-Object IO.StreamReader($response.GetResponseStream(), [Text.Encoding]::UTF8)
        $text = $reader.ReadToEnd()
        $json = $null
        if ($text -and $response.ContentType -like '*json*') { $json = ConvertFrom-Json $text }
        return @{ Status = [int]$response.StatusCode; Json = $json }
    } finally { $response.Close() }
}

# Fails the step with the status and the error code (never the request body: it may hold a password).
function Assert-Status($result, [int[]] $expected, [string] $what) {
    if ($expected -notcontains $result.Status) {
        $code = if ($result.Json -and $result.Json.code) { $result.Json.code } else { '' }
        throw "$what`: HTTP $($result.Status) $code (expected $($expected -join '/'))"
    }
    Write-Host "$what`: HTTP $($result.Status)"
}
