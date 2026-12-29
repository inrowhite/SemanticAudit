#requires -Version 7.4
param([string]$Jar='target/semantic-audit-local.jar',
      [string]$Jdk='./.semantic-audit/tools/jdk21.0.13_1')
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
. "$PSScriptRoot/context-rules.ps1"
$root=Join-Path target/holdout ([guid]::NewGuid().ToString('N'))
$null=New-Item -ItemType Directory "$root/empty"
$src='fixtures/holdout/src/Counters.java'
$java="$Jdk/bin/java"
& $java -jar $Jar test fixtures/holdout/src "$root/facts.db" > "$root/test.jsonl"
$facts=Get-Content "$root/test.jsonl" -Raw | ConvertFrom-Json
if ($facts.version -ne 8 -or $facts.unit.problems.Count -or $facts.unit.sha256 -ne (Get-FileHash $src).Hash) {
    throw 'Invalid holdout snapshot'
}
$sourceEdges=foreach ($call in $facts.unit.calls) {
    if ($call.resolution -ne 'resolved') {throw "$($call.resolution) at $($call.span.line)"}
    "$($call.caller) -> $($call.target)"
}
if ($sourceEdges.Count -ne 17) {throw 'Source call count drift'}

# Fixture adapter for holdout.Tasks and this JDK's javap format.
function Read-TaskEdges([string]$archive) {
    $lines=& "$Jdk/bin/javap" -classpath $archive -p -s -c holdout.Tasks
    $method=$null
    $caller=$null
    foreach ($line in $lines) {
        if ($line -cmatch '^\s+static void (wind|sing|sort|paint)\(') {
            $method=$Matches[1]
            $caller=$null
        } elseif ($method -and $line -cmatch '^\s+descriptor: (\(.*\)V)$') {
            $caller="holdout.Tasks#$method$($Matches[1])"
        } elseif ($line -cmatch '^\s+(\d+):\s+invokestatic\s+.*// Method holdout/(\w+)\.(grow|shrink):(\(Lholdout/\w+;\)V)$') {
            if (!$caller) {throw "Missing caller $line"}
            [pscustomobject]@{Scenario='Holdout';Caller=$caller;Offset=$Matches[1]
                Target="holdout.$($Matches[2])#$($Matches[3])$($Matches[4])"}
        }
    }
}

