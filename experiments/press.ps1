#requires -Version 7.4
param([string]$Jar = 'target/semantic-audit-local.jar',
      [string]$Java = './.semantic-audit/tools/jdk21.0.13_1/bin/java.exe')
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$null = New-Item -ItemType Directory -Force target/press
foreach ($split in 'train','test') {
    & $Java -jar $Jar $split "fixtures/press/$split" target/press/facts.db > "target/press/$split.jsonl"
}
& $Java -jar $Jar business-fit target/press/train.jsonl > target/press/model.json
& $Java -jar $Jar business-evaluate target/press/model.json target/press/test.jsonl > target/press/report.json

# The model and all predictions have been finalized before accessing the labels.
$report = Get-Content target/press/report.json -Raw | ConvertFrom-Json
$labels = Import-Csv fixtures/press/oracle/sites.csv
if ($labels.Count -ne 21) { throw 'Expected 21 labeled calls' }
function Get-PressRatio($numerator, $denominator) {
    if ($denominator -gt 0) { return [math]::Round($numerator / $denominator, 4) }
}
$metrics = foreach ($method in 'NAME','UNORDERED','EXACT','VECTOR','READ_KEY','NO_READ','NO_DIRECTION','ENHANCED') {
    $rows = @($report.results | Where-Object group -eq $method)
    if ($rows.Count -ne $labels.Count) { throw "Candidate count changed for $method" }
    foreach ($bucket in 'all','0','1') {
        $tp = $tn = $fp = $fn = $covered = 0
        foreach ($label in $labels) {
            if ($bucket -ne 'all' -and $label.frequency -ne $bucket) { continue }
            $hits = @($rows | Where-Object {
                $_.file -eq $label.file -and $_.line -eq [int]$label.line -and
                $_.target.Contains("#$($label.operation)(")
            })
            if ($hits.Count -ne 1 -or $hits[0].frequency -ne [int]$label.frequency) {
                throw "Unmatched site or frequency $($label.file) $($label.line)"
            }
            $alert = $hits[0].status -in 'witnessed_deviation','missing_item'
            if ($hits[0].status -in 'witnessed_deviation','satisfied','missing_item','cooccurs') { $covered++ }
            if ($label.expected -eq 'witnessed_deviation') {
                if ($alert) { $tp++ } else { $fn++ }
            } else {
                if ($alert) { $fp++ } else { $tn++ }
            }
        }
        [pscustomobject]@{
            Group=$method; Frequency=$bucket; Sites=($tp+$fp+$tn+$fn); Covered=$covered
            TP=$tp; FP=$fp; TN=$tn; FN=$fn
            Precision=Get-PressRatio $tp ($tp+$fp)
            Recall=Get-PressRatio $tp ($tp+$fn)
            F1=Get-PressRatio (2*$tp) (2*$tp+$fp+$fn)
            FPR=Get-PressRatio $fp ($fp+$tn)
        }
    }
}
$metrics | Export-Csv target/press/metrics.csv
$metrics
