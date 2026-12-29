#requires -Version 7.4
param([string]$Jar='target/semantic-audit-local.jar',
      [string]$Jdk='./.semantic-audit/tools/jdk21.0.13_1')
$ErrorActionPreference='Stop'
. "$PSScriptRoot/context-rules.ps1"
# A missing score is not a zero. An unknown label is not a negative.
$probe=foreach ($truth in $false,'unknown') {
    [pscustomobject]@{Scenario='Probe';Truth=$truth;Shape='yes';Exact='no';Context='skip'
        Fallback='no';Consensus='skip'}
}
$probeScores=@(Get-ContextScores @{Probe=0} $probe 0)
$empty=$probeScores | Where-Object { $_.Scope -eq 'SameDirection' -and $_.Rule -eq 'Context' }
if ($empty.Known -ne 1 -or $empty.UnknownLabels -ne 1 -or $empty.SkipNegative -ne 1 -or
    $empty.Coverage -ne 0 -or $null -ne $empty.OverallRecall -or $null -ne $empty.DecidedF1 -or
    $null -ne $empty.EndToEndF1 -or $null -ne $empty.Precision) {throw 'Unknown or empty denominator drift'}
$expected=@{Shape='8,48,0,0,56';Exact='4,4,44,4,56';Context='5,2,35,1,43'
    Fallback='5,4,44,3,56';Consensus='3,0,33,0,36'}
$hashes=foreach ($trial in 1,2) {
    $rows=@(& "$PSScriptRoot/p17.ps1" -Jar $Jar -Jdk $Jdk)
    if ($rows.Count -ne 5) {throw 'Missing strategy'}
    foreach ($row in $rows) {
        if (($row.TP,$row.FP,$row.TN,$row.FN,$row.Decided -join ',') -ne $expected[$row.Rule]) {
            throw "Unexpected result $($row.Rule)"
        }
    }
    $m=Get-Content target/holdout/latest.json -Raw | ConvertFrom-Json
    $pairs=Import-Csv "$($m.Directory)/stripped-predictions.csv"
    if ($pairs[0].PSObject.Properties.Name -contains 'Truth') {throw 'Unexpected label'}
    $counts=@{direction=56;shared=7;separate=36;multiple=6;missing=7}
    foreach ($reason in $counts.Keys) {
        if (@($pairs | Where-Object Reason -eq $reason).Count -ne $counts[$reason]) {throw "Reason drift $reason"}
    }
    if ($m.Artifacts.Count -ne 10) {throw 'Missing artifacts'}
    $file="$($m.Directory)/scores.json"
    $report=Get-Content $file -Raw | ConvertFrom-Json
    if ($report.kind -cne 'p17' -or $report.version -ne 1 -or $report.unit -cne 'method_pair' -or
        $report.scope -cne 'SameDirection' -or $report.total -ne 56 -or $report.positives -ne 8 -or
        $report.unknownLabels -ne 0 -or $report.scores.Count -ne 5 -or
        $m.ScoresHash -cne (Get-FileHash $file).Hash -or
        $report.scoredHash -cne (Get-FileHash "$($m.Directory)/scored.csv").Hash) {throw 'Invalid score report'}
    $gold=Import-Csv "$($m.Directory)/scored.csv" | Where-Object Shape -eq yes
    if ($gold.Count -ne 56 -or @($gold | Where-Object Truth -eq 'True').Count -ne 8) {throw 'Invalid gold'}
    foreach ($rule in $expected.Keys) {
        $score=@($report.scores | Where-Object rule -ceq $rule)
        if ($score.Count -ne 1) {throw "Missing or repeated rule $rule"}
        $s=$score[0]
        $answered=@($gold | Where-Object $rule -ne 'skip')
        $alerts=@($gold | Where-Object $rule -eq 'yes')
        $hits=@($alerts | Where-Object Truth -eq 'True').Count
        $knownPos=@($answered | Where-Object Truth -eq 'True').Count
        $skips=0
        foreach ($reason in $s.abstentionReasons.psobject.Properties) {$skips+=$reason.Value}
        if (($s.tp,$s.fp,$s.tn,$s.fn,$s.decided -join ',') -ne $expected[$rule] -or
            $s.tp -ne $hits -or $s.decided -ne $answered.Count -or $s.coverage -ne ($answered.Count/56) -or
            $s.skipPositive -ne 8-$knownPos -or $s.skipNegative+$s.skipPositive -ne $skips -or
            $s.decided+$skips -ne 56 -or $s.endToEndFn -ne 8-$hits -or $s.endToEndTn -ne 48-$s.fp -or
            $s.decidedPrecision -ne ($hits/$alerts.Count) -or $s.decidedRecall -ne ($hits/$knownPos) -or
            $s.decidedF1 -ne (2*$hits/($knownPos+$alerts.Count)) -or $s.overallRecall -ne ($hits/8) -or
            $s.endToEndF1 -ne (2*$hits/(8+$alerts.Count))) {throw "P17 metric drift $rule"}
    }
    ($m.Artifacts.Hash -join ',') + ',' + $m.ScoresHash
}
if ($hashes[0] -ne $hashes[1]) {throw 'Replay mismatch'}
'PASS P17 scores, evidence, debug equivalence and replay'
