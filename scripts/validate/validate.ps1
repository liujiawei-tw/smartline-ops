$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$mavenCache = Join-Path $env:TEMP 'smartline-ops-maven-cache'
Push-Location $projectRoot
try {
    & mvn "-Dmaven.repo.local=$mavenCache" -f 'synthetic-data/generator/pom.xml' -q compile exec:java '-Dexec.args=validate'
    if ($LASTEXITCODE -ne 0) { throw "資料驗證失敗，Maven exit code：$LASTEXITCODE" }
}
finally {
    Pop-Location
}
