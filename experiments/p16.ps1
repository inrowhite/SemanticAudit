#requires -Version 7.4
param([string]$Jar='target/semantic-audit-local.jar',
      [string]$Jdk='./.semantic-audit/tools/jdk21.0.13_1',
      [string]$Baseline='target/behavior-scale/latest.json')
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$java=Join-Path $Jdk 'bin/java'
$root=Join-Path target/context ([guid]::NewGuid().ToString('N'))
$null=New-Item -ItemType Directory "$root/src"
$base=Get-Content $Baseline -Raw | ConvertFrom-Json
$inputSet=$base.Inputs | Where-Object Name -eq families
$files=foreach ($family in 'Press','Copier','Orchard','Basket','Studio','Camera') {
    "fixtures/behavior-scale/src/$family.java"
}
if ($base.Version -ne 1 -or $base.Jar -ne (Get-FileHash $Jar).Hash -or
    $base.Encoder -ne 'field-read-v1' -or ($inputSet.Sources -join ',') -ne ((Get-FileHash $files).Hash -join ',')) {
    throw 'P15 inputs changed. Rerun experiments/p15.ps1 first.'
}
function Read-BaselineTable([string]$name) {
    $path=Join-Path $base.Directory $name
    $entry=$base.Tables | Where-Object Name -eq $name
    if (!$entry.Hash -or $entry.Hash -ne (Get-FileHash $path).Hash) {throw "Invalid baseline $name"}
    Import-Csv $path
}
$pairs=@(Read-BaselineTable 'predictions.csv')
$writes=@{}
foreach ($s in Read-BaselineTable 'sites.csv') {
    if ($s.Vector) {$writes.Add($s.Id,$s)}
}
if ($writes.Count -ne 36 -or $pairs.Count -ne 540) {throw 'Population changed'}
Copy-Item -Path $files -Destination "$root/src"
Copy-Item fixtures/context/Workflows.java "$root/src"
& $java -Xmx512m -jar $Jar test "$root/src" "$root/facts.db" > "$root/context.jsonl"
$units=@(Get-Content "$root/context.jsonl" | ConvertFrom-Json)
if ($units.Count -ne 7 -or @($units.snapshot | Sort-Object -Unique).Count -ne 1) {throw 'Incomplete snapshot'}
foreach ($u in $units) {
    if ($u.version -ne 8 -or $u.split -ne 'test' -or $u.unit.problems.Count) {throw "Invalid facts $($u.unit.path)"}
}
$contexts=@{Complete=36;Sparse=30;Mixed=48;Misleading=36}
$edges=foreach ($call in ($units.unit | Where-Object path -eq Workflows.java).calls) {
    if ($call.resolution -ne 'resolved' -or !$writes.ContainsKey([string]$call.target) -or
        $call.caller -cnotmatch '^scale\.Workflows\$(\w+)#') {
        throw "Invalid edge $($call.resolution) at line $($call.span.line)"
    }
    if (!$contexts.ContainsKey($Matches[1])) {throw 'Unknown scenario'}
    [pscustomobject]@{Scenario=$Matches[1];Caller=$call.caller;Target=$call.target;Line=$call.span.line}
}
$edges | Export-Csv "$root/edges.csv"

. "$PSScriptRoot/context-rules.ps1"
$predictions=Get-ContextPredictions $contexts $edges $writes $pairs
$predictions | Export-Csv "$root/predictions.csv"

# Load P15 truth only after all decisions have been exported.
$gold=@(Read-BaselineTable 'scored.csv')
if ($gold.Count -ne $pairs.Count) {throw 'Incomplete gold'}
$i=0
foreach ($p in $predictions) {
    $g=$gold[$i++ % $gold.Count]
    if ($g.Left -cne $p.Left -or $g.Right -cne $p.Right) {throw 'Pair order drift'}
    $p | Add-Member -NotePropertyName Truth -NotePropertyValue ([bool]::Parse($g.Truth))
}
$predictions | Export-Csv "$root/scored.csv"
$scores=Get-ContextScores $contexts $predictions 54
foreach ($row in $scores) {
    if ($row.Rule -eq 'Exact' -and ($row.TP -ne 36 -or $row.FP -ne 36 -or $row.FN -ne 18)) {throw 'P15 score drift'}
}
$scores | Export-Csv "$root/scores.csv"
$manifest=[ordered]@{Version=1;Directory=$root;Jdk=(& $java -version 2>&1 | Out-String).Trim()
    OS=[Environment]::OSVersion.VersionString;PowerShell=$PSVersionTable.PSVersion.ToString()
    Rules=(Get-FileHash "$PSScriptRoot/context-rules.ps1").Hash;Script=(Get-FileHash $PSCommandPath).Hash;Jar=$base.Jar;Encoder=$base.Encoder
    Baseline=(Get-FileHash "$($base.Directory)/manifest.json").Hash;BaselineTables=$base.Tables
    Fixture=(Get-FileHash fixtures/context/Workflows.java).Hash;Snapshot=$units[0].snapshot
    Split='evaluation-only';Seed=$null;ExternalCalls=0
    Tables=@(Get-FileHash "$root/*.csv" | Select-Object @{n='Name';e={Split-Path $_.Path -Leaf}},Hash)}
$manifest | ConvertTo-Json -Depth 6 | Set-Content "$root/manifest.json"
Copy-Item "$root/manifest.json" target/context/latest.json
Write-Host $root
$scores | Where-Object Scope -eq SameDirection
