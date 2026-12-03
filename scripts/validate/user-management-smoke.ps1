param([string]$Username = 'admin', [Security.SecureString]$Password, [string]$BaseUrl = 'http://127.0.0.1:18080')
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$passed = 0
$lastLoginAttempt = [DateTime]::MinValue
function Call-Api($session, $method, $path, $payload = $null, [switch]$WithoutCsrf) {
    # 依真實登入限流間隔測試，不停用或繞過 Nginx 的登入保護。
    if ($path -eq '/api/auth/login') {
        $remaining = 7 - ([DateTime]::UtcNow - $script:lastLoginAttempt).TotalSeconds
        if ($remaining -gt 0) { Start-Sleep -Milliseconds ([int][Math]::Ceiling($remaining * 1000)) }
        $script:lastLoginAttempt = [DateTime]::UtcNow
    }
    $args = @{ Uri=($BaseUrl+$path); Method=$method; WebSession=$session; TimeoutSec=15; SkipHttpErrorCheck=$true }
    if ($method -ne 'GET' -and -not $WithoutCsrf) {
        $csrf = Invoke-RestMethod ($BaseUrl+'/api/auth/csrf') -WebSession $session
        $args.Headers = @{'X-CSRF-TOKEN'=$csrf.token}
    }
    if ($null -ne $payload) { $args.Body=ConvertTo-Json -InputObject $payload -Depth 5 -Compress; $args.ContentType='application/json; charset=utf-8' }
    $response = Invoke-WebRequest @args
    $body = if ($response.Content -and $response.Headers['Content-Type'] -match 'application/json') { $response.Content | ConvertFrom-Json } else { $null }
    return @{ Status=[int]$response.StatusCode; Body=$body }
}
function Check($condition, $label) {
    if (-not $condition) { throw ('FAIL: '+$label) }
    $script:passed++
    Write-Output ('PASS: '+$label)
}
function New-TestPassword {
    $alphabet='abcdefghijkmnopqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789'
    return -join (1..4 | ForEach-Object { $alphabet[[Security.Cryptography.RandomNumberGenerator]::GetInt32($alphabet.Length)] })
}
try {
    if (-not $Password) { $Password=Read-Host '請輸入管理員資料庫密碼' -AsSecureString }
    $pointer=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($Password)
    try { $adminPassword=[Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer) }
    $anonymous=New-Object Microsoft.PowerShell.Commands.WebRequestSession
    Check ((Call-Api $anonymous GET '/api/admin/users').Status -eq 401) '匿名不能查詢使用者'
    $admin=New-Object Microsoft.PowerShell.Commands.WebRequestSession
    $login=Call-Api $admin POST '/api/auth/login' @{username=$Username;password=$adminPassword}
    Check ($login.Status -eq 200 -and $login.Body.role -eq 'ADMIN') '既有管理員以資料庫密碼登入'
    $adminId=$login.Body.id
    $adminPassword=$null
    $testName='qa_account_'+[Guid]::NewGuid().ToString('N').Substring(0,10)
    $firstPassword=New-TestPassword
    $secondPassword=New-TestPassword
    $thirdPassword=New-TestPassword
    $inputUser=@{username=$testName;password=$firstPassword;role='OPERATOR'}
    $legacyViewer=@{username=('legacy_'+$testName);password=$firstPassword;role='VIEWER'}
    Check ((Call-Api $admin POST '/api/admin/users' $inputUser -WithoutCsrf).Status -eq 403) '建立使用者必須通過 CSRF'
    Check ((Call-Api $admin POST '/api/admin/users' $legacyViewer).Status -eq 400) '停用舊 VIEWER 角色建立'
    $created=Call-Api $admin POST '/api/admin/users' $inputUser
    Check ($created.Status -eq 201 -and $created.Body.role -eq 'OPERATOR') '管理員建立 OPERATOR 帳號'
    $account=$created.Body
    Check (-not ($account.PSObject.Properties.Name -contains 'password') -and -not ($account.PSObject.Properties.Name -contains 'passwordHash') -and -not ($account.PSObject.Properties.Name -contains 'password_hash')) '回應不包含明文密碼或雜湊'
    Check ((Call-Api $admin POST '/api/admin/users' $inputUser).Status -eq 409) '重複帳號回傳衝突'
    $listed=Call-Api $admin GET ('/api/admin/users?q='+$testName)
    Check ($listed.Status -eq 200 -and $listed.Body.totalElements -eq 1) '使用者清單搜尋與分頁'
    $qa=New-Object Microsoft.PowerShell.Commands.WebRequestSession
    Check ((Call-Api $qa POST '/api/auth/login' @{username=$testName;password=$firstPassword}).Status -eq 200) '新帳號可以登入'
    Check ((Call-Api $qa GET '/api/admin/users').Status -eq 403) 'OPERATOR 不能取得管理員清單'
    Check ((Call-Api $qa POST '/api/admin/users' $inputUser).Status -eq 403) 'OPERATOR 不能建立使用者'
    $reset=Call-Api $admin POST ('/api/admin/users/'+$account.id+'/password') @{version=$account.version;newPassword=$secondPassword}
    Check ($reset.Status -eq 200) '管理員重設指定帳號密碼'
    $account=$reset.Body
    Check ((Call-Api $qa GET '/api/auth/me').Status -eq 401) '密碼重設使舊登入失效'
    $qa=New-Object Microsoft.PowerShell.Commands.WebRequestSession
    Check ((Call-Api $qa POST '/api/auth/login' @{username=$testName;password=$firstPassword}).Status -eq 401) '舊密碼不能登入'
    Check ((Call-Api $qa POST '/api/auth/login' @{username=$testName;password=$secondPassword}).Status -eq 200) '重設後的新密碼可以登入'
    $changed=Call-Api $admin PATCH ('/api/admin/users/'+$account.id) @{version=$account.version;role='ENGINEER';enabled=$true}
    Check ($changed.Status -eq 200 -and $changed.Body.role -eq 'ENGINEER') '管理員可調整角色'
    $oldVersion=$account.version
    $account=$changed.Body
    Check ((Call-Api $qa GET '/api/auth/me').Status -eq 401) '角色變更使舊登入失效'
    Check ((Call-Api $admin PATCH ('/api/admin/users/'+$account.id) @{version=$oldVersion;role='ENGINEER';enabled=$true}).Status -eq 409) '過期版本不可覆蓋新資料'
    $qa=New-Object Microsoft.PowerShell.Commands.WebRequestSession
    Check ((Call-Api $qa POST '/api/auth/login' @{username=$testName;password=$secondPassword}).Body.role -eq 'ENGINEER') '重新登入取得資料庫最新角色'
    $disabled=Call-Api $admin PATCH ('/api/admin/users/'+$account.id) @{version=$account.version;role='ENGINEER';enabled=$false}
    Check ($disabled.Status -eq 200 -and -not $disabled.Body.enabled) '管理員可停用帳號'
    $account=$disabled.Body
    Check ((Call-Api $qa GET '/api/auth/me').Status -eq 401) '停用立即阻止舊登入繼續操作'
    $qa=New-Object Microsoft.PowerShell.Commands.WebRequestSession
    Check ((Call-Api $qa POST '/api/auth/login' @{username=$testName;password=$secondPassword}).Status -eq 401) '停用帳號不能重新登入'
    $enabled=Call-Api $admin PATCH ('/api/admin/users/'+$account.id) @{version=$account.version;role='ENGINEER';enabled=$true}
    Check ($enabled.Status -eq 200 -and $enabled.Body.enabled) '管理員可重新啟用帳號'
    $account=$enabled.Body
    $qa=New-Object Microsoft.PowerShell.Commands.WebRequestSession
    $null=Call-Api $qa POST '/api/auth/login' @{username=$testName;password=$secondPassword}
    Check ((Call-Api $qa POST '/api/auth/password' @{currentPassword=$secondPassword;newPassword=$thirdPassword}).Status -eq 204) '使用者可自行更改資料庫密碼'
    Check ((Call-Api $qa GET '/api/auth/me').Status -eq 401) '本人改密碼後也需重新登入'
    $qa=New-Object Microsoft.PowerShell.Commands.WebRequestSession
    Check ((Call-Api $qa POST '/api/auth/login' @{username=$testName;password=$thirdPassword}).Status -eq 200) '本人更改後的新密碼可登入'
    $all=Call-Api $admin GET ('/api/admin/users?q='+$Username)
    $current=@($all.Body.items | Where-Object id -eq $adminId)[0]
    Check ((Call-Api $admin PATCH ('/api/admin/users/'+$adminId) @{version=$current.version;role='ADMIN';enabled=$false}).Status -eq 409) '管理員不能停用自己'
    Check ((Call-Api $admin PATCH ('/api/admin/users/'+$adminId) @{version=$current.version;role='OPERATOR';enabled=$true}).Status -eq 409) '管理員不能降低自己的權限'
    $listed=Call-Api $admin GET ('/api/admin/users?q='+$testName)
    $account=$listed.Body.items[0]
    $final=Call-Api $admin PATCH ('/api/admin/users/'+$account.id) @{version=$account.version;role='ENGINEER';enabled=$false}
    Check ($final.Status -eq 200) '測試帳號保留稽核並停用'
    Write-Output ('完成 '+$passed+' 項實際 HTTP 檢查；測試帳號 '+$testName+' 已停用，未刪除資料。')
}
finally {
    # 測試中斷也只停用本輪新建帳號，保留異動紀錄與既有帳號。
    if (Get-Variable account -ErrorAction SilentlyContinue) {
        try {
            $latest=Call-Api $admin GET ('/api/admin/users?q='+$testName)
            $testAccount=$latest.Body.items[0]
            if ($testAccount.enabled) { $null=Call-Api $admin PATCH ('/api/admin/users/'+$testAccount.id) @{version=$testAccount.version;role=$testAccount.role;enabled=$false} }
        } catch { Write-Output '測試帳號狀態請於使用者管理確認；未刪除任何資料。' }
    }
    if (Get-Variable admin -ErrorAction SilentlyContinue) { try { $null=Call-Api $admin POST '/api/auth/logout' } catch { } }
    $adminPassword=$null; $firstPassword=$null; $secondPassword=$null; $thirdPassword=$null; $inputUser=$null
}
