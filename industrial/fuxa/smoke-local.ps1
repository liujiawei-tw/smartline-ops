param(
    [switch]$SkipBuild,
    [switch]$KeepArtifactsOnFailure
)

$ErrorActionPreference = 'Stop'
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
$tempParent = [System.IO.Path]::GetFullPath([System.IO.Path]::GetTempPath())
$runId = [guid]::NewGuid().ToString('N')
$tempRoot = Join-Path $tempParent "smartline-ops-fuxa-smoke-$runId"
$containerName = "smartline-ops-fuxa-smoke-$runId"
$imageName = 'smartline-ops-industrial:smoke'
$baseUrl = 'http://127.0.0.1:1882'
$appDataPath = Join-Path $tempRoot 'appdata'
$dbPath = Join-Path $tempRoot 'db'
$logsPath = Join-Path $tempRoot 'logs'
$imagesPath = Join-Path $tempRoot 'images'
$envFilePath = Join-Path $tempRoot 'smoke.env'
$mockPath = Join-Path $tempRoot 'mock-backend.cjs'
$containerMockPath = '/tmp/smartline-ops-smoke-backend.cjs'

function Assert-Condition([bool]$condition, [string]$message) {
    if (-not $condition) { throw $message }
}

function Invoke-Http([string]$uri, [string]$method = 'GET', [hashtable]$headers = @{}, [string]$body = $null) {
    $request = @{ Uri = $uri; Method = $method; TimeoutSec = 5; SkipHttpErrorCheck = $true; UseBasicParsing = $true }
    if ($headers.Count -gt 0) { $request.Headers = $headers }
    if ($null -ne $body) { $request.ContentType = 'application/json'; $request.Body = $body }
    return Invoke-WebRequest @request
}

function Wait-ForFuxa {
    for ($attempt = 0; $attempt -lt 60; $attempt += 1) {
        try {
            $response = Invoke-Http "$baseUrl/api/version"
            if ($response.StatusCode -eq 200) { return }
        } catch { }
        Start-Sleep -Seconds 1
    }
    throw 'FUXA 60 秒內未就緒。'
}

function Wait-ForProjectImport {
    $markerPath = Join-Path $appDataPath '.smartline-project-initialized'
    for ($attempt = 0; $attempt -lt 60; $attempt += 1) {
        if (Test-Path -LiteralPath $markerPath) { return }
        Start-Sleep -Milliseconds 250
    }
    throw 'FUXA 首次原生專案初始化未完成。'
}

function Start-MockBackend {
    & docker cp $mockPath "${containerName}:$containerMockPath" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw '無法複製臨時 backend mock。' }
    & docker exec --detach $containerName node $containerMockPath | Out-Null
    if ($LASTEXITCODE -ne 0) { throw '無法啟動臨時 backend mock。' }
}

function Read-LatestSnapshot {
    $snapshotPath = Join-Path $appDataPath 'smoke-snapshots.jsonl'
    if (-not (Test-Path -LiteralPath $snapshotPath)) { return $null }
    $records = Get-Content -LiteralPath $snapshotPath | Where-Object { $_.Trim() }
    if (-not $records) { return $null }
    return ($records[-1] | ConvertFrom-Json)
}

function Wait-ForInitialSnapshot([string]$previousRunId = $null) {
    $snapshotPath = Join-Path $appDataPath 'smoke-snapshots.jsonl'
    for ($attempt = 0; $attempt -lt 60; $attempt += 1) {
        if (Test-Path -LiteralPath $snapshotPath) {
            $records = Get-Content -LiteralPath $snapshotPath | Where-Object { $_.Trim() }
            foreach ($record in @($records | Select-Object -Last 12)) {
                $entry = $record | ConvertFrom-Json
                if ($entry.kind -eq 'snapshot' -and $entry.runId -and $entry.runId -ne $previousRunId) { return $entry }
            }
        }
        Start-Sleep -Milliseconds 500
    }
    throw 'Node-RED 尚未註冊 run 並送出首筆完整 snapshot。'
}

function Wait-ForScenario([string[]]$codes) {
    for ($attempt = 0; $attempt -lt 20; $attempt += 1) {
        $snapshot = Read-LatestSnapshot
        $equipment = $snapshot.equipment | Where-Object { $_.equipmentCode -eq 'CV-001' }
        $actual = @($equipment.activeAlarms | ForEach-Object { $_.code } | Sort-Object)
        $expected = @($codes | Sort-Object)
        if ($actual.Count -eq $expected.Count -and ($actual -join ',') -eq ($expected -join ',')) { return $snapshot }
        Start-Sleep -Milliseconds 500
    }
    throw "未收到預期告警集合：$($codes -join ', ')。"
}

