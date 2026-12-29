#requires -Version 7.4
param([string]$Jar = 'target/semantic-audit-local.jar',
      [string]$Jdk = './.semantic-audit/tools/jdk21.0.13_1',
      [switch]$PrepareHistory,
      [switch]$ReuseScale)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$java = Join-Path $Jdk 'bin/java'
$historyDir='.semantic-audit/history'
if ($PrepareHistory) { $null = New-Item -ItemType Directory -Force $historyDir }
foreach ($entry in Import-Csv experiments/history.csv) {
    if ($entry.version -notin '3.12.0','3.14.0') { throw 'Unexpected version' }
    $file="commons-lang3-$($entry.version)-sources.jar"
    $path=Join-Path $historyDir $file
    if (!(Test-Path -LiteralPath $path) -and $PrepareHistory) {
        $url="https://repo.maven.apache.org/maven2/org/apache/commons/commons-lang3/$($entry.version)/$file"
        Invoke-WebRequest -Uri $url -OutFile "$path.part"
        if ((Get-FileHash "$path.part").Hash -ne $entry.sha256) { throw "Checksum mismatch $file" }
        Move-Item -LiteralPath "$path.part" -Destination $path
    }
    if (!(Test-Path -LiteralPath $path)) { throw "Missing $file. Run with -PrepareHistory first." }
    if ((Get-FileHash $path).Hash -ne $entry.sha256) { throw "Checksum mismatch $file" }
}
if ($PrepareHistory) { Write-Output 'Verified both source archives'; return }
$null=New-Item -ItemType Directory -Force target/p6
if (!$ReuseScale) { ./experiments/scale.ps1 -Jar $Jar -Java $java | Out-Null }
$scale = Get-Content target/scale/latest.json -Raw | ConvertFrom-Json
if ($scale.Jar -ne (Get-FileHash $Jar).Hash -or $scale.Generator -ne (Get-FileHash experiments/scale.ps1).Hash) {
    throw 'Rerun scale.ps1 with this jar and generator'
}
& $java -Xmx512m -jar $Jar history > target/p6/history.jsonl
./experiments/locks.ps1 -Jar $Jar -Java $java | Export-Csv target/p6/locks.csv
./experiments/press.ps1 -Jar $Jar -Java $java | Out-Null
./experiments/roles.ps1 -Jar $Jar -Java $java | Out-Null
./experiments/web.ps1 -Jar $Jar -Jdk $Jdk | Out-Null
$inputs=@('target/verification.jsonl','target/press/report.json','target/roles/test.json',
          'target/web/predicted.json','target/p6/history.jsonl','target/scale/latest.json')
& $java -jar $Jar report @inputs > target/p6/summary.json
$summary = Get-Content target/p6/summary.json -Raw | ConvertFrom-Json
if ($summary.artifacts.Count -ne $inputs.Count) { throw 'Missing run artifacts' }
$refs=for($i=0;$i -lt $inputs.Count;$i++) {
    $hash=(Get-FileHash $inputs[$i]).Hash
    if ($summary.artifacts[$i].sha256 -ne $hash) { throw "Report checksum mismatch $i" }
    [pscustomobject]@{File=$inputs[$i]; SHA256=$hash; Kind=$summary.artifacts[$i].kind}
}
$manifest=[ordered]@{Version=1; Scale=$scale; Inputs=$refs; Metrics=@(
    'target/p6/locks.csv','target/press/metrics.csv','target/roles/metrics.csv',
    'target/roles/sites.csv','target/web/comparison.csv','target/web/review.csv',
    'target/p6/summary.json','experiments/history.csv','fixtures/web/dependencies.csv',
    (Join-Path $scale.Directory 'runs.csv'),(Join-Path $scale.Directory 'reference.csv')
) | ForEach-Object { [pscustomobject]@{File=$_; SHA256=(Get-FileHash $_).Hash} }}
$manifest | ConvertTo-Json -Depth 8 | Set-Content target/p6/manifest.json
$scale.Results
