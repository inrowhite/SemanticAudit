#requires -Version 7.4
param([string]$Jar='target/semantic-audit-local.jar',
      [string]$Java='./.semantic-audit/tools/jdk21.0.13_1/bin/java.exe')
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$fixture='fixtures/reliability'
$root=Join-Path 'target/reliability' ([guid]::NewGuid().ToString('N'))
$null=New-Item -ItemType Directory -Path $root
$groups='RAW','BOUND','CONSENSUS','STRICT'
function Read-ReliabilityRows([string]$split) {
    $report=Get-Content "$root/$split.json" -Raw | ConvertFrom-Json
    if ($report.modelHash -ne $modelHash) {throw 'Prediction/model mismatch'}
    $labels=@{}
    foreach ($row in Import-Csv "$fixture/oracle/$split.csv") {
        if ($row.split -ne $split) {throw 'Split mismatch'}
        $labels.Add("$($row.caller)|$($row.index)",$row)
    }
    $expected=if ($split -eq 'dev') {8} else {30}
    if ($labels.Count -ne $expected) {throw 'Unexpected oracle size'}
    $seen=@{}
    foreach ($method in $report.methods) {
        $caller=$method.caller.Split('#')[-1].Split('(')[0]
        $i=0
        foreach ($d in $method.obligations) {
            $key="$caller|$i"
            $seen.Add("$($method.group)|$key",$true)
            $label=$labels[$key]
            $action=@($method.actions | Where-Object offset -eq $d.offset)
            if (!$label -or $action.Count -ne 1 -or $action[0].target.Split('#')[-1].Split('(')[0] -cne $label.target) {
                throw "Invalid site $key"
            }
            $a=$action[0]
            [pscustomobject]@{Group=$method.group;Caller=$caller;Index=$i;Target=$label.target;Case=$label.case
                Truth=$label.truth;ExpectedPolicy=$label.policy;Policy=$d.policy;Agreement=$a.agreement
                Similarity=$a.similarity;Prediction=$d.status;Reason=$d.reason;MethodStatus=$method.status
                Decided=($d.status -in 'satisfied','witnessed_deviation')}
            $i++
        }
    }
    foreach ($group in $groups) { foreach ($key in $labels.Keys) {
        if (!$seen.ContainsKey("$group|$key")) {throw "Missing prediction $group $key"}
    }}
    if ($seen.Count -ne $expected*$groups.Count) {throw 'Unexpected prediction count'}
}
function Get-ReliabilityRate($n,$d) { if ($d -gt 0) { [math]::Round($n/$d,5) } }
$timer=[Diagnostics.Stopwatch]::StartNew()
& $Java -jar $Jar train "$fixture/train" "$root/facts.db" > "$root/train.jsonl"
& $Java -jar $Jar reliability-fit "$root/train.jsonl" > "$root/model.json"
$modelHash=(Get-FileHash "$root/model.json").Hash
& $Java -jar $Jar test "$fixture/dev" "$root/facts.db" > "$root/dev.jsonl"
& $Java -jar $Jar reliability-evaluate "$root/model.json" "$root/dev.jsonl" > "$root/dev.json"
$dev=@(Read-ReliabilityRows dev)
$dev | Export-Csv "$root/dev.csv"
# Calibration estimates policy agreement only. The Java predictor never sees gold.
$bins=@{}
foreach ($bin in ($dev | Where-Object {$_.Group -eq 'BOUND' -and $_.Policy} | Group-Object Agreement)) {
    $hits=@($bin.Group | Where-Object {$_.Policy -eq $_.ExpectedPolicy}).Count
    $bins[$bin.Name]=[ordered]@{N=$bin.Count;Hits=$hits;Probability=($hits+1)/($bin.Count+2)}
}
$bins | ConvertTo-Json | Set-Content "$root/calibration.json"
$calHash=(Get-FileHash "$root/calibration.json").Hash
& $Java -jar $Jar test "$fixture/test" "$root/facts.db" > "$root/test.jsonl"
& $Java -jar $Jar reliability-evaluate "$root/model.json" "$root/test.jsonl" > "$root/test.json"
$timer.Stop()
& $Java -jar $Jar reliability-evaluate "$root/model.json" "$root/test.jsonl" > "$root/replay.json"
if ((Get-FileHash "$root/test.json").Hash -ne (Get-FileHash "$root/replay.json").Hash -or
    (Get-FileHash "$root/model.json").Hash -ne $modelHash -or
    (Get-FileHash "$root/calibration.json").Hash -ne $calHash) {throw 'Frozen artifacts or replay changed'}
