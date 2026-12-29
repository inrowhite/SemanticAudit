#requires -Version 7.4
# Run in an isolated replay directory after locks, press, web, p9, p10, p17-test and p18-test.
param([string]$Jar='target/semantic-audit.jar',[string]$Jdk=$env:JAVA_HOME)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$java=Join-Path $Jdk bin/java
$root="target/report-checks/$([guid]::NewGuid().ToString('N'))"
$null=New-Item -ItemType Directory $root
$p9=(Get-Content target/transfer/latest.json -Raw|ConvertFrom-Json).Directory
$p10=(Get-Content target/reliability/latest.json -Raw|ConvertFrom-Json).Directory
$p17=(Get-Content target/holdout/latest.json -Raw|ConvertFrom-Json).Directory
$inputs=@('target/verification.jsonl','target/evaluation.json','target/press/report.json','target/web/predicted.json',
    "$p9/test.json","$p10/test.json","$p9/scores.json","$p10/scores.json","$p17/scores.json")
$inputs+=@(Get-ChildItem target/verification-*.json|ForEach-Object FullName)
$archives=@(Get-ChildItem target/quality/*/quality.json|Get-FileHash|Sort-Object Hash -Unique)
$inputs+=@($archives.Path)
foreach($trial in 1,2) {
    & $java -jar $Jar report @inputs > "$root/summary-$trial.json"
}
if ((Get-FileHash "$root/summary-1.json").Hash -ne (Get-FileHash "$root/summary-2.json").Hash){throw 'Report replay drift'}
$summary=Get-Content "$root/summary-1.json" -Raw|ConvertFrom-Json
if($summary.version -ne 2 -or $summary.artifacts.Count -ne $inputs.Count){throw 'Summary drift'}
function Get-Measurement($kind,$group,$unit){
    $a=@($summary.artifacts|Where-Object kind -eq $kind)
    $rows=@($a.measurements|Where-Object {$_.group -ceq $group -and $_.unit -eq $unit})
    if($rows.Count -ne 1){throw "Expected one $kind $group $unit"}
    $rows[0]
}
$roles=Get-Measurement p9_scores Proposed method_role
$sites=Get-Measurement p9_scores Proposed site
$none=Get-Measurement p9_scores B site
$rules=Get-Measurement p9_scores Proposed rule
$strict=Get-Measurement p10_scores STRICT site
if($roles.correct -ne 56 -or $roles.wrong -ne 8 -or $roles.abstained -ne 8 -or $rules.count -ne 16 -or
    $sites.known -ne 252 -or $sites.unknownLabels -ne 36 -or $sites.endToEnd.tp -ne 128 -or
    $sites.endToEnd.fn -ne 16 -or $sites.decidedOnly.fn -ne 0 -or $null -ne $none.decidedOnly.f1 -or
    $strict.known -ne 28 -or $strict.unknownLabels -ne 2 -or $strict.decided -ne 21 -or $strict.endToEnd.fn -ne 3){
    throw 'Role, rule or site drift'
}
$c=Get-Measurement p17 Context method_pair
$s=Get-Measurement p17 Consensus method_pair
if($c.known -ne 56 -or $c.endToEnd.recall -ne 5/8 -or $c.endToEnd.f1 -ne 10/15 -or
    $s.known -ne 56 -or $s.endToEnd.recall -ne 3/8 -or $s.decidedOnly.f1 -ne 1 -or $s.endToEnd.f1 -ne 6/11){
    throw 'P17 denominator drift'
}
$quality=@($summary.artifacts|Where-Object kind -eq p18)
foreach($state in 'complete','partial','failed','no_parsed_classes'){
    if($quality.coverage -notcontains $state){throw "Missing $state"}
}
foreach($a in $quality){
    if($a.measurements[0].checks.vulnerabilityAssessment -ne 'not_run'){throw 'Check drift'}
}
$bad=Get-Content "$p17/scores.json" -Raw|ConvertFrom-Json
$bad.scores[0].tp++
$bad | ConvertTo-Json -Depth 10|Set-Content "$root/bad.json"
$PSNativeCommandUseErrorActionPreference=$false
& $java -jar $Jar report "$root/bad.json" 2> "$root/bad.log" > "$root/rejected.json"
if($LASTEXITCODE -eq 0 -or (Get-Item "$root/rejected.json").Length){throw 'Count mismatch accepted'}
$PSNativeCommandUseErrorActionPreference=$true
Get-FileHash -LiteralPath $inputs | Export-Csv "$root/inputs.csv"
"PASS P20 raw reports, run state, scores, archives, tampering and replay $root"
