#requires -Version 7.4
# Separate, read-only scoring process. No fitting, inference or threshold selection.
param([Parameter(Mandatory)][string]$Root,[Parameter(Mandatory)][string]$Out)
$ErrorActionPreference='Stop'
if (Test-Path -LiteralPath $Out) {throw 'Use a new scoring directory'}
$Root=(Get-Item -LiteralPath $Root).FullName
$required='model.json','dev.json','test.json'
$sealed=@{}
$manifest=Get-Item -LiteralPath "$Root/seal.json"
if ($manifest.LinkType) {throw 'Unexpected seal link'}
$sealHash=(Get-FileHash -LiteralPath $manifest.FullName).Hash
$seal=[Text.Json.JsonDocument]::Parse([string](Get-Content -LiteralPath $manifest.FullName -Raw))
try {
    $entries=@($seal.RootElement.EnumerateObject())
    if (@($entries|Where-Object Name -ceq 'hashes').Count -ne 1 -or
        @($entries|Where-Object Name -ceq 'version').Count -ne 1) {throw 'Missing or repeated seal header'}
    if ($seal.RootElement.GetProperty('version').GetInt32() -ne 1) {throw 'Invalid seal version'}
    foreach ($entry in $seal.RootElement.GetProperty('hashes').EnumerateObject()) {
        $name=$entry.Name
        if ($name -cnotmatch '\A[a-zA-Z0-9][a-zA-Z0-9_.-]*\z' -or $name.EndsWith('.') -or
            $name -eq 'seal.json' -or $sealed.ContainsKey($name)) {throw 'Invalid or repeated sealed filename'}
        $file=Get-Item -LiteralPath (Join-Path $Root $name)
        if ($file.PSIsContainer -or $file.LinkType -or $file.Name -cne $name) {throw 'Expected direct child file'}
        $digest=$entry.Value.GetString()
        if ($digest -notmatch '\A[0-9a-f]{64}\z' -or (Get-FileHash -LiteralPath $file.FullName).Hash -ne $digest) {
            throw "Seal mismatch $name"
        }
        $sealed.Add($name,$digest)
    }
} finally {$seal.Dispose()}
foreach ($name in $required) {if (!$sealed.ContainsKey($name)) {throw "Missing sealed input $name"}}
function Read-SealedReport($name) {
    $bytes=[IO.File]::ReadAllBytes((Join-Path $Root $name))
    if ([Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($bytes)) -ne $sealed[$name]) {
        throw "Changed input $name"
    }
    $raw=[Text.Encoding]::UTF8.GetString($bytes).TrimStart([char]0xfeff)
    $data=$raw|ConvertFrom-Json -AsHashtable -Depth 128
    if ($data.version -ne 1) {throw "Unsupported version $name"}
    $data
}

$learners='A','B','C','EXACT','Proposed','NO_VERIFY','NO_READ','NO_DIRECTION','NO_SUMMARY'
$groups=$learners+'D'
$unordered='A','B','C','NO_VERIFY'
$model=Read-SealedReport 'model.json'
$reports=@{}
foreach ($split in 'dev','test') {
    $report=Read-SealedReport "$split.json"
    if ($report.modelHash -ne $sealed['model.json'] -or $model.train -cne $report.train -or
        $report.test -notmatch '\A[0-9a-f]{64}\z' -or $report.roles.Count -ne $learners.Count) {throw "Unbound $split prediction"}
    $reports[$split]=$report
}
if (@($model.train,$reports.dev.test,$reports.test.test | Sort-Object -Unique).Count -ne 3) {throw 'Reused split'}
if ($sealHash -ne (Get-FileHash -LiteralPath $manifest.FullName).Hash) {throw 'Seal changed'}

