param([string]$ComposeFile = 'compose.yaml')
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Push-Location -LiteralPath $root
$passwordPointer = [IntPtr]::Zero
$confirmationPointer = [IntPtr]::Zero
try {
    $backend = & docker compose -f $ComposeFile ps --status running -q backend
    if ($LASTEXITCODE -ne 0 -or -not $backend) { throw '請先啟動 backend 並完成資料庫 migration，再建立第一位管理員。' }

    $username = Read-Host '第一位管理員帳號（英數字開頭，可用點、底線及連字號，最多 80 字元）'
    if ($username -notmatch '^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$') { throw '帳號格式不正確。' }
    $password = Read-Host '管理員密碼（1–4 個字元）' -AsSecureString
    $confirmation = Read-Host '再次輸入管理員密碼' -AsSecureString
    $passwordPointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($password)
    $confirmationPointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($confirmation)
    $plainPassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($passwordPointer)
    $plainConfirmation = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($confirmationPointer)
    if (-not [string]::Equals($plainPassword, $plainConfirmation, [StringComparison]::Ordinal)) { throw '兩次密碼不一致，未建立帳號。' }
    $length = [regex]::Matches($plainPassword, '[\uD800-\uDBFF][\uDC00-\uDFFF]|[\s\S]').Count
    if ($length -lt 1 -or $length -gt 4) { throw '密碼必須為 1–4 個字元，未建立帳號。' }

    # 密碼不出現在命令列、ENV 或檔案；Base64 僅用來安全傳遞標準輸入中的換行與 Unicode。
    $encodedPassword = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($plainPassword))
    @($username, $encodedPassword) | & docker compose -f $ComposeFile exec -T backend java '-Dloader.main=com.smartlineops.bootstrap.InitialAdminCli' -cp /app/app.jar org.springframework.boot.loader.launch.PropertiesLauncher
    if ($LASTEXITCODE -ne 0) { throw '首次管理員建立未完成；請依上方訊息檢查，既有帳號不會被覆寫。' }
}
finally {
    if ($passwordPointer -ne [IntPtr]::Zero) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($passwordPointer) }
    if ($confirmationPointer -ne [IntPtr]::Zero) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($confirmationPointer) }
    if (Get-Variable password -ErrorAction SilentlyContinue) { $password.Dispose() }
    if (Get-Variable confirmation -ErrorAction SilentlyContinue) { $confirmation.Dispose() }
    $plainPassword=$null; $plainConfirmation=$null; $encodedPassword=$null
    Pop-Location
}
