param()

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Net.Http
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$project = 'story-security-' + [Guid]::NewGuid().ToString('N').Substring(0, 12)
$composeArgs = @('--project-name', $project, '--file', (Join-Path $PSScriptRoot 'compose.yaml'))
$handler = [System.Net.Http.HttpClientHandler]::new()
$handler.UseCookies = $false
$client = [System.Net.Http.HttpClient]::new($handler)
$client.Timeout = [TimeSpan]::FromSeconds(10)
$script:checks = 0

function Invoke-Compose {
    param([string[]]$Arguments)
    & docker compose @composeArgs @Arguments
    if ($LASTEXITCODE -ne 0) { throw "docker compose failed: $($Arguments -join ' ')" }
}

function Send-Request {
    param([string]$Method, [string]$Url, $Body = $null, [string]$Token = '', [string]$Cookie = '')
    $request = [System.Net.Http.HttpRequestMessage]::new([System.Net.Http.HttpMethod]::new($Method), $Url)
    if ($Token) { [void]$request.Headers.TryAddWithoutValidation('Authorization', "Bearer $Token") }
    if ($Cookie) { [void]$request.Headers.TryAddWithoutValidation('Cookie', "refreshToken=$Cookie") }
    if ($null -ne $Body) {
        $request.Content = [System.Net.Http.StringContent]::new(($Body | ConvertTo-Json -Compress), [Text.Encoding]::UTF8, 'application/json')
    }
    try {
        $response = $client.SendAsync($request).GetAwaiter().GetResult()
        try {
            $content = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
            $json = if ($content) { $content | ConvertFrom-Json } else { $null }
            $setCookie = if ($response.Headers.Contains('Set-Cookie')) { $response.Headers.GetValues('Set-Cookie') -join '; ' } else { '' }
            return [PSCustomObject]@{ Status = [int]$response.StatusCode; Json = $json; SetCookie = $setCookie }
        } finally { $response.Dispose() }
    } finally { $request.Dispose() }
}

function Assert-Status {
    param($Response, [int]$Expected, [string]$Label)
    if ($Response.Status -ne $Expected) { throw "$Label expected HTTP $Expected, received $($Response.Status)" }
    $script:checks++
    Write-Host "PASS $Label (HTTP $Expected)"
}

function Get-ServiceUrl {
    param([string]$Service, [int]$Port)
    $address = & docker compose @composeArgs port $Service $Port
    if ($LASTEXITCODE -ne 0) { throw "Cannot find test port for $Service" }
    return "http://$($address.Trim())/api/v1"
}

function Wait-Service {
    param([string]$Url)
    $deadline = [DateTime]::UtcNow.AddSeconds(120)
    while ([DateTime]::UtcNow -lt $deadline) {
        try { if ((Send-Request GET $Url).Status -eq 401) { return } } catch { }
        Start-Sleep -Seconds 2
    }
    throw "Test service did not become ready: $Url"
}

function Invoke-TestSql {
    param([string]$Sql)
    & docker compose @composeArgs exec -T postgresql psql -U security_test -d security_test -v ON_ERROR_STOP=1 -c $Sql | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Test database update failed' }
}