# Truth becomes accessible here, only after every digest and prediction binding has passed.
$labels='fixtures/study/oracle'
$goldRoles=@(Import-Csv -LiteralPath "$labels/roles.csv")
$goldSites=@(Import-Csv -LiteralPath "$labels/sites.csv")
function Get-ShortName([string]$id) {
    if ($id -cnotmatch '^[^#]+#([^()]+)\(.*\)') {throw "Invalid study method ID $id"}
    $Matches[1]
}
function Get-Bucket([int]$n) {
    if ($n -eq 0) {'0'} elseif ($n -le 5) {'1-5'} elseif ($n -le 20) {'6-20'} else {'21+'}
}
function Get-Ratio($n,$d) {if ($d -gt 0) {$n/$d}}
$roleIndex=[Collections.Generic.Dictionary[string,object]]::new()
$siteIndex=[Collections.Generic.Dictionary[string,object]]::new()
foreach ($item in $goldRoles) {
    if ($item.split -cnotin 'train','dev','test' -or !$item.method -or !$item.family -or !$item.role -or
        $item.frequency -notmatch '^\d+$') {throw 'Invalid role label'}
    $roleIndex.Add("$($item.split)|$($item.method)",$item)
}
foreach ($item in $goldSites) {
    if ($item.split -eq 'train') {continue}
    $op=$roleIndex["$($item.split)|$($item.target)"]
    if (!$op -or !$item.caller -or $item.family -cne $op.family -or $item.truth -cnotin 'positive','negative','unknown' -or
        $item.frequency -cne $op.frequency) {throw "Invalid site label $($item.caller)"}
    $siteIndex.Add("$($item.split)|$($item.caller)|$($item.target)",$item)
}
$associations=@{}
foreach ($a in $model.baselines) {$associations.Add($a.roles.mode,$a)}
foreach ($entry in $model.variants.GetEnumerator()) {$associations.Add($entry.Key,$entry.Value.associations)}
$associations.Add('NO_VERIFY',$model.variants.Proposed.associations)
$frequencies=$associations.A.frequencies
$clusterRoles=[Collections.Generic.Dictionary[string,string]]::new()
$rules=@(foreach ($group in $learners) {
    $a=$associations[$group]
    if (!$a -or $a.minSupport -ne 3 -or $a.minConfidence -ne 0.8) {throw "Missing or incompatible learner $group"}
    $seen=[Collections.Generic.HashSet[string]]::new()
    foreach ($pair in $a.roles.clusters.GetEnumerator()) {
        $classes=[Collections.Generic.HashSet[string]]::new()
        foreach ($id in $pair.Value) {
            $method=Get-ShortName $id
            $train=$roleIndex["train|$method"]
            if (!$train -or !$seen.Add($method) -or [int]$train.frequency -ne [int]$frequencies[$id]) {
                throw "Unmapped or repeated training method $group $id"
            }
            $null=$classes.Add($train.role)
        }
        if (!$classes.Count) {throw 'Empty training cluster'}
        $actual=if ($classes.Count -eq 1) {@($classes)[0]} else {'mixed'}
        $clusterRoles.Add("$group|$($pair.Key)",$actual)
    }
    if ($seen.Count -ne @($goldRoles|Where-Object split -eq train).Count) {throw 'Training role population mismatch'}
    $items=if ($group -in $unordered) {$a.rules} else {$model.variants[$group].rules}
    $sequence=0
    foreach ($r in $items) {
        $unorderedRule=$group -in $unordered
        $hits=if ($unorderedRule) {$r.examples} else {$r.support}
        $misses=if ($unorderedRule) {$r.counterexamples} else {$r.violations}
        $gaps=if (!$unorderedRule) {$r.unknown}
        $accepted=$unorderedRule -or $r.accepted
        if ($r.eligible -le 0 -or $r.eligible -ne $hits.Count+$misses.Count+$gaps.Count -or
            ($unorderedRule -and $hits.Count -ne $r.support) -or [math]::Abs($hits.Count/$r.eligible-$r.confidence) -gt 1e-12 -or
            $accepted -ne ($hits.Count -ge 3 -and $r.confidence -ge 0.8)) {throw "Rule accounting mismatch $group"}
        $sequence++
        [pscustomobject]@{Group=$group;RuleId="$group-$sequence";Trigger=$r.trigger;Partner=($r.required ?? $r.partner)
            Policy=($r.policy ?? 'UNORDERED');Eligible=$r.eligible;Support=$hits.Count;Violations=$misses.Count;Unknown=$gaps.Count
            Confidence=$r.confidence;Accepted=$accepted;SupportedBy=$hits -join ';';ViolatedBy=$misses -join ';';UnknownBy=$gaps -join ';'}
    }
})
$acceptedByTrigger=[Collections.Generic.Dictionary[string,object]]::new()
foreach ($r in $rules) {
    $k="$($r.Group)|$($r.Trigger)"
    if ($r.Accepted) {$acceptedByTrigger[$k]=@($acceptedByTrigger[$k] | Where-Object {$_})+$r.RuleId}
}

