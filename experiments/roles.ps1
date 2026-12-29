#requires -Version 7.4
param([string]$Jar = 'target/semantic-audit-local.jar',
      [string]$Java = './.semantic-audit/tools/jdk21.0.13_1/bin/java.exe')
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$null = New-Item -ItemType Directory -Force target/roles
& $Java -jar $Jar train fixtures/roles/train target/roles/facts.db > target/roles/train.jsonl
& $Java -jar $Jar business-fit target/roles/train.jsonl > target/roles/model.json
foreach ($part in 'dev','test') {
    & $Java -jar $Jar test "fixtures/roles/$part" target/roles/facts.db > "target/roles/$part.jsonl"
    & $Java -jar $Jar business-evaluate target/roles/model.json "target/roles/$part.jsonl" > "target/roles/$part.json"
}

# Read gold labels only after all predictions are complete.
$gold = Import-Csv fixtures/roles/oracle/roles.csv
$sites = Import-Csv fixtures/roles/oracle/sites.csv
$model = Get-Content target/roles/model.json -Raw | ConvertFrom-Json -AsHashtable
function Get-RoleGold([string]$split, [string]$id) {
    $key = $id.Split('(')[0].Split('.')[-1]
    $matchesGold = @($gold | Where-Object { $_.split -ceq $split -and "$($_.owner)#$($_.method)" -ceq $key })
    if ($matchesGold.Count -ne 1) { throw "No unique label for $split $id" }
    return $matchesGold[0].role
}
function Get-RoleRatio($n, $d) { if ($d -gt 0) { [math]::Round($n / $d, 4) } }
$metrics = foreach ($part in 'dev','test') {
    $report = Get-Content "target/roles/$part.json" -Raw | ConvertFrom-Json
    if ($report.modelHash -ne (Get-FileHash target/roles/model.json).Hash) { throw 'Wrong frozen model' }
    foreach ($variant in $model.groups) {
        $group = $variant.group
        $clusters = $variant.associations.roles.clusters
        $rows = @($report.roles | Where-Object group -eq $group)
        if ($rows.Count -ne @($gold | Where-Object split -eq $part).Count) { throw "Role count mismatch $part $group" }
        $correct = $covered = $rejected = $unseen = 0
        $known = @(foreach ($row in $rows) {
            $label = Get-RoleGold $part $row.id
            if ($label -eq 'unknown') {
                $unseen++
                if (!$row.cluster) { $rejected++ }
                continue
            }
            if ($row.cluster) {
                $covered++
                $members = @($clusters[$row.cluster] | ForEach-Object { Get-RoleGold train $_ } | Sort-Object -Unique)
                if ($members.Count -eq 1 -and $members[0] -eq $label) { $correct++ }
            }
            [pscustomobject]@{ Gold=$label; Cluster=$row.cluster }
        })
        $tp = $fp = $fn = $opposites = $merged = 0
        for ($i=0; $i -lt $known.Count; $i++) {
            for ($j=0; $j -lt $i; $j++) {
                $a = $known[$i]; $b = $known[$j]
                $same = $a.Cluster -and $a.Cluster -ceq $b.Cluster
                if ($a.Gold -eq $b.Gold) {
                    if ($same) { $tp++ } else { $fn++ }
                } else {
                    if ($same) { $fp++ }
                    if ($a.Gold.TrimEnd('+','-') -eq $b.Gold.TrimEnd('+','-')) {
                        $opposites++
                        if ($same) { $merged++ }
                    }
                }
            }
        }
        $pairs = $known.Count * ($known.Count-1) / 2
        $expected = ($tp+$fn) * ($tp+$fp) / $pairs
        $denominator = (2*$tp+$fn+$fp)/2 - $expected
        [pscustomobject]@{
            Split=$part; Group=$group; Known=$known.Count; Covered=$covered; Correct=$correct
            UnknownRejected=$rejected; UnknownTotal=$unseen; OppositeMerged=$merged; OppositePairs=$opposites
            PairF1=Get-RoleRatio (2*$tp) (2*$tp+$fp+$fn)
            ARI=if ($denominator -gt 0) { [math]::Round(($tp-$expected)/$denominator,4) }
        }
    }
}
$metrics | Export-Csv target/roles/metrics.csv
$metrics
$test = Get-Content target/roles/test.json -Raw | ConvertFrom-Json
$pathMetrics = foreach ($group in ($test.results.group | Sort-Object -Unique)) {
    $rows = @($test.results | Where-Object group -eq $group)
    if ($rows.Count -ne $sites.Count) { throw "Site count mismatch $group" }
    $tp = $fp = $tn = $fn = $covered = 0
    foreach ($site in $sites) {
        $row = @($rows | Where-Object {
            $_.caller.Contains(".$($site.owner)#$($site.caller)(") -and $_.target.Contains("#$($site.operation)(")
        })
        if ($row.Count -ne 1) { throw "No unique site $site" }
        $alarm = $row[0].status -in 'witnessed_deviation','missing_item'
        if ($row[0].status -in 'witnessed_deviation','satisfied','cooccurs','missing_item') { $covered++ }
        if ($site.status -eq 'witnessed_deviation') {
            if ($alarm) { $tp++ } else { $fn++ }
        } else {
            if ($alarm) { $fp++ } else { $tn++ }
        }
    }
    [pscustomobject]@{Group=$group; Sites=$sites.Count; Covered=$covered; TP=$tp; FP=$fp; TN=$tn; FN=$fn
        Recall=Get-RoleRatio $tp ($tp+$fn); F1=Get-RoleRatio (2*$tp) (2*$tp+$fp+$fn)}
}
$pathMetrics | Export-Csv target/roles/sites.csv
