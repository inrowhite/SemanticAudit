#requires -Version 7.4
param([Parameter(Mandatory)][string]$Root)
$ErrorActionPreference='Stop'
function Get-TransferName([string]$id) { $id.Split('#')[-1].Split('(')[0] }
function Get-TransferRate($n,$d) { if ($d -gt 0) { [math]::Round($n/$d,5) } }
$groups='A','B','C','EXACT','Proposed','NO_VERIFY','NO_READ','NO_DIRECTION','NO_SUMMARY'
$gold=Import-Csv "$Root/roles.csv"
$sites=@(Import-Csv "$Root/sites.csv" | Where-Object split -eq test)
if (@($sites | Where-Object truth -eq positive).Count -ne 144 -or
    @($sites | Where-Object truth -eq negative).Count -ne 108 -or
    @($sites | Where-Object truth -eq unknown).Count -ne 36) {throw 'Unexpected truth distribution'}
if ($sites.Count -ne 288 -or ($sites.caller | Sort-Object -Unique).Count -ne 288 -or $gold.Count -ne 184) {throw 'Invalid fixture size'}
$train=@{}
foreach ($item in $gold) { if ($item.split -eq 'train') {$train[$item.method]=$item.role} }
$model=Get-Content "$Root/model.json" -Raw | ConvertFrom-Json -AsHashtable
$cluster=@{}
foreach ($group in $groups) {
    $a=if ($group -in 'A','B','C') { $model.baselines | Where-Object {$_.roles.mode -eq $group} }
       elseif ($group -eq 'NO_VERIFY') {$model.variants.Proposed.associations}
       else {$model.variants[$group].associations}
    foreach ($pair in $a.roles.clusters.GetEnumerator()) {
        $labels=@($pair.Value | ForEach-Object { $train[(Get-TransferName $_)] } | Sort-Object -Unique)
        if (!$labels.Count -or !$labels[0]) {throw 'Missing training role'}
        $cluster["$group|$($pair.Key)"]=if ($labels.Count -eq 1) {$labels[0]} else {'mixed'}
    }
}
$assignments=foreach ($split in 'dev','test') {
    $report=Get-Content "$Root/$split.json" -Raw | ConvertFrom-Json -AsHashtable
    if ($report.modelHash -ne (Get-FileHash "$Root/model.json").Hash) {throw 'Model mismatch'}
    foreach ($group in $groups) {
        $map=@{}
        foreach ($pair in $report.roles[$group].GetEnumerator()) { $map[(Get-TransferName $pair.Key)]=$pair.Value }
        foreach ($item in $gold) {
            if ($item.split -ne $split) {continue}
            $p=$map[$item.method]
            if (!$p -and !($group -eq 'NO_SUMMARY' -and $item.variant -eq 'wrapped')) {throw "Missing assignment $group $($item.method)"}
            $actual=$cluster["$group|$($p.cluster)"]
            if ($p.cluster -and !$actual) {throw 'Unmapped cluster'}
            $bucket=if (!$actual) {'reject'} elseif ($p.score -lt 0.9) {'low'} else {'high'}
            [pscustomobject]@{Split=$split;Group=$group;Method=$item.method;Variant=$item.variant;Frequency=[int]$item.frequency
                Cluster=$p.cluster;Expected=$item.role;Actual=$actual;Correct=($actual -eq $item.role);Score=$p.score;Bin=$bucket;Reason=$p.reason}
        }
    }
}
$assignments | Export-Csv "$Root/assignments.csv"
# Post-hoc role reliability only. No score is passed back to the predictor.
$calibration=foreach ($group in $groups) {
    foreach ($bin in 'low','high') {
        $pool=@($assignments | Where-Object {$_.Group -eq $group -and $_.Bin -eq $bin -and $_.Frequency -eq 0})
        $dev=@($pool | Where-Object Split -eq dev)
        $test=@($pool | Where-Object Split -eq test)
        $correct=@($dev | Where-Object Correct).Count
        $hits=@($test | Where-Object Correct).Count
        $prob=if ($dev.Count) { ($correct+1)/($dev.Count+2) }
        $raw=0; $adjusted=0
        foreach ($row in $test) {
            $raw+=[math]::Pow($row.Score-[int]$row.Correct,2)
            $adjusted+=[math]::Pow($prob-[int]$row.Correct,2)
        }
        [pscustomobject]@{Group=$group;Bin=$bin;Dev=$dev.Count;DevCorrect=$correct;Reliability=$prob
            Test=$test.Count;TestCorrect=$hits;RawBrier=Get-TransferRate $raw $test.Count
            CalibratedBrier=if ($dev.Count) {Get-TransferRate $adjusted $test.Count}}
    }
}
$calibration | Export-Csv "$Root/calibration.csv"
$quality=foreach ($group in $groups) {
    $rows=@($assignments | Where-Object {$_.Group -eq $group -and $_.Split -eq 'test'})
    $same=0; $linked=0; $both=0; $opposite=0
    for ($i=0;$i -lt $rows.Count;$i++) {
        $left=$rows[$i]
        for ($j=0;$j -lt $i;$j++) {
            $right=$rows[$j]
            $match=$left.Expected -eq $right.Expected
            if ($match) {$same++}
            if ($left.Cluster -and $left.Cluster -eq $right.Cluster) {
                $linked++
                if ($match) {$both++}
                if ($left.Expected[-1] -ne $right.Expected[-1]) {$opposite++}
            }
        }
    }
    $chance=$same*$linked/($rows.Count*($rows.Count-1)/2)
    [pscustomobject]@{Group=$group;Total=$rows.Count;Assigned=@($rows|Where-Object Cluster).Count
        Correct=@($rows|Where-Object Correct).Count;PairF1=Get-TransferRate (2*$both) ($same+$linked)
        ARI=[math]::Round(($both-$chance)/(($same+$linked)/2-$chance),5)
        OppositeAmongLinked=Get-TransferRate $opposite $linked}
}
$quality | Export-Csv "$Root/quality.csv"
$groups+='D'
$index=@{}
foreach ($r in $report.sites) {
    $key="$($r.group)|$(Get-TransferName $r.caller)|$(Get-TransferName $r.target)"
    if ($index.ContainsKey($key)) {throw "Duplicate prediction $key"}
    $index[$key]=$r
}
$decisions=foreach ($group in $groups) {
    foreach ($s in $sites) {
        $key="$group|$($s.caller)|$($s.target)"
        $r=$index[$key]
        if (!$r -and !($group -eq 'NO_SUMMARY' -and $s.variant -eq 'wrapped')) {throw "Missing prediction $key"}
        if ($r -and $r.frequency -ne [int]$s.frequency) {throw "Frequency mismatch $key"}
        $decision=switch ($r.status) {
            {$_ -in 'witnessed_deviation','missing_item'} {'positive'}
            {$_ -in 'satisfied','cooccurs'} {'negative'}
            default {'unknown'}
        }
        [pscustomobject]@{Group=$group;Caller=$s.caller;Target=$s.target;Frequency=[int]$s.frequency
            Variant=$s.variant;Kind=$s.kind;Truth=$s.truth;Decision=$decision;Status=$r.status
            Reason=if (!$r) {'no_summary'} else {$r.reason}}
    }
}
$decisions | Export-Csv "$Root/decisions.csv"
$metrics=foreach ($group in $groups) {
    $rows=@($decisions | Where-Object Group -eq $group)
    foreach ($freq in 'all','0','1','2','8','1-5','6-20','rareSame','rareShift') {
        $part=switch ($freq) {
            '1-5' { $rows | Where-Object {$_.Frequency -ge 1 -and $_.Frequency -le 5} }
            '6-20' { $rows | Where-Object {$_.Frequency -ge 6 -and $_.Frequency -le 20} }
            rareSame { $rows | Where-Object {$_.Variant -in 'solo','duo'} }
            rareShift { $rows | Where-Object {$_.Variant -in 'singleShift','doubleShift'} }
            all { $rows }
            default { $rows | Where-Object {$_.Frequency -eq [int]$freq} }
        }
        $known=@($part | Where-Object Truth -ne unknown)
        $pos=@($known | Where-Object Truth -eq positive)
        $neg=@($known | Where-Object Truth -eq negative)
        $tp=@($pos | Where-Object Decision -eq positive).Count
        $fp=@($neg | Where-Object Decision -eq positive).Count
        $tn=@($neg | Where-Object Decision -eq negative).Count
        $covered=@($known | Where-Object Decision -ne unknown).Count
        $unsafe=@($part | Where-Object {$_.Truth -eq 'unknown' -and $_.Decision -ne 'unknown'}).Count
        [pscustomobject]@{Group=$group;Frequency=$freq;N=$known.Count;Covered=$covered;TP=$tp;FP=$fp;TN=$neg.Count-$fp;FN=$pos.Count-$tp
            Precision=Get-TransferRate $tp ($tp+$fp);Recall=Get-TransferRate $tp $pos.Count
            F1=Get-TransferRate (2*$tp) ($tp+$fp+$pos.Count);FPR=Get-TransferRate $fp $neg.Count
            DecidedTN=$tn;DecidedRecall=Get-TransferRate $tp ($covered-$tn-$fp)
            DecidedFPR=Get-TransferRate $fp ($fp+$tn);FalsePer1000=Get-TransferRate (1000*$fp) $known.Count
            Coverage=Get-TransferRate $covered $known.Count;UncertainDecided=$unsafe}
    }
}
$metrics | Export-Csv "$Root/metrics.csv"
$metrics | Where-Object Frequency -eq all