$roleRows=[Collections.Generic.List[object]]::new()
$siteRows=[Collections.Generic.List[object]]::new()
$otherRows=[Collections.Generic.List[object]]::new()
foreach ($split in 'dev','test') {
    $report=$reports[$split]
    $expectedRoles=@($goldRoles|Where-Object split -eq $split)
    $expectedSites=@($goldSites|Where-Object split -eq $split)
    if (!$expectedRoles.Count -or !$expectedSites.Count) {throw "Empty evaluation split $split"}
    foreach ($group in $learners) {
        $map=$report.roles[$group]
        if (!$map) {throw "Assignment count mismatch $split $group"}
        $seen=[Collections.Generic.HashSet[string]]::new()
        foreach ($pair in $map.GetEnumerator()) {
            $id=$pair.Key
            $method=Get-ShortName $id
            $label=$roleIndex["$split|$method"]
            if (!$label -or !$seen.Add($method) -or [int]$frequencies[$id] -ne [int]$label.frequency) {
                throw "Unexpected role or frequency $split $group $id"
            }
            $p=$pair.Value
            $actual=$clusterRoles["$group|$($p.cluster)"]
            if ($p.cluster -and !$actual) {throw 'Unknown predicted cluster'}
            $result=if ($label.role -ceq 'unknown') {'unknown_label'} elseif (!$p.cluster) {'abstained'}
                elseif ($label.role -ceq $actual) {'correct'} else {'wrong'}
            $roleRows.Add([pscustomobject]@{Split=$split;Group=$group;Family=$label.family;Variant=$label.variant;Method=$method
                Signature=$id;Frequency=[int]$label.frequency;Bucket=Get-Bucket $label.frequency;Truth=$label.role;Actual=$actual
                Result=$result;Cluster=$p.cluster;Score=$p.score;Reason=$p.reason})
        }
        foreach ($label in $expectedRoles) {
            if ($seen.Contains($label.method)) {continue}
            if ($group -ne 'NO_SUMMARY' -or $label.variant -ne 'wrapped') {throw "Missing assignment $split $group $($label.method)"}
            $full=$roleRows | Where-Object {$_.Split -eq $split -and $_.Group -eq 'Proposed' -and $_.Method -ceq $label.method}
            $roleRows.Add([pscustomobject]@{Split=$split;Group=$group;Family=$label.family;Variant=$label.variant;Method=$label.method
                Signature=$full.Signature;Frequency=[int]$label.frequency;Bucket=Get-Bucket $label.frequency;Truth=$label.role;Actual=$null
                Result=if ($label.role -eq 'unknown') {'unknown_label'} else {'abstained'}
                Cluster=$null;Score=$null;Reason='no_summary'})
        }
    }
    $seen=[Collections.Generic.HashSet[string]]::new()
    $keys=[Collections.Generic.HashSet[string]]::new()
    foreach ($p in $report.sites) {
        $group=$p.group
        $caller=Get-ShortName $p.caller
        $target=Get-ShortName $p.target
        $key="$group|$caller|$target"
        if ($group -cnotin $groups -or !$seen.Add($key) -or $p.line -lt 1 -or
            $p.frequency -ne [int]$frequencies[$p.target]) {throw "Unexpected or repeated prediction $split $key"}
        $label=$siteIndex["$split|$caller|$target"]
        if (!$label) {
            # Transfer emits reverse calls too, while D enumerates the positive-direction universe.
            if ($group -eq 'D' -or !$roleIndex.ContainsKey("$split|$target")) {throw "Unlabeled positive trigger $split $key"}
            $otherRows.Add([pscustomobject]@{Split=$split;Group=$group;Caller=$p.caller;Target=$p.target;Line=$p.line})
            continue
        }
        $null=$keys.Add($key)
        if ($p.frequency -ne [int]$label.frequency) {throw "Site frequency mismatch $split $key"}
        if ($group -ne 'D' -and (!$report.roles[$group].Contains($p.target) -or
            $report.roles[$group][$p.target].cluster -cne $p.cluster)) {throw "Site assignment mismatch $split $key"}
        $decision=switch -CaseSensitive ($p.status) {
            {$_ -cin 'witnessed_deviation','missing_item'} {'positive'}
            {$_ -cin 'satisfied','cooccurs'} {'negative'}
            {$_ -cin 'abstained','unassigned','no_rule','unknown'} {'unknown'}
            default {throw "Invalid status $split $key"}
        }
        $candidates=$acceptedByTrigger["$group|$($p.cluster)"]
        $applicable=if ($group -ne 'D') {
            if ($group -in $unordered) {$candidates.Count -gt 0} else {$candidates.Count -eq 1}
        }
        if ($group -ne 'D' -and $applicable -ne ($p.status -notin 'abstained','no_rule','unassigned')) {
            throw "Rule applicability mismatch $split $key"
        }
        $result=if ($label.truth -eq 'unknown') {'unknown_label'} elseif ($decision -eq 'unknown') {'abstained'}
            elseif ($decision -eq $label.truth) {'correct'} elseif ($decision -eq 'positive') {'false_positive'} else {'false_negative'}
        $siteRows.Add([pscustomobject]@{Split=$split;Group=$group;Family=$label.family;Variant=$label.variant;Kind=$label.kind
            Caller=$caller;Target=$target;Line=$p.line;CallerId=$p.caller;TargetId=$p.target;Frequency=$p.frequency
            Bucket=Get-Bucket $p.frequency;Truth=$label.truth;Decision=$decision;Result=$result;Status=$p.status;Reason=$p.reason
            Cluster=$p.cluster;Applicable=$applicable;CandidateRules=$candidates -join ';';Review=($decision -ne 'negative')
            Path=$p.proof.path -join ' -> ';Gaps=$p.proof.gaps -join ';'})
    }
    foreach ($label in $expectedSites) {
        $key="NO_SUMMARY|$($label.caller)|$($label.target)"
        if ($label.variant -ne 'wrapped' -or $keys.Contains($key)) {continue}
        $base=$siteRows | Where-Object {$_.Split -eq $split -and $_.Group -eq 'D' -and $_.Caller -ceq $label.caller -and $_.Target -ceq $label.target}
        if (!$base) {throw 'No contract location for wrapper'}
        $null=$keys.Add($key)
        $siteRows.Add([pscustomobject]@{Split=$split;Group='NO_SUMMARY';Family=$label.family;Variant=$label.variant;Kind=$label.kind
            Caller=$label.caller;Target=$label.target;Line=$base.Line;CallerId=$base.CallerId;TargetId=$base.TargetId;Frequency=$base.Frequency
            Bucket=$base.Bucket;Truth=$label.truth;Decision='unknown';Result=if ($label.truth -eq 'unknown') {'unknown_label'} else {'abstained'}
            Status='abstained';Reason='no_summary';Cluster=$null;Applicable=$false;CandidateRules='';Review=$true;Path='';Gaps=''})
    }
    if ($keys.Count -ne $groups.Count*$expectedSites.Count) {throw "Missing site predictions $split"}
}

