# 僅修復 2026-12-05 本機已知 V11 checksum 不一致；不使用於正式 VPS。
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Push-Location -LiteralPath $root
$previousEncoding = $OutputEncoding
$OutputEncoding = [System.Text.UTF8Encoding]::new($false)
try {
    $migration = Get-Content -LiteralPath 'backend/src/main/resources/db/migration/V11__pending_equipment_reports.sql' -Raw -Encoding utf8
    # Flyway SQL checksum：逐行 UTF-8 CRC32，忽略行尾與 BOM；不可接受其他版本的 V11。
    $crc = [uint32]::MaxValue
    $poly = [uint32]3988292384
    foreach ($line in ($migration.TrimStart([char]0xFEFF) -split '\r\n|\n|\r')) {
        foreach ($byte in [Text.Encoding]::UTF8.GetBytes($line)) {
            $crc = $crc -bxor [uint32]$byte
            for ($i = 0; $i -lt 8; $i++) {
                if ($crc -band 1) { $crc = ($crc -shr 1) -bxor $poly }
                else { $crc = $crc -shr 1 }
            }
        }
    }
    $checksum = [BitConverter]::ToInt32([BitConverter]::GetBytes([uint32]($crc -bxor [uint32]::MaxValue)), 0)
    if ($checksum -ne -1932596972) { throw "V11 檔案 checksum 不符已查證版本：$checksum，停止修復。" }
    $template = Get-Content -LiteralPath 'scripts/repair-v11-checksum.sql' -Raw -Encoding utf8
    if (-not $template.Contains('-- @CANONICAL_V11@')) { throw '修復 SQL 缺少 canonical V11 標記。' }
    $sql = $template.Replace('-- @CANONICAL_V11@', $migration)

    & docker compose -f compose.yaml stop backend
    if ($LASTEXITCODE -ne 0) { throw '無法停止本機 backend。' }
    & docker compose -f compose.yaml up -d --wait db
    if ($LASTEXITCODE -ne 0) { throw '本機資料庫未就緒。' }

    $backupDir = Join-Path $root 'data/repair-backups'
    New-Item -ItemType Directory -Path $backupDir -Force | Out-Null
    $tag = [Guid]::NewGuid().ToString('N')
    $remoteBackup = "/tmp/smartline-v11-$tag.dump"
    $backup = Join-Path $backupDir "before-v11-repair-$tag.dump"
    # 在 DB 容器內產生自訂格式備份，避免 Windows PowerShell binary pipeline 損毀。
    & docker compose -f compose.yaml exec -T db sh -ec 'pg_dump -Fc -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f "$1"; pg_restore --list "$1" >/dev/null' sh $remoteBackup
    if ($LASTEXITCODE -ne 0) { throw '資料庫備份失敗，尚未修正 checksum。' }
    & docker compose -f compose.yaml cp "db:${remoteBackup}" $backup
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $backup) -or (Get-Item -LiteralPath $backup).Length -eq 0) {
        throw '無法保留本機備份，停止修復。'
    }
    Write-Host "資料庫備份：$backup"
    & docker compose -f compose.yaml exec -T db rm -f $remoteBackup
    if ($LASTEXITCODE -ne 0) { throw '無法清理本次暫存備份，停止修復。' }
    $sql | & docker compose -f compose.yaml exec -T db sh -ec 'psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
    if ($LASTEXITCODE -ne 0) { throw '結構或歷史檢查未通過，交易已回滾；backend 保持停止，請保留輸出及備份。' }
    Write-Host 'V11 修復完成。請重新建置 backend，由 Flyway 正常驗證全部 migrations。'
}
finally {
    $OutputEncoding = $previousEncoding
    Pop-Location
}
