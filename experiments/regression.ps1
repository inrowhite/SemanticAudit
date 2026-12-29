#requires -Version 7.4
# Internal second half of build.ps1. Never run this against the original target.
param([Parameter(Mandatory)][string]$Jdk,[Parameter(Mandatory)][string]$Jar)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$root=(Get-Location).Path
if($root -ne (Split-Path $PSScriptRoot) -or $root -notmatch '[/\\]target[/\\]p23[/\\][\w-]+[/\\]main$' -or
   !(Test-Path runtime.log) -or !(Test-Path junit.csv) -or (Test-Path steps.csv) -or
   (Get-ChildItem target -Recurse -File -Filter latest.json) -or (Test-Path target/quality)){
    throw 'Use ./experiments/build.ps1 -Regression from the repository root for a fresh isolated run'
}
$java=Join-Path $Jdk bin/java
$hash=(Get-FileHash $Jar).Hash
function Invoke-RegressionStep([string]$name,[hashtable]$options=@{},[string]$step=$name){
    Write-Host "Running $step"
    $options.Jar=$Jar
    if($name -in 'locks','press','roles','p9','p10','scale'){$options.Java=$java}else{$options.Jdk=$Jdk}
    $status='failed'
    $begin=Get-Date
    try {
        $rows=@(& "./experiments/$name.ps1" @options 2> "$step.log" 6> "$step.host.log")
        if(!$rows.Count){throw "No results for $name"}
        if($name -like '*-test'){
            $rows|Add-Content "$step.log"
            if(!($rows -match '^PASS ')){throw "Missing PASS for $name"}
        }else{$rows|Export-Csv "$step.csv"}
        if((Get-FileHash $Jar).Hash -ne $hash){throw "JAR changed during $step"}
        $status='completed'
    } finally {
        [pscustomobject]@{Name=$step;Start=$begin.ToString('o');End=(Get-Date).ToString('o')
            Status=$status;Engine=$hash}|Export-Csv steps.csv -Append
    }
}
Invoke-RegressionStep package-test @{Out="$root/standalone"}
$dist=Get-Content standalone/result.json -Raw|ConvertFrom-Json
if($dist.status -ne 'PASS' -or $dist.sha256 -ne $hash -or $dist.commands -lt 38 -or
    $dist.release -cne ([xml](Get-Content pom.xml -Raw)).project.version){throw 'Independent distribution check failed'}
foreach($name in 'locks','press','roles','web','p9','p10','p17-test','p18-test','p19-test','p20-test','p22-test'){
    Invoke-RegressionStep $name
}
foreach($mode in 'D','Proposed'){
    $group=@(Import-Csv locks.csv|Where-Object Mode -eq $mode)
    if($group.Count -ne 1 -or $group[0].Covered -ne 7 -or $group[0].TP -ne 4 -or $group[0].TN -ne 3 -or
        $group[0].FP -ne 0 -or $group[0].FN -ne 0){throw "Lock scores $mode"}
}
foreach($group in 'VECTOR','EXACT'){
    $business=@(Import-Csv press.csv|Where-Object {$_.Group -eq $group -and $_.Frequency -eq 'all'})
    if($business.Count -ne 1 -or $business[0].Sites -ne 21 -or $business[0].TP -ne 9 -or
        $business[0].FN -ne 1 -or $business[0].FP -ne 0){throw "Business scores $group"}
}
$roles=@(Import-Csv roles.csv|Where-Object {$_.Group -eq 'ENHANCED' -and $_.Split -eq 'test'})
if($roles.Count -ne 1 -or $roles[0].Known -ne 18 -or $roles[0].Correct -ne 16){throw 'Role scores'}
$web=@(Import-Csv web.csv)
$review=@(Import-Csv target/web/review.csv)
if($web.Count -ne 8 -or @($web|Where-Object Matched -ne 'True').Count -or $review.Count -ne 1 -or
    $review[0].Reason -ne 'method_configuration_unknown'){throw 'Web comparison'}
$study=@(Import-Csv target/study-checks/*/score1/metrics.csv)
$explicit=@($study|Where-Object {$_.Group -eq 'D' -and $_.Split -eq 'test' -and $_.Scope -eq 'all'})
if($explicit.Count -ne 1 -or $explicit[0].TP -ne 11 -or $explicit[0].FN -ne 1 -or
    $explicit[0].TN -ne 8 -or $explicit[0].FP -ne 0){throw 'P22 explicit contract drift'}
$test=@($study|Where-Object {$_.Group -eq 'Proposed' -and $_.Split -eq 'test' -and $_.Scope -eq 'all'})
if($study.Count -ne 210 -or $test.Count -ne 1 -or $test[0].Known -ne 20 -or $test[0].TP -ne 11 -or
    $test[0].FP -ne 0 -or $test[0].FN -ne 1 -or $test[0].UnknownLabels -ne 3 -or
    $test[0].KnownRoles -ne 18 -or $test[0].RoleCorrect -ne 12 -or
    $test[0].RoleWrong -ne 4 -or $test[0].RoleAbstained -ne 2){throw 'P22 holdout drift'}
foreach($size in 1,5){
    Invoke-RegressionStep scale @{Modules=10;Files=2;Methods=3;Runs=1;GroupSize=$size} "scale-$size"
}
Invoke-RegressionStep p11
Invoke-RegressionStep p13 @{Runs=2}
Invoke-RegressionStep p14
Invoke-RegressionStep p15
Invoke-RegressionStep p16-test
if((Import-Csv p11.csv).Count -ne 9 -or (Import-Csv p13.csv).Count -ne 4){throw 'Archive matrix'}
$matrix=Import-Csv p14.csv
if($matrix.Count -ne 12 -or @($matrix|Where-Object Matches -ne 9).Count){throw 'P14 matrix'}
$scaled=Import-Csv p15.csv
if(($scaled.Matches -join ',') -ne '42,100,500,2000'){throw 'P15 behavior matrix'}
# Run the timing probe alone after all functional tests.
Invoke-RegressionStep p21
$trials=Import-Csv target/training/*/trials.csv
$transfer=Get-Content target/transfer/latest.json -Raw|ConvertFrom-Json
if($trials.Count -ne 200 -or (Import-Csv p21.csv).Count -ne 40 -or
    @($trials|Where-Object {$_.Task -in 'fit','pipeline' -and $_.Model -ne $transfer.Hashes.'model.json'}).Count -or
    @($trials|Where-Object {$_.Task -eq 'pipeline' -and $_.Prediction -ne $transfer.Hashes.'test.json'}).Count){
    throw 'P21 trial or equivalence failure'
}
Get-ChildItem target,standalone -Recurse -File|Get-FileHash|Export-Csv artifacts.csv
[ordered]@{status='PASS';jar=$hash;tests=(Import-Csv junit.csv|Measure-Object Tests -Sum).Sum
    skipped=0;failed=0;lockRuntime=14;lockEngine=@(Import-Csv locks.csv|Where-Object Mode -in 'D','Proposed')
    web=$web.Count;webReview=$review[0].Reason;holdout=$test[0];training=$trials.Count
    steps=@(Import-Csv steps.csv).Name;externalModelCalls=0;seed=$null}|ConvertTo-Json -Depth 5|Set-Content result.json
"PASS isolated regression $root"
