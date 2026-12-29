#requires -Version 7.4
param([string]$Jar='target/semantic-audit-local.jar',
      [string]$Jdk='./.semantic-audit/tools/jdk21.0.13_1',
      [string]$Baseline='target/behavior-scale/latest.json')
$ErrorActionPreference='Stop'
$hashes=foreach ($run in 1,2) {
    $null=& "$PSScriptRoot/p16.ps1" -Jar $Jar -Jdk $Jdk -Baseline $Baseline
    $m=Get-Content target/context/latest.json -Raw | ConvertFrom-Json
    ($m.Tables.Hash -join ',')
}
if ($hashes[0] -ne $hashes[1]) {throw 'Non-deterministic result'}
$pred=Import-Csv "$($m.Directory)/predictions.csv"
if ($pred.Count -ne 2160 -or $pred[0].PSObject.Properties.Name -contains 'Truth') {throw 'Prediction schema'}
$expected=@{direction=1080;missing=90;multiple=162;shared=54+36+18+72}
foreach ($key in $expected.Keys) {
    if (@($pred | Where-Object Reason -eq $key).Count -ne $expected[$key]) {throw "Unexpected reason $key"}
}
$rows=Import-Csv "$($m.Directory)/scores.csv"
if ($rows.Count -ne 40) {throw 'Missing scores'}
foreach ($row in $rows) {
    $total=if ($row.Scope -eq 'All') {540} else {270}
    if ([int]$row.Decided+[int]$row.SkipPositive+[int]$row.SkipNegative -ne $total) {throw 'Missing pair'}
    if ($row.Scope -ne 'SameDirection') {continue}
    $key="$($row.Scenario)/$($row.Rule)"
    $expectedCounts=switch ($key) {
        'Complete/Context' {'54,0,0,270'}
        'Sparse/Context' {'36,0,0,180'}
        'Sparse/Fallback' {'36,0,18,270'}
        'Mixed/Context' {'18,0,0,108'}
        'Misleading/Context' {'36,36,18,270'}
        'Misleading/Consensus' {'36,0,18,198'}
    }
    if ($expectedCounts -and ($row.TP,$row.FP,$row.FN,$row.Decided -join ',') -ne $expectedCounts) {
        throw "Unexpected score $key"
    }
}
'PASS P16 replay, prediction schema, evidence and paired scores'