function Measure-StudyGroup($split,$group,$scope,$value,$roles,$sites) {
    $known=@($sites|Where-Object Truth -ne unknown)
    $positive=@($known|Where-Object Truth -eq positive)
    $negative=@($known|Where-Object Truth -eq negative)
    $tp=@($positive|Where-Object Decision -eq positive).Count
    $fn=@($positive|Where-Object Decision -eq negative).Count
    $fp=@($negative|Where-Object Decision -eq positive).Count
    $tn=@($negative|Where-Object Decision -eq negative).Count
    $covered=$tp+$fn+$fp+$tn
    $missed=$positive.Count-$tp
    $quiet=$negative.Count-$fp
    $metrics=[ordered]@{
        Split=$split;Group=$group;Scope=$scope;Value=$value
        Roles=$null;UnknownRoles=$null;KnownRoles=$null;RoleCorrect=$null;RoleWrong=$null;RoleAbstained=$null
        RoleAccuracy=$null;RoleCoverage=$null;RoleDecidedAccuracy=$null
        ApplicableSites=$null;ApplicableRules=$null;RuleIds=$null;RuleSupport=$null;RuleEligible=$null;RuleUnknown=$null;RuleViolations=$null
        Sites=$sites.Count;Known=$known.Count;UnknownLabels=$sites.Count-$known.Count
        UnknownDecided=@($sites|Where-Object {$_.Truth -eq 'unknown' -and $_.Decision -ne 'unknown'}).Count
        Decided=$covered;Abstained=$known.Count-$covered;SkipPositive=$missed-$fn;SkipNegative=$quiet-$tn
        Coverage=Get-Ratio $covered $known.Count
        DecidedTP=$tp;DecidedFP=$fp;DecidedTN=$tn;DecidedFN=$fn
        DecidedPrecision=Get-Ratio $tp ($tp+$fp);DecidedRecall=Get-Ratio $tp ($tp+$fn)
        DecidedF1=Get-Ratio (2*$tp) (2*$tp+$fp+$fn);DecidedFPR=Get-Ratio $fp ($fp+$tn)
        TP=$tp;FP=$fp;TN=$quiet;FN=$missed
        Precision=Get-Ratio $tp ($tp+$fp);Recall=Get-Ratio $tp $positive.Count
        F1=Get-Ratio (2*$tp) (2*$tp+$fp+$missed);FPR=Get-Ratio $fp $negative.Count
        FalsePer1000=Get-Ratio (1000*$fp) $known.Count
        Alerts=@($sites|Where-Object Decision -eq positive).Count
        Undecided=@($sites|Where-Object Decision -eq unknown).Count
        ReviewSites=@($sites|Where-Object Review).Count
    }
    if ($group -ne 'D') {
        $metrics.Roles=$roles.Count
        $metrics.UnknownRoles=@($roles|Where-Object Result -eq unknown_label).Count
        $metrics.KnownRoles=$roles.Count-$metrics.UnknownRoles
        $metrics.RoleCorrect=@($roles|Where-Object Result -eq correct).Count
        $metrics.RoleWrong=@($roles|Where-Object Result -eq wrong).Count
        $assigned=$metrics.RoleCorrect+$metrics.RoleWrong
        $metrics.RoleAbstained=$metrics.KnownRoles-$assigned
        $metrics.RoleAccuracy=Get-Ratio $metrics.RoleCorrect $metrics.KnownRoles
        $metrics.RoleCoverage=Get-Ratio $assigned $metrics.KnownRoles
        $metrics.RoleDecidedAccuracy=Get-Ratio $metrics.RoleCorrect $assigned
        # Count each distinct applicable training rule once per slice. The support unit is a (rule, caller) pair.
        $applicable=@($sites | Where-Object Applicable)
        $ids=@($applicable | ForEach-Object {$_.CandidateRules.Split(';')} | Sort-Object -Unique)
        $used=@($rules | Where-Object {$_.RuleId -in $ids})
        $metrics.ApplicableSites=$applicable.Count
        $metrics.ApplicableRules=$used.Count
        $metrics.RuleIds=$ids -join ';'
        foreach ($field in 'Support','Eligible','Unknown','Violations') {
            $metrics["Rule$field"]=[long]($used|Measure-Object -Property $field -Sum).Sum
        }
    }
    [pscustomobject]$metrics
}
$metrics=@(foreach ($split in 'dev','test') {
    $families=@($goldRoles|Where-Object split -eq $split|ForEach-Object family|Sort-Object -Unique)
    foreach ($group in $groups) {
        $roles=@($roleRows | Where-Object {$_.Split -eq $split -and $_.Group -eq $group})
        $sites=@($siteRows | Where-Object {$_.Split -eq $split -and $_.Group -eq $group})
        Measure-StudyGroup $split $group all all $roles $sites
        foreach ($family in $families) {
            Measure-StudyGroup $split $group family $family @($roles|Where-Object Family -eq $family) @($sites|Where-Object Family -eq $family)
        }
        foreach ($bucket in '0','1-5','6-20','21+') {
            Measure-StudyGroup $split $group frequency $bucket @($roles|Where-Object Bucket -eq $bucket) @($sites|Where-Object Bucket -eq $bucket)
        }
    }
})
$failures=@(
    foreach ($r in $roleRows|Where-Object Result -ne correct) {
        [pscustomobject]@{Split=$r.Split;Group=$r.Group;Family=$r.Family;Bucket=$r.Bucket;Unit='method_role'
            Id=$r.Signature;Truth=$r.Truth;Prediction=$r.Actual;Result=$r.Result;Reason=$r.Reason}
    }
    foreach ($r in $siteRows|Where-Object Result -ne correct) {
        [pscustomobject]@{Split=$r.Split;Group=$r.Group;Family=$r.Family;Bucket=$r.Bucket;Unit='site'
            Id="$($r.CallerId)|$($r.TargetId)";Truth=$r.Truth;Prediction=$r.Decision;Result=$r.Result;Reason=$r.Reason}
    }
)
$zero=@($metrics|Where-Object {$_.Split -eq 'test' -and $_.Scope -eq 'frequency' -and $_.Value -eq '0'})
$proposed=$zero|Where-Object Group -eq Proposed
$exact=$zero|Where-Object Group -eq EXACT
$noVerify=$zero|Where-Object Group -eq NO_VERIFY
$misleading=@($roleRows|Where-Object {$_.Split -eq 'test' -and $_.Group -eq 'Proposed' -and
    $_.Variant -eq 'misleading' -and $_.Result -ne 'unknown_label'})