$rows=@(Read-ReliabilityRows test)
$rows | Export-Csv "$root/decisions.csv"
function Get-CompositeStatus($values) {
    if ($values -contains 'witnessed_deviation') {return 'witnessed_deviation'}
    if (@($values | Where-Object {$_ -ne 'satisfied'}).Count) {return 'unknown'}
    return 'satisfied'
}
$methods=foreach ($group in $groups) {
    $cases=@($rows | Where-Object Group -eq $group | Group-Object Caller)
    if ($cases.Count -ne 19 -or @($cases | Where-Object Count -eq 2).Count -ne 11) {throw 'Unexpected method counts'}
    foreach ($case in $cases) {
        $prediction=Get-CompositeStatus $case.Group.Prediction
        if (@($case.Group | Where-Object MethodStatus -ne $prediction).Count) {throw "Bad aggregate $($case.Name)"}
        [pscustomobject]@{Group=$group;Caller=$case.Name;Obligations=$case.Count
            Truth=Get-CompositeStatus $case.Group.Truth;Prediction=$prediction}
    }
}
$methods | Export-Csv "$root/methods.csv"
$calibration=foreach ($bin in ($rows | Where-Object {$_.Group -eq 'BOUND' -and $_.Policy} | Group-Object Agreement)) {
    $p=$bins[$bin.Name].Probability
    $raw=0; $adjusted=0; $hits=0
    foreach ($r in $bin.Group) {
        $y=[int]($r.Policy -eq $r.ExpectedPolicy)
        $hits+=$y
        $raw+=[math]::Pow($r.Similarity-$y,2)
        if ($null -ne $p) {$adjusted+=[math]::Pow($p-$y,2)}
    }
    [pscustomobject]@{Bin=$bin.Name;N=$bin.Count;Correct=$hits;DevProbability=$p
        RawBrier=Get-ReliabilityRate $raw $bin.Count
        CalibratedBrier=if ($null -ne $p) {Get-ReliabilityRate $adjusted $bin.Count}}
}
$calibration | Export-Csv "$root/reliability.csv"
$metrics=foreach ($group in $groups) {
    $pool=@($rows | Where-Object Group -eq $group)
    $known=@($pool | Where-Object Truth -ne unknown)
    $decided=@($known | Where-Object Decided)
    $alerts=@($decided | Where-Object Prediction -eq witnessed_deviation)
    $tp=@($alerts | Where-Object Truth -eq witnessed_deviation).Count
    $pos=@($known | Where-Object Truth -eq witnessed_deviation).Count
    $errors=@($decided | Where-Object {$_.Truth -ne $_.Prediction}).Count
    $unsafe=@($pool | Where-Object {$_.Truth -eq 'unknown' -and $_.Decided}).Count
    if ($pos -ne 10 -or $known.Count -ne 28) {throw 'Unexpected test distribution'}
    [pscustomobject]@{Group=$group;Known=$known.Count;Decided=$decided.Count;Errors=$errors
        TP=$tp;FP=$alerts.Count-$tp;FN=$pos-$tp;TN=$known.Count-$pos-($alerts.Count-$tp)
        Coverage=Get-ReliabilityRate $decided.Count $known.Count
        Risk=Get-ReliabilityRate $errors $decided.Count
        Recall=Get-ReliabilityRate $tp $pos;Precision=Get-ReliabilityRate $tp $alerts.Count
        FPR=Get-ReliabilityRate ($alerts.Count-$tp) ($known.Count-$pos)
        F1=Get-ReliabilityRate (2*$tp) ($pos+$alerts.Count);UncertainDecided=$unsafe}
}
$metrics | Export-Csv "$root/metrics.csv"
& "$PSScriptRoot/scored-input.ps1" -Root $root -Kind p10
$hashes=[ordered]@{}
$hashes['scores.json']=(Get-FileHash "$root/scores.json").Hash
foreach ($name in 'model.json','train.jsonl','dev.jsonl','test.jsonl','dev.json','test.json','dev.csv','calibration.json','reliability.csv','metrics.csv','decisions.csv','methods.csv') {
    $hashes[$name]=(Get-FileHash "$root/$name").Hash
}
$manifest=[ordered]@{Directory=$root;Version=1;Jar=(Get-FileHash $Jar).Hash;Script=(Get-FileHash $PSCommandPath).Hash
    DevGold=(Get-FileHash "$fixture/oracle/dev.csv").Hash;TestGold=(Get-FileHash "$fixture/oracle/test.csv").Hash
    Jdk=(& $Java -version 2>&1 | Out-String).Trim();OS=[Environment]::OSVersion.VersionString;CPU=$env:PROCESSOR_IDENTIFIER
    Hashes=$hashes;ElapsedMs=$timer.ElapsedMilliseconds;Seed=$null;ExternalCalls=0}
$manifest | ConvertTo-Json | Set-Content "$root/manifest.json"
$manifest | ConvertTo-Json | Set-Content target/reliability/latest.json
$metrics