try {
    foreach ($module in 'story-auth', 'story-back', 'story-admin') {
        if (-not (Get-ChildItem (Join-Path $repoRoot "$module/target/*.jar") -ErrorAction SilentlyContinue)) {
            throw "Run Maven verify for $module first; its packaged JAR is missing."
        }
    }
    Write-Host "Starting isolated project $project"
    Invoke-Compose -Arguments @('up', '-d', '--build', 'back')
    $back = Get-ServiceUrl back 8000
    Wait-Service "$back/account/data"
    # Start auth and admin after back has initialized the shared, disposable schema.
    Invoke-Compose -Arguments @('up', '-d', '--build', '--no-deps', 'auth', 'admin')
    $auth = (Get-ServiceUrl auth 8001) + '/auth'
    $admin = (Get-ServiceUrl admin 8002) + '/admin'
    Wait-Service "$auth/me"
    Wait-Service "$admin/applications"

    $signup = @{ email = 'security-smoke@example.com'; password = 'Password123!'; first_name = 'Security'; last_name = 'Smoke'; birth_date = '2000-01-01'; consent = $true; parent_consent = $false }
    $result = Send-Request POST "$auth/signup" $signup
    Assert-Status $result 200 'signup'
    if (-not $result.Json.access_token -or $result.SetCookie -notmatch 'HttpOnly' -or $result.SetCookie -notmatch 'Path=/api/v1/auth/refresh' -or $result.SetCookie -notmatch 'SameSite=Lax') {
        throw 'Signup token/cookie contract changed'
    }

    Invoke-TestSql "INSERT INTO contests (id, description, end_age, name, start_age) VALUES (9001, 'Security test contest', 99, 'Security smoke contest', 0)"
    Invoke-TestSql "INSERT INTO applications (id, city, description, is_curator, is_team, name, contest_id, user_id) VALUES (9001, 'Test city', 'Security test application', false, false, 'Security smoke application', 9001, (SELECT id FROM users WHERE email = 'security-smoke@example.com'))"
    Invoke-TestSql "INSERT INTO works (id, broken, file_name, file_size, is_rated, name, application_id) VALUES (9001, false, 'security-smoke.png', 1, false, 'Security smoke work', 9001)"

    $login = @{ email = $signup.email; password = $signup.password }
    $result = Send-Request POST "$auth/login" $login
    Assert-Status $result 200 'login'
    $access = $result.Json.access_token
    if ($result.SetCookie -notmatch 'refreshToken=([^;]+)') { throw 'Missing refresh cookie' }
    $refresh = $Matches[1]
    $reset = @{ current_password = $signup.password; new_password = 'NewPassword123!' }

    Assert-Status (Send-Request GET "$back/account/data" -Token $access) 200 'account/access'
    Assert-Status (Send-Request GET "$back/account/data" -Token $refresh) 401 'account/refresh rejected'
    Assert-Status (Send-Request GET "$back/account/data") 401 'account/no token'
    Assert-Status (Send-Request GET "$auth/me" -Token $access) 200 'me/access'
    Assert-Status (Send-Request GET "$auth/me" -Token $refresh) 401 'me/refresh rejected'
    Assert-Status (Send-Request GET "$auth/me") 401 'me/no token'
    Assert-Status (Send-Request PUT "$auth/reset" $reset -Token $refresh) 401 'reset/refresh rejected'
    Assert-Status (Send-Request PUT "$auth/reset" $reset) 401 'reset/no token'
    Assert-Status (Send-Request PUT "$auth/reset" @{ current_password = 'wrong'; new_password = 'NewPassword123!' } -Token $access) 400 'reset/wrong password'
    $renewed = Send-Request POST "$auth/refresh" -Cookie $refresh
    Assert-Status $renewed 200 'refresh/refresh cookie'
    Assert-Status (Send-Request GET "$back/account/data" -Token $renewed.Json.access_token) 200 'backend accepts refreshed token'
    Assert-Status (Send-Request POST "$auth/refresh" -Cookie $access) 401 'refresh/access cookie rejected'
    Assert-Status (Send-Request POST "$auth/refresh") 401 'refresh/no cookie'

    Assert-Status (Send-Request PATCH "$admin/applications/9001/status" @{ status = 'ACCEPTED' } -Token $access) 403 'participant/admin service denied'

    Invoke-TestSql "UPDATE users SET role = 'ADMIN' WHERE email = 'security-smoke@example.com'; DELETE FROM user_roles WHERE user_id = (SELECT id FROM users WHERE email = 'security-smoke@example.com'); INSERT INTO user_roles (user_id, role_name) SELECT id, 'ADMIN' FROM users WHERE email = 'security-smoke@example.com'"
    Assert-Status (Send-Request PATCH "$admin/applications/9001/status" @{ status = 'ACCEPTED' } -Token $access) 200 'admin updates application status'
    Assert-Status (Send-Request PUT "$admin/works/9001/rating" @{ rate = 84 } -Token $access) 200 'admin rates work'

    Invoke-TestSql 'CREATE OR REPLACE FUNCTION security_delay_application_update() RETURNS trigger AS $$ BEGIN PERFORM pg_sleep(0.75); RETURN NEW; END $$ LANGUAGE plpgsql'
    Invoke-TestSql 'CREATE TRIGGER security_delay_application_update BEFORE UPDATE ON applications FOR EACH ROW EXECUTE FUNCTION security_delay_application_update()'
    $concurrentBody = @{ status = 'ACCEPTED' } | ConvertTo-Json -Compress
    $patchMethod = [System.Net.Http.HttpMethod]::new('PATCH')
    $requestA = [System.Net.Http.HttpRequestMessage]::new($patchMethod, "$admin/applications/9001/status")
    $requestB = [System.Net.Http.HttpRequestMessage]::new($patchMethod, "$admin/applications/9001/status")
    foreach ($request in @($requestA, $requestB)) {
        [void]$request.Headers.TryAddWithoutValidation('Authorization', "Bearer $access")
        $request.Content = [System.Net.Http.StringContent]::new($concurrentBody, [Text.Encoding]::UTF8, 'application/json')
    }
    try {
        $taskA = $client.SendAsync($requestA)
        $taskB = $client.SendAsync($requestB)
        $responseA = $taskA.GetAwaiter().GetResult()
        $responseB = $taskB.GetAwaiter().GetResult()
        try {
            $concurrentStatuses = @([int]$responseA.StatusCode, [int]$responseB.StatusCode) | Sort-Object
            if (($concurrentStatuses -join ',') -ne '200,409') {
                throw "Concurrent moderation expected HTTP 200 and 409, received $($concurrentStatuses -join ', ')"
            }
            $script:checks++
            Write-Host 'PASS concurrent application moderation (HTTP 200/409)'
        } finally {
            $responseA.Dispose()
            $responseB.Dispose()
        }
    } finally {
        $requestA.Dispose()
        $requestB.Dispose()
        Invoke-TestSql 'DROP TRIGGER security_delay_application_update ON applications'
        Invoke-TestSql 'DROP FUNCTION security_delay_application_update()'
    }

    Invoke-Compose -Arguments @('restart', 'admin')
    $admin = (Get-ServiceUrl admin 8002) + '/admin'
    Wait-Service "$admin/applications"
    $persistedApplication = Send-Request GET "$admin/applications/9001" -Token $access
    Assert-Status $persistedApplication 200 'application decision survives admin restart'
    if ($persistedApplication.Json.status -ne 'ACCEPTED') { throw 'Application status was not persisted' }
    $persistedWork = Send-Request GET "$admin/works/9001" -Token $access
    Assert-Status $persistedWork 200 'work rating survives admin restart'
    if ($persistedWork.Json.rate -ne 84 -or -not $persistedWork.Json.isRated -or $persistedWork.Json.fileName -ne 'security-smoke.png') {
        throw 'Work rating persistence changed file metadata'
    }

    $me = Send-Request GET "$auth/me" -Token $access
    Assert-Status $me 200 'me after promotion'
    if ($me.Json.role -ne 'ADMIN') { throw 'Auth returned stale role after promotion' }
    $renewedAdmin = Send-Request POST "$auth/refresh" -Cookie $refresh
    Assert-Status $renewedAdmin 200 'refresh after promotion'
    Invoke-TestSql "UPDATE users SET role = 'PARTICIPANT' WHERE email = 'security-smoke@example.com'; DELETE FROM user_roles WHERE user_id = (SELECT id FROM users WHERE email = 'security-smoke@example.com'); INSERT INTO user_roles (user_id, role_name) SELECT id, 'PARTICIPANT' FROM users WHERE email = 'security-smoke@example.com'"
    Assert-Status (Send-Request PATCH "$admin/applications/9001/status" @{ status = 'PENDING' } -Token $renewedAdmin.Json.access_token) 403 'admin service rejects stale role'
    $me = Send-Request GET "$auth/me" -Token $renewedAdmin.Json.access_token
    Assert-Status $me 200 'me after demotion'
    if ($me.Json.role -ne 'PARTICIPANT') { throw 'Auth returned stale role after demotion' }

    try {
        Invoke-TestSql "UPDATE users SET banned = true WHERE email = 'security-smoke@example.com'"
        Assert-Status (Send-Request GET "$back/account/data" -Token $access) 401 'banned/account'
        Assert-Status (Send-Request GET "$auth/me" -Token $access) 401 'banned/me'
        Assert-Status (Send-Request PATCH "$admin/applications/9001/status" @{ status = 'PENDING' } -Token $access) 401 'banned/admin service'
        Assert-Status (Send-Request PUT "$auth/reset" $reset -Token $access) 401 'banned/reset'
        Assert-Status (Send-Request POST "$auth/refresh" -Cookie $refresh) 401 'banned/refresh'
        Assert-Status (Send-Request POST "$auth/login" $login) 401 'banned/login'
    } finally {
        Invoke-TestSql "UPDATE users SET banned = false, role = 'PARTICIPANT' WHERE email = 'security-smoke@example.com'"
    }
    Assert-Status (Send-Request GET "$back/account/data" -Token $access) 200 'unbanned/account'
    Assert-Status (Send-Request POST "$auth/login" $login) 200 'unbanned/login'
    Assert-Status (Send-Request PUT "$auth/reset" $reset -Token $access) 200 'reset/correct password'
    Assert-Status (Send-Request POST "$auth/login" $login) 401 'old password rejected'
    Assert-Status (Send-Request POST "$auth/login" @{ email = $signup.email; password = $reset.new_password }) 200 'new password accepted'
    Assert-Status (Send-Request PUT "$auth/reset" @{ current_password = $reset.new_password; new_password = $signup.password } -Token $access) 200 'restore test password'
    $logout = Send-Request POST "$auth/logout"
    Assert-Status $logout 200 'logout'
    if ($logout.SetCookie -notmatch 'Max-Age=0') { throw 'Logout did not clear the refresh cookie' }
    Write-Host "SUCCESS: $script:checks HTTP checks passed against two services and isolated PostgreSQL."
} catch {
    & docker compose @composeArgs logs --tail 80
    throw
} finally {
    $client.Dispose()
    # This random test project has only tmpfs data. Never target Story-Data or remove volumes.
    & docker compose @composeArgs down
    if ($LASTEXITCODE -ne 0) { Write-Warning "Could not clean up test project $project" }
}
