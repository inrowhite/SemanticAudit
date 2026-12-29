# Run from the repository root with PowerShell 7.4+.
# Only the final scoring step reads the held-out labels.
#requires -Version 7.4
param([string]$Jar = 'target/semantic-audit-local.jar',
      [string]$Java = './.semantic-audit/tools/jdk21.0.13_1/bin/java.exe')
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$null = New-Item -ItemType Directory -Force target
foreach ($split in 'train','test') {
    & $Java -jar $Jar $split "fixtures/locks/$split" target/locks.db > "target/$split.jsonl"
}
& $Java -jar $Jar fit target/train.jsonl > target/model.json
& $Java -jar $Jar evaluate target/model.json target/test.jsonl > target/evaluation.json
$summary = "target/verification-$([guid]::NewGuid().ToString('N')).json"
& $Java -jar $Jar verify target/model.json target/test.jsonl 4096 target/proofs --summary $summary > target/verification.jsonl

$report = Get-Content target/evaluation.json -Raw | ConvertFrom-Json
$verified = Get-Content target/verification.jsonl | ForEach-Object { $_ | ConvertFrom-Json }
foreach ($mode in 'D','Proposed') {
    $report.baselines += [pscustomobject]@{
        mode = $mode
        results = @($verified | Where-Object mode -eq $mode)
    }
}
$labels = Import-Csv fixtures/locks/oracle/sites.csv
if ($labels.Count -ne 7) { throw 'Unexpected fixture size' }
function Get-RatioOrNull($numerator, $denominator) {
    if ($denominator -gt 0) { return $numerator / $denominator }
}
foreach ($baseline in $report.baselines) {
    $tp = $fp = $tn = $fn = $covered = 0
    foreach ($label in $labels) {
        $method = $label.trigger.Split('(')[0]
        $hits = @($baseline.results | Where-Object {
            $_.file -eq 'Counter.java' -and $_.line -eq [int]$label.line -and
            $_.caller.Contains("#$($label.method)(") -and $_.target.Contains("#$method(")
        })
        if ($hits.Count -ne 1) { throw "Expected one result on line $($label.line)" }
        $positive = $label.expected -eq 'witnessed_deviation'
        $alert = $hits[0].status -in 'missing_item','witnessed_deviation'
        if ($hits[0].status -in 'missing_item','cooccurs','witnessed_deviation','satisfied') { $covered++ }
        if ($positive) {
            if ($alert) { $tp++ } else { $fn++ }
        } else {
            if ($alert) { $fp++ } else { $tn++ }
        }
    }
    [pscustomobject]@{
        Mode = $baseline.mode
        Covered = $covered
        TP = $tp
        FP = $fp
        TN = $tn
        FN = $fn
        Precision = Get-RatioOrNull $tp ($tp+$fp)
        Recall = Get-RatioOrNull $tp ($tp+$fn)
        F1 = Get-RatioOrNull (2*$tp) (2*$tp+$fp+$fn)
        FPR = Get-RatioOrNull $fp ($fp+$tn)
    }
}