$adminPassword = [Convert]::ToHexString([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$jwtSecret = [Convert]::ToHexString([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(48))
$serviceSecret = [Convert]::ToHexString([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(48))

$mockSource = @'
const http = require('node:http');
const fs = require('node:fs');
const crypto = require('node:crypto');
const output = '/usr/src/app/FUXA/server/_appdata/smoke-snapshots.jsonl';
const expected = process.env.INDUSTRIAL_SHARED_SECRET || '';
function sameSecret(actual) {
  const left = Buffer.from(expected);
  const right = Buffer.from(actual || '');
  return left.length === right.length && left.length > 0 && crypto.timingSafeEqual(left, right);
}
http.createServer((request, response) => {
  let body = '';
  request.on('data', chunk => { body += chunk; });
  request.on('end', () => {
    if (!sameSecret(request.headers['x-industrial-secret'])) {
      response.writeHead(401); response.end(); return;
    }
    let payload;
    try { payload = body ? JSON.parse(body) : {}; } catch { response.writeHead(400); response.end(); return; }
    if (request.url === '/api/internal/industrial/runs') {
      fs.appendFileSync(output, JSON.stringify({ kind: 'run', ...payload }) + '\n');
      response.writeHead(200, { 'content-type': 'application/json' });
      response.end(JSON.stringify({ runId: payload.runId, accepted: true })); return;
    }
    if (request.url === '/api/internal/industrial/snapshots') {
      fs.appendFileSync(output, JSON.stringify({ kind: 'snapshot', ...payload }) + '\n');
      response.writeHead(200, { 'content-type': 'application/json' });
      response.end(JSON.stringify({ eventId: payload.eventId, accepted: true, duplicate: false })); return;
    }
    response.writeHead(404); response.end();
  });
}).listen(18080, '127.0.0.1');
'@

$completed = $false
try {
    Assert-Condition (-not (Test-Path -LiteralPath $tempRoot)) '臨時驗收目錄已存在，為避免覆寫而停止。'
    New-Item -ItemType Directory -Path $tempRoot, $appDataPath, $dbPath, $logsPath, $imagesPath | Out-Null
    [System.IO.File]::WriteAllText($mockPath, $mockSource, [System.Text.UTF8Encoding]::new($false))
    $environment = @(
        "FUXA_ADMIN_PASSWORD=$adminPassword",
        "FUXA_SECRET_CODE=$jwtSecret",
        "INDUSTRIAL_SHARED_SECRET=$serviceSecret",
        'INDUSTRIAL_BACKEND_URL=http://127.0.0.1:18080'
    ) -join "`n"
    [System.IO.File]::WriteAllText($envFilePath, $environment, [System.Text.UTF8Encoding]::new($false))

    if (-not $SkipBuild) {
        Push-Location $repoRoot
        try {
            & docker build --quiet --tag $imageName --file industrial/Dockerfile . | Out-Null
            if ($LASTEXITCODE -ne 0) { throw 'FUXA smoke image 建置失敗。' }
        } finally { Pop-Location }
    }

    & docker run --detach --name $containerName --publish '127.0.0.1:1882:1881' --env-file $envFilePath `
        --mount "type=bind,source=$appDataPath,target=/usr/src/app/FUXA/server/_appdata" `
        --mount "type=bind,source=$dbPath,target=/usr/src/app/FUXA/server/_db" `
        --mount "type=bind,source=$logsPath,target=/usr/src/app/FUXA/server/_logs" `
        --mount "type=bind,source=$imagesPath,target=/usr/src/app/FUXA/_images" $imageName | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'FUXA smoke container 啟動失敗。' }

    Wait-ForFuxa
    Assert-Condition (Test-Path -LiteralPath (Join-Path $appDataPath 'users.fuxap.db')) '首次啟動未建立 users.fuxap.db。'
    Assert-Condition (Test-Path -LiteralPath (Join-Path $appDataPath 'node-red\flows.json')) 'Node-RED flow 未安裝至持久化 userDir。'
    Wait-ForProjectImport

    $settings = Get-Content -LiteralPath (Join-Path $appDataPath 'mysettings.json') -Raw | ConvertFrom-Json
    Assert-Condition ($settings.secureEnabled -eq $true -and $settings.secureOnlyEditor -eq $false -and $settings.nodeRedEnabled -eq $true -and $settings.nodeRedAuthMode -eq 'secure' -and $settings.nodeRedUnsafeModules -eq $false) 'FUXA secure/Node-RED auth 設定不符。'
    Assert-Condition ($settings.secretCode -eq $jwtSecret) 'FUXA JWT secret 未從環境變數讀取。'

    $dbCheckCode = @'
const sqlite = require('sqlite3').verbose();
const bcrypt = require('bcryptjs');
const database = new sqlite.Database('/usr/src/app/FUXA/server/_appdata/users.fuxap.db', sqlite.OPEN_READONLY);
database.all("SELECT name FROM sqlite_master WHERE type='table'", (tablesError, tables) => {
    if (tablesError) throw tablesError;
    database.get("SELECT username, groups, password FROM users WHERE username='admin'", (userError, user) => {
        if (userError) throw userError;
        console.log(JSON.stringify({
            tables: tables.map((table) => table.name),
            admin: Boolean(user && user.username === 'admin' && user.groups === -1),
            passwordMatches: Boolean(user && bcrypt.compareSync(process.env.FUXA_ADMIN_PASSWORD, user.password))
        }));
        database.close();
    });
});
'@
    $dbResult = & docker exec $containerName node -e $dbCheckCode | ConvertFrom-Json
    Assert-Condition ($dbResult.tables -contains 'users' -and $dbResult.tables -contains 'roles' -and $dbResult.admin -and $dbResult.passwordMatches) '首次 FUXA users/roles schema 或 env 管理密碼驗證失敗。'

    $unauthProject = Invoke-Http "$baseUrl/api/project"
    $unauthProjectWrite = Invoke-Http "$baseUrl/api/project" 'POST' @{} '{}'
    $unauthEditor = Invoke-Http "$baseUrl/nodered/flows"
    Assert-Condition ($unauthProject.StatusCode -eq 200) '匿名 FUXA runtime 無法取得唯讀 HMI 專案資料。'
    Assert-Condition (-not [System.Text.RegularExpressions.Regex]::IsMatch($unauthProject.Content, '"[^"\\]*(?:password|secret|token|credential|private.?key|api.?key)[^"\\]*"\s*:', [System.Text.RegularExpressions.RegexOptions]::IgnoreCase)) '匿名 FUXA project response 含敏感欄位。'
    Assert-Condition ($unauthProjectWrite.StatusCode -in @(401, 403)) "未登入仍可寫入 FUXA project API（HTTP $($unauthProjectWrite.StatusCode)）。"
    Assert-Condition ($unauthEditor.StatusCode -eq 401) '未登入仍可讀取 Node-RED editor API。'

    $signinBody = @{ username = 'admin'; password = $adminPassword } | ConvertTo-Json -Compress
    $signin = Invoke-RestMethod -Uri "$baseUrl/api/signin" -Method Post -ContentType 'application/json' -Body $signinBody -TimeoutSec 10
    $token = $signin.data.token
    Assert-Condition ($signin.status -eq 'success' -and $token) 'FUXA 首次管理者登入失敗。'
    $authenticated = Invoke-RestMethod -Uri "$baseUrl/api/project" -Headers @{ 'x-access-token' = $token } -TimeoutSec 10
    $authenticatedViewCount = @($authenticated.hmi.views).Count
    $authenticatedTagCount = @($authenticated.server.tags.PSObject.Properties).Count
    Assert-Condition ($authenticatedViewCount -eq 1 -and $authenticatedTagCount -eq 73) "首次匯入的原生 HMI/Tags 數量不符（views=$authenticatedViewCount, tags=$authenticatedTagCount）。"

    $unauthorizedCommand = Invoke-Http "$baseUrl/dashboard/industrial/commands" 'POST' @{} '{"command":"SCENARIO","scenarioId":"S02"}'
    Assert-Condition ($unauthorizedCommand.StatusCode -eq 401) '缺少 service secret 仍可操作內部模擬控制 API。'

    $flowPath = Join-Path $appDataPath 'node-red\flows.json'
    $flowHashBefore = (Get-FileHash -LiteralPath $flowPath -Algorithm SHA256).Hash
    Start-MockBackend
    $initialSnapshot = Wait-ForInitialSnapshot
    Assert-Condition ($initialSnapshot.equipment.Count -eq 6) '首次 Node-RED snapshot 未包含六台設備。'

    $scenarioId = [guid]::NewGuid().ToString()
    $scenarioBody = @{ command = 'SCENARIO'; scenarioId = 'S02'; commandId = $scenarioId } | ConvertTo-Json -Compress
    $scenarioResponse = Invoke-Http "$baseUrl/dashboard/industrial/commands" 'POST' @{ 'X-Industrial-Secret' = $serviceSecret } $scenarioBody
    Assert-Condition ($scenarioResponse.StatusCode -eq 202) '有 service secret 的 S02 控制命令未被接受。'
    $firstSnapshot = Wait-ForScenario @('CV-E003', 'CV-E005', 'CV-E007')
    $cv001 = $firstSnapshot.equipment | Where-Object { $_.equipmentCode -eq 'CV-001' }
    $rb001 = $firstSnapshot.equipment | Where-Object { $_.equipmentCode -eq 'RB-001' }
    Assert-Condition ($cv001.operatingState -eq 'STOPPED' -and $cv001.metrics.motorTempC -eq 86 -and $cv001.metrics.motorCurrentA -eq 1.2 -and $cv001.metrics.speedMps -eq 0) 'S02 CV-001 指標或停機狀態錯誤。'
    Assert-Condition ($rb001.operatingState -eq 'IDLE') 'S02 未使 RB-001 進入 IDLE。'

    $cvMap = $mapping = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'tag-mapping.json') -Raw | ConvertFrom-Json
    $cv001Map = $mapping.equipment.'CV-001'
    $tagIds = @($cv001Map.metrics.motorTempC.tagId, $cv001Map.metrics.motorCurrentA.tagId, $cv001Map.metrics.speedMps.tagId, $cv001Map.alarms.'CV-E003'.tagId)
    $idsJson = ConvertTo-Json -InputObject $tagIds -Compress
    $encodedIds = [System.Uri]::EscapeDataString($idsJson)
    Start-Sleep -Seconds 1
    $tagValues = Invoke-RestMethod -Uri "$baseUrl/api/getTagValue?ids=$encodedIds" -Headers @{ 'x-access-token' = $token } -TimeoutSec 10
    $valuesById = @{}
    foreach ($tag in $tagValues) { $valuesById[$tag.id] = $tag.value }
    $tagsMatchSnapshot = $valuesById[$cv001Map.metrics.motorTempC.tagId] -eq 86 -and $valuesById[$cv001Map.metrics.motorCurrentA.tagId] -eq 1.2 -and $valuesById[$cv001Map.metrics.speedMps.tagId] -eq 0 -and $valuesById[$cv001Map.alarms.'CV-E003'.tagId] -eq $true
    Assert-Condition $tagsMatchSnapshot "內建 set-tag 未更新 FUXA 原生 Tags；回應=$($tagValues | ConvertTo-Json -Depth 8 -Compress)"

    $repeatBody = @{ command = 'SCENARIO'; scenarioId = 'S02'; commandId = [guid]::NewGuid().ToString() } | ConvertTo-Json -Compress
    $repeatResponse = Invoke-Http "$baseUrl/dashboard/industrial/commands" 'POST' @{ 'X-Industrial-Secret' = $serviceSecret } $repeatBody
    Assert-Condition ($repeatResponse.StatusCode -eq 202) '重複 S02 控制命令未被接受。'
    $repeatSnapshot = Wait-ForScenario @('CV-E003', 'CV-E005', 'CV-E007')
    $firstIds = @{}; $repeatIds = @{}
    foreach ($alarm in $cv001.activeAlarms) { $firstIds[$alarm.code] = $alarm.occurrenceId }
    $repeatCv = $repeatSnapshot.equipment | Where-Object { $_.equipmentCode -eq 'CV-001' }
    foreach ($alarm in $repeatCv.activeAlarms) { $repeatIds[$alarm.code] = $alarm.occurrenceId }
    foreach ($code in @('CV-E003', 'CV-E005', 'CV-E007')) { Assert-Condition ($firstIds[$code] -eq $repeatIds[$code]) "重複情境更換了仍 active 的 occurrenceId：$code" }

    $clearBody = @{ command = 'CLEAR_ALARM'; equipmentCode = 'CV-001'; codes = @('CV-E007'); commandId = [guid]::NewGuid().ToString() } | ConvertTo-Json -Compress
    $clearResponse = Invoke-Http "$baseUrl/dashboard/industrial/commands" 'POST' @{ 'X-Industrial-Secret' = $serviceSecret } $clearBody
    Assert-Condition ($clearResponse.StatusCode -eq 202) '解除單一告警命令未被接受。'
    $clearedSnapshot = Wait-ForScenario @('CV-E003', 'CV-E005')
    $clearedCv = $clearedSnapshot.equipment | Where-Object { $_.equipmentCode -eq 'CV-001' }
    Assert-Condition ($clearedCv.activeAlarms.Count -eq 2) '解除單一告警時其他 active alarm 被清除。'

    $logs = & docker logs $containerName 2>&1 | Out-String
    Assert-Condition ($logs.Contains('[Node-RED] Started')) 'FUXA 內建 Node-RED 未回報啟動。'

    & docker restart $containerName | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'FUXA smoke container 重啟失敗。' }
    Wait-ForFuxa
    Start-MockBackend
    $restartedInitialSnapshot = Wait-ForInitialSnapshot $initialSnapshot.runId
    $restartSignin = Invoke-RestMethod -Uri "$baseUrl/api/signin" -Method Post -ContentType 'application/json' -Body $signinBody -TimeoutSec 10
    Assert-Condition ($restartSignin.status -eq 'success') '重啟後 FUXA 管理者登入失敗。'
    $restartedSnapshot = Wait-ForScenario @('CV-E003', 'CV-E005')
    Assert-Condition ($restartedSnapshot.runId -eq $restartedInitialSnapshot.runId -and $restartedSnapshot.runId -ne $initialSnapshot.runId) '容器重啟未建立新 run 後傳送 snapshot。'
    $restartedCv = $restartedSnapshot.equipment | Where-Object { $_.equipmentCode -eq 'CV-001' }
    foreach ($alarm in $restartedCv.activeAlarms) { Assert-Condition ($repeatIds[$alarm.code] -eq $alarm.occurrenceId) "重啟後 occurrenceId 未恢復：$($alarm.code)" }
    $flowHashAfter = (Get-FileHash -LiteralPath $flowPath -Algorithm SHA256).Hash
    Assert-Condition ($flowHashBefore -eq $flowHashAfter) '重啟後 Node-RED flow export 被意外改寫。'

    Write-Output 'PASS：FUXA 1.3.6 首次安全管理者/roles DB、secure mode、原生 HMI 自動匯入、Node-RED auth/flow 持久化、service-secret 控制、S02/多重 occurrence、FUXA 原生 Tag ID 更新、單碼解除及容器重啟恢復。'
    $completed = $true
} finally {
    if (-not $completed -and (docker container inspect $containerName 2>$null)) {
        & docker logs $containerName 2>&1 | Set-Content -LiteralPath (Join-Path $tempRoot 'container.log') -Encoding utf8
    }
    & docker rm --force $containerName 2>$null | Out-Null
    Remove-Item -LiteralPath $envFilePath -Force -ErrorAction SilentlyContinue
    $resolvedTempRoot = [System.IO.Path]::GetFullPath($tempRoot)
    if (Test-Path -LiteralPath $resolvedTempRoot) {
        $resolvedParent = [System.IO.Path]::GetFullPath([System.IO.Path]::GetTempPath())
        if (-not $resolvedTempRoot.StartsWith($resolvedParent, [System.StringComparison]::OrdinalIgnoreCase) -or $resolvedTempRoot -eq $resolvedParent) {
            throw '拒絕清理未通過 temp root 邊界檢查的驗收目錄。'
        }
        if ($completed -or -not $KeepArtifactsOnFailure) {
            Remove-Item -LiteralPath $resolvedTempRoot -Recurse -Force
        } else {
            $settingsPath = Join-Path $appDataPath 'mysettings.json'
            if (Test-Path -LiteralPath $settingsPath) {
                $runtimeSettings = Get-Content -LiteralPath $settingsPath -Raw | ConvertFrom-Json
                if ($runtimeSettings.PSObject.Properties.Name -contains 'secretCode') {
                    $runtimeSettings.secretCode = '[已移除]'
                    $runtimeSettings | ConvertTo-Json -Depth 32 | Set-Content -LiteralPath $settingsPath -Encoding utf8
                }
            }
            Write-Output "診斷資料（已移除 secrets 檔）：$resolvedTempRoot"
        }
    }
}

if (-not $completed) { exit 1 }
