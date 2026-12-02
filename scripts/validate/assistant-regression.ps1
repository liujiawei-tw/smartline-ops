param([switch]$CompleteDraft, [string]$Username = 'admin', [Security.SecureString]$Password)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$settings = @{}
Get-Content -LiteralPath (Join-Path $root '.env') | ForEach-Object {
    if ($_ -match '^([A-Z_]+)=(.*)$') { $settings[$Matches[1]] = $Matches[2] }
}
$base = 'http://localhost:' + $settings['WEB_HOST_PORT']
if (-not $settings['WEB_HOST_PORT']) { $base = 'http://localhost:18080' }
$script:session = New-Object Microsoft.PowerShell.Commands.WebRequestSession
function Invoke-Api($method, $path, $body = $null) {
    $args = @{ Method=$method; Uri=($base+$path); WebSession=$script:session; TimeoutSec=120 }
    if ($method -ne 'GET') {
        $csrf = Invoke-RestMethod -Uri ($base+'/api/auth/csrf') -WebSession $script:session
        $args.Headers = @{ 'X-CSRF-TOKEN'=$csrf.token }
        if ($null -ne $body) { $args.Body = ConvertTo-Json -InputObject $body -Depth 15 -Compress; $args.ContentType='application/json; charset=utf-8' }
    }
    Invoke-RestMethod @args
}
function Assert-True($condition, $label) {
    if (-not $condition) { throw ('FAIL: '+$label) }
    Write-Output ('PASS: '+$label)
}
try {
    if (-not $Password) { $Password = Read-Host '請輸入資料庫帳號密碼' -AsSecureString }
    $credentialPointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($Password)
    try { $plainPassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($credentialPointer) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($credentialPointer) }
    $null = Invoke-Api POST '/api/auth/login' @{username=$Username;password=$plainPassword}
    $plainPassword = $null
    $record = (Invoke-Api GET '/api/maintenance/records?size=1').items[0]
    $chat = Invoke-Api POST '/api/chat/sessions' @{}
    $reply = Invoke-Api POST ('/api/chat/sessions/'+$chat.id+'/messages') @{text=('請查詢維修紀錄 '+$record.recordNo+'，說明維修行為與結果。')}
    Assert-True (@($reply.toolTrace | Where-Object name -eq 'get_maintenance_record').Count -eq 1) '紀錄編號經 MCP 精確查詢'
    Assert-True (@($reply.sources | Where-Object id -eq ('record:'+$record.id)).Count -eq 1) '維修紀錄來源正確'
    if ($CompleteDraft) {
        # 僅建立本輪測試資料，不修改或刪除既有維修與警報。
        $incident = Invoke-Api POST '/api/incidents' @{equipmentCode='CV-001';alarmOccurrenceIds=@()}
        $chat = Invoke-Api POST '/api/chat/sessions' @{equipmentCode='CV-001';incidentId=$incident.id}
        $draftReply = Invoke-Api POST ('/api/chat/sessions/'+$chat.id+'/messages') @{
            text='請建立維修紀錄草稿：CV-001 已完成清除異物及測試，原因尚未確認，結果為已修復 RESOLVED。此次未指定關聯警報，請保留空清單；不要使用其他歷史警報。'
            alarmOccurrenceIds=@()
        }
        Assert-True ($null -ne $draftReply.draft) '自然語言產生草稿'
        Assert-True ($draftReply.draft.payload.incidentId -eq $incident.id) '草稿帶入已選維修事件'
        Assert-True (@($draftReply.sources | Where-Object id -eq ('incident:'+$incident.id)).Count -eq 1) '維修事件來源正確'
        Assert-True (@($draftReply.draft.missingFields).Count -eq 0) '完整草稿無待補 incidentId'
        $draft = $draftReply.draft
        # 明確選擇本輪測試事件及空警報清單，避免即時模擬警報被誤認為維修關聯。
        $draft = Invoke-Api PATCH ('/api/maintenance/drafts/'+$draft.id) @{version=$draft.version;payload=@{incidentId=$incident.id;alarmOccurrenceIds=@()}}
        $saved = Invoke-Api POST ('/api/maintenance/drafts/'+$draft.id+'/confirm') @{version=$draft.version}
        Assert-True ($saved.incidentId -eq $incident.id) 'MCP 確認建立紀錄'
        $again = Invoke-Api POST ('/api/maintenance/drafts/'+$draft.id+'/confirm') @{version=$draft.version}
        Assert-True ($again.id -eq $saved.id) '重送確認未建立重複紀錄'
        Write-Output ('測試事件：'+$incident.incidentNo+'；測試紀錄：'+$saved.recordNo)
        $readback = Invoke-Api POST ('/api/chat/sessions/'+$chat.id+'/messages') @{text=('請查詢剛建立的維修紀錄 '+$saved.recordNo.ToUpperInvariant())}
        Assert-True (@($readback.sources | Where-Object id -eq ('record:'+$saved.id)).Count -eq 1) '新紀錄可立即經 MCP 查回'
    }
}
finally {
    $settings.Clear()
    $plainPassword = $null
    try { $null = Invoke-Api POST '/api/auth/logout' } catch { }
}
