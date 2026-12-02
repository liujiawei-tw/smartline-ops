Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$envPath = Join-Path $root '.env'
if (Test-Path -LiteralPath $envPath) {
    throw '.env 已存在；為保護現有 secrets，初始化程式不會覆寫。'
}

function New-LocalSecret {
    $bytes = New-Object byte[] 32
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $rng.GetBytes($bytes)
        return [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
    }
    finally {
        $rng.Dispose()
        [Array]::Clear($bytes, 0, $bytes.Length)
    }
}

$values = [ordered]@{
    POSTGRES_DB = 'smartline_ops'
    POSTGRES_USER = 'smartline_ops'
    DB_PASSWORD = New-LocalSecret
    GEMINI_API_KEY = ''
    INDUSTRIAL_SHARED_SECRET = New-LocalSecret
    MCP_INTERNAL_SECRET = New-LocalSecret
    APP_SESSION_SECRET = New-LocalSecret
    INITIAL_ADMIN_PASSWORD = New-LocalSecret
    INITIAL_ENGINEER_PASSWORD = New-LocalSecret
    INITIAL_VIEWER_PASSWORD = New-LocalSecret
    FUXA_ADMIN_PASSWORD = New-LocalSecret
    FUXA_SECRET_CODE = New-LocalSecret
    WEB_HOST_PORT = '18080'
    SPRING_PROFILES_ACTIVE = 'dev'
}

$content = ($values.GetEnumerator() | ForEach-Object { '{0}={1}' -f $_.Key, $_.Value }) -join "`n"
[System.IO.File]::WriteAllText($envPath, $content + "`n", [System.Text.UTF8Encoding]::new($false))
Write-Output '已建立本機 .env 並產生隨機服務密碼；Gemini API key 尚未設定。'