foreach ($mode in 'debug','stripped') {
    $flag=if ($mode -eq 'debug') {'-g'} else {'-g:none'}
    $archive="$root/$mode.jar"
    & "$Jdk/bin/javac" --release 21 -proc:none -implicit:none -classpath "$root/empty" -sourcepath "$root/empty" -encoding UTF-8 $flag -d "$root/$mode" $src
    & "$Jdk/bin/jar" --create --file $archive --date=2020-01-01T00:00:00Z -C "$root/$mode" .
    $edges=@(Read-TaskEdges $archive)
    $keys=@($edges | ForEach-Object {"$($_.Caller) -> $($_.Target)"})
    if ($keys.Count -ne 17 -or (Compare-Object $sourceEdges $keys -CaseSensitive)) {throw "Call drift $mode"}
    $edges | Export-Csv "$root/$mode-edges.csv"
    & $java -jar $Jar counter-compare "$root/test.jsonl" $archive > "$root/$mode.json"
    $report=Get-Content "$root/$mode.json" -Raw | ConvertFrom-Json
    if ($report.version -ne 1 -or $report.encoder -ne 'field-read-v1' -or $report.snapshot -ne $facts.snapshot -or
        $report.archive -ne (Get-FileHash $archive).Hash -or $report.rows.Count -ne 28 -or
        $report.counts.match -ne 24 -or $report.counts.both_unknown -ne 4) {throw "Unexpected counter report $mode"}
    $writes=@{}
    foreach ($row in $report.rows) {
        if (!$row.binaryVectorHash) {continue}
        $writes.Add($row.id,[pscustomobject]@{Id=$row.id;Family=$row.id.Split('#')[0]
            Shape=$row.binaryShape;Vector=$row.binaryVectorHash})
    }
    if ($writes.Count -ne 16) {throw 'Unexpected write count'}
    $ids=@($writes.Keys | Sort-Object -CaseSensitive)
    $pairs=for ($i=0;$i -lt $ids.Count;$i++) {
        $a=$writes[$ids[$i]]
        for ($j=$i+1;$j -lt $ids.Count;$j++) {
            $b=$writes[$ids[$j]]
            if ($a.Family -ceq $b.Family) {continue}
            $same=$a.Shape -ceq $b.Shape
            [pscustomobject]@{Left=$a.Id;Right=$b.Id;Shape=$same;Exact=($same -and $a.Vector -ceq $b.Vector)}
        }
    }
    $predictions=Get-ContextPredictions @{Holdout=17} $edges $writes $pairs
    $predictions | Export-Csv "$root/$mode-predictions.csv"
}
foreach ($name in 'edges','predictions') {
    if ((Get-FileHash "$root/debug-$name.csv").Hash -ne (Get-FileHash "$root/stripped-$name.csv").Hash) {
        throw "Debug information affected $name"
    }
}
# Read labels only after freezing both sets of predictions.
$oracle='fixtures/holdout/oracle/purposes.csv'
$roles=@{}
$methods=@{}
foreach ($row in $report.rows) {$methods.Add($row.id,$row)}
foreach ($g in Import-Csv $oracle) {
    $c=$g.family
    if ([string]::IsNullOrWhiteSpace($g.purpose) -or $g.purpose -eq 'unknown') {throw "Missing purpose $c"}
    foreach ($verb in 'grow','shrink') {
        $delta=if ($verb -eq 'grow') {1} else {-1}
        $id="holdout.$c#$verb(Lholdout/$c;)V"
        $row=$methods[$id]
        if ($row.status -ne 'match' -or $row.binaryShape -cne "int/0/$delta/0" -or
            $row.binary.effect.field -cne "holdout.$c#$($g.field)") {throw "Wrong effect $id"}
        $roles.Add($id,"$($g.purpose)/$delta")
    }
}
if ($roles.Count -ne 16 -or $predictions.Count -ne 112) {throw 'Holdout size drift'}
foreach ($p in $predictions) {
    if (!$roles[$p.Left] -or !$roles[$p.Right]) {throw 'Missing role'}
    $p | Add-Member -NotePropertyName Truth -NotePropertyValue ($roles[$p.Left] -ceq $roles[$p.Right])
}
$predictions | Export-Csv "$root/scored.csv"
$scores=Get-ContextScores @{Holdout=17} $predictions 8
$scores | Export-Csv "$root/scores.csv"
$same=@($predictions | Where-Object Shape -eq 'yes')
$sameScores=@($scores | Where-Object Scope -eq SameDirection)
$summary=foreach ($s in $sameScores) {
    $reasons=[ordered]@{}
    foreach ($pair in $same) {
        if ($pair.($s.Rule) -cne 'skip') {continue}
        $cause=if ($pair.Context -eq 'skip') {$pair.Reason} else {'disagreement'}
        $reasons[$cause]++
    }
    [ordered]@{rule=$s.Rule;tp=$s.TP;fp=$s.FP;tn=$s.TN;fn=$s.FN
        skipPositive=$s.SkipPositive;skipNegative=$s.SkipNegative;decided=$s.Decided;coverage=$s.Coverage
        decidedPrecision=$s.Precision;decidedRecall=$s.Recall;decidedF1=$s.DecidedF1
        endToEndFn=$s.EndToEndFN;endToEndTn=$s.EndToEndTN;overallRecall=$s.OverallRecall
        endToEndF1=$s.EndToEndF1;abstentionReasons=$reasons}
}
# The frozen P17 oracle has a known purpose for each of the 16 methods.
[ordered]@{version=1;kind='p17';unit='method_pair';scope='SameDirection';total=$same.Count
    positives=@($same | Where-Object Truth).Count;unknownLabels=$sameScores[0].UnknownLabels
    scoredHash=(Get-FileHash "$root/scored.csv").Hash;scores=$summary} |
    ConvertTo-Json -Depth 5 | Set-Content "$root/scores.json"
$manifest=[ordered]@{Version=1;Directory=$root;Jdk=(& $java -version 2>&1 | Out-String).Trim()
    OS=[Environment]::OSVersion.VersionString;PowerShell=$PSVersionTable.PSVersion.ToString()
    Script=(Get-FileHash $PSCommandPath).Hash;Jar=(Get-FileHash $Jar).Hash;Encoder=$report.encoder
    Rules=(Get-FileHash "$PSScriptRoot/context-rules.ps1").Hash
    Fixture=(Get-FileHash $src).Hash;Oracle=(Get-FileHash $oracle).Hash;Snapshot=$facts.snapshot
    Split='evaluation-only';Seed=$null;ExternalCalls=0
    ScoresHash=(Get-FileHash "$root/scores.json").Hash
    Artifacts=@(Get-FileHash "$root/*.csv","$root/*.jar","$root/debug.json","$root/stripped.json" | Select-Object @{n='Name';e={Split-Path $_.Path -Leaf}},Hash)}
$manifest | ConvertTo-Json -Depth 5 | Set-Content "$root/manifest.json"
Copy-Item "$root/manifest.json" target/holdout/latest.json
Write-Host $root
$sameScores
