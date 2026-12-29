function Compare-Context($a,$b) {
    if (!$a.Count -or !$b.Count) {return 'missing'}
    if ($a.Count -gt 1 -or $b.Count -gt 1) {return 'multiple'}
    if ($a[0] -ceq $b[0]) {return 'shared'}
    return 'separate'
}
function Get-ContextPredictions($contexts,$edges,$writes,$pairs) {
foreach ($scenario in $contexts.Keys | Sort-Object) {
    $subset=@($edges | Where-Object Scenario -eq $scenario)
    if ($subset.Count -ne $contexts[$scenario]) {throw "Edge count $scenario"}
    $index=@{}
    foreach ($id in $writes.Keys) {
        $index[$id]=@($subset | Where-Object Target -CEQ $id | Select-Object -ExpandProperty Caller -Unique)
    }
    foreach ($p in $pairs) {
        $a=$writes[$p.Left]; $b=$writes[$p.Right]
        if (!$a -or !$b -or $a.Family -eq $b.Family) {throw 'Invalid pair'}
        $shape=$a.Shape -ceq $b.Shape
        $exact=$shape -and $a.Vector -ceq $b.Vector
        if ($shape -ne [bool]::Parse($p.Shape) -or $exact -ne [bool]::Parse($p.Exact)) {throw 'Baseline drift'}
        $reason=if ($shape) {Compare-Context $index[$p.Left] $index[$p.Right]} else {'direction'}
        $decision=switch ($reason) {
            shared {'yes'}
            separate {'no'}
            direction {'no'}
            default {'skip'}
        }
        $lex=if ($exact) {'yes'} else {'no'}
        [pscustomobject]@{Scenario=$scenario;Left=$p.Left;Right=$p.Right;Reason=$reason
            Shape=if ($shape) {'yes'} else {'no'}
            Exact=$lex;Context=$decision
            Fallback=if ($decision -eq 'skip') {$lex} else {$decision}
            Consensus=if ($decision -eq $lex) {$lex} else {'skip'}}
    }
}
}

function Get-Ratio($n,$d) {if ($d) {$n/$d}}
function Get-ContextScores($contexts,$predictions,$positiveCount) {
foreach ($scenario in $contexts.Keys | Sort-Object) {
    $all=@($predictions | Where-Object Scenario -eq $scenario)
    foreach ($scope in 'All','SameDirection') {
        $rows=@(if ($scope -eq 'All') {$all} else {$all | Where-Object Shape -eq yes})
        foreach ($rule in 'Shape','Exact','Context','Fallback','Consensus') {
            $tp=$fp=$tn=$fn=$skipPos=$skipNeg=$unknown=0
            foreach ($row in $rows) {
                if ($row.$rule -cnotin 'yes','no','skip') {throw 'Invalid decision'}
                if ($row.Truth -isnot [bool]) {
                    if ($row.Truth -ceq 'unknown') {$unknown++; continue}
                    throw 'Expected boolean or explicit unknown label'
                }
                switch ($row.$rule) {
                    yes {if ($row.Truth) {$tp++} else {$fp++}}
                    no {if ($row.Truth) {$fn++} else {$tn++}}
                    skip {if ($row.Truth) {$skipPos++} else {$skipNeg++}}
                    default {throw 'Invalid decision'}
                }
            }
            $n=$tp+$fp+$tn+$fn
            $known=$n+$skipPos+$skipNeg
            if ($known+$unknown -ne $rows.Count) {throw 'Pair count drift'}
            if ($tp+$fn+$skipPos -ne $positiveCount) {throw 'Positive count drift'}
            [pscustomobject]@{Scenario=$scenario;Scope=$scope;Rule=$rule;TP=$tp;FP=$fp;TN=$tn;FN=$fn
                SkipPositive=$skipPos;SkipNegative=$skipNeg;Decided=$n;Coverage=Get-Ratio $n $known
                Accuracy=Get-Ratio ($tp+$tn) $n
                Precision=Get-Ratio $tp ($tp+$fp)
                Recall=Get-Ratio $tp ($tp+$fn)
                OverallRecall=Get-Ratio $tp $positiveCount
                F1=Get-Ratio (2*$tp) (2*$tp+$fp+$fn)
                Known=$known;UnknownLabels=$unknown
                DecidedF1=Get-Ratio (2*$tp) (2*$tp+$fp+$fn)
                EndToEndFN=$fn+$skipPos;EndToEndTN=$tn+$skipNeg
                EndToEndF1=Get-Ratio (2*$tp) (2*$tp+$fp+$fn+$skipPos)}
        }
    }
}
}