$correct=@($misleading|Where-Object Result -eq correct).Count
$hypotheses=[ordered]@{
    H1=if ($null -ne $proposed.Recall) {$proposed.Recall -gt $exact.Recall -and $proposed.FalsePer1000 -le $exact.FalsePer1000}
    H2=if ($null -ne $proposed.FPR) {$proposed.FPR -lt $noVerify.FPR -and $proposed.Coverage -ge $noVerify.Coverage}
    H3=if ($misleading.Count) {$correct/$misleading.Count -ge 0.8}
    MisleadingKnown=$misleading.Count;MisleadingCorrect=$correct
}
$null=New-Item -ItemType Directory -Path $Out
$files=[ordered]@{}
foreach ($name in 'roles','rules','sites','excluded','metrics','failures') {
    $rows=switch ($name) {roles {$roleRows} rules {$rules} sites {$siteRows} excluded {$otherRows} metrics {$metrics} failures {$failures}}
    $path=Join-Path $Out "$name.csv"
    $rows|Export-Csv -LiteralPath $path
    $files["$name.csv"]=(Get-FileHash -LiteralPath $path).Hash
}
$summary=[ordered]@{
    Version=1;Seal=$sealHash;Model=$sealed['model.json'];Dev=$sealed['dev.json'];Test=$sealed['test.json']
    RolesHash=(Get-FileHash -LiteralPath "$labels/roles.csv").Hash;SitesHash=(Get-FileHash -LiteralPath "$labels/sites.csv").Hash
    Scorer=(Get-FileHash -LiteralPath $PSCommandPath).Hash;PowerShell=$PSVersionTable.PSVersion.ToString()
    ManualReviewMinutes=$null;ReviewProxy='alert_or_undecided_including_unknown_labels'
    RoleUnit='method';RuleUnit='rule_caller';SiteUnit='positive_direction_call';ContractRolesAndRules='not_applicable'
    Hypotheses=$hypotheses;Files=$files;Metrics=$metrics
}
$summary|ConvertTo-Json -Depth 8|Set-Content -LiteralPath (Join-Path $Out 'summary.json')
[pscustomobject]$hypotheses

