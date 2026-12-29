#requires -Version 7.4
# This adapter runs only after prediction, replay and the existing independent scoring step.
param([Parameter(Mandatory)][string]$Root, [ValidateSet('p9','p10')][string]$Kind)
$ErrorActionPreference='Stop'
$model=Get-Content "$Root/model.json" -Raw | ConvertFrom-Json -AsHashtable
$decisions=Import-Csv "$Root/decisions.csv"
$rows=foreach($d in $decisions){
    if($Kind -eq 'p9'){
        $id="$($d.Caller)/$($d.Target)"
        $truth=$d.Truth
        $decision=$d.Decision
    } else {
        $id="$($d.Caller)/$($d.Index)"
        $truth=switch($d.Truth){witnessed_deviation {'positive'} satisfied {'negative'} unknown {'unknown'} default {throw 'Invalid truth'}}
        $decision=switch($d.Prediction){witnessed_deviation {'positive'} satisfied {'negative'} default {'unknown'}}
    }
    [ordered]@{group=$d.Group;id=$id;truth=$truth;decision=$decision;reason=$d.Reason}
}
$rules=[ordered]@{}
function Get-SupportRows($items){
    foreach($r in $items){
        if($r.required){
            $n=$r.support; $bad=$r.counterexamples.Count; $u=0; $ok=$true
        } else {
            $n=$r.support.Count; $bad=$r.violations.Count; $u=$r.unknown.Count; $ok=$r.accepted
        }
        if($r.eligible -ne ($n+$bad+$u)){throw 'Incomplete rule evidence'}
        [ordered]@{trigger=$r.trigger;partner=($r.partner ?? $r.required);policy=($r.policy ?? 'UNORDERED')
            eligible=$r.eligible;support=$n;violations=$bad;unknown=$u;accepted=$ok}
    }
}
if($Kind -eq 'p9'){
    foreach($b in $model.baselines){$rules[$b.roles.mode]=@(Get-SupportRows $b.rules)}
    foreach($variant in $model.variants.GetEnumerator()){$rules[$variant.Key]=@(Get-SupportRows $variant.Value.rules)}
    $rules['NO_VERIFY']=@(Get-SupportRows $model.variants.Proposed.associations.rules)
} else {
    $rules['shared']=@(Get-SupportRows $model.model.rules)
}
$roles=if($Kind -eq 'p9'){
    foreach($r in Import-Csv "$Root/quality.csv"){
        [ordered]@{group=$r.Group;total=[int]$r.Total;assigned=[int]$r.Assigned;correct=[int]$r.Correct}
    }
}
[ordered]@{version=1;kind=$Kind+'_scores';unit='site';modelHash=(Get-FileHash "$Root/model.json").Hash
    predictionHash=(Get-FileHash "$Root/test.json").Hash;rows=@($rows);rules=$rules;roles=@($roles)
} | ConvertTo-Json -Depth 12 -Compress | Set-Content "$Root/scores.json"
