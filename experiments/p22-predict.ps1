#requires -Version 7.4
# No oracle input. Keep this process separate from score-study.ps1.
param([string]$Jar='target/semantic-audit.jar',[string]$Jdk=$env:JAVA_HOME,[switch]$PreflightOnly)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$java=Join-Path $Jdk bin/java
$source='fixtures/study'
$registration="$PSScriptRoot/p22-registration.md"
$root=New-Item -ItemType Directory "target/study/$([guid]::NewGuid().ToString('N'))"
$null=New-Item -ItemType Directory "$root/classes"
$inputFiles=@("$source/families.csv","$source/train/Dispatch.java","$source/dev/Dispatch.java","$source/test/Dispatch.java")
$files=@($inputFiles)+@($registration,$PSCommandPath,"$PSScriptRoot/bench/StudyAudit.java",$Jar)
$inputs=Get-FileHash -LiteralPath $files
$inputs|Export-Csv "$root/inputs.csv"
if (@($inputs[1..3].Hash|Sort-Object -Unique).Count -ne 3){throw 'Identical source file across splits'}
foreach ($part in 'train','dev','test') {
    $selected=@(Get-ChildItem "$source/$part" -Recurse -File -Filter *.java)
    if($selected.Count -ne 1 -or $selected[0].Name -cne 'Dispatch.java'){throw "Unexpected source set: $part"}
}
& "$Jdk/bin/javac" -encoding UTF-8 -proc:none -implicit:none --release 21 -d "$root/classes" "$PSScriptRoot/bench/StudyAudit.java"
& $java -cp "$root/classes" StudyAudit $source > "$root/bodies.csv"
$index=Import-Csv "$source/families.csv"
$methods=@(Import-Csv "$root/bodies.csv"|Where-Object projection -eq 'false')
$declared=@($index|ForEach-Object {"$($_.split)/$($_.method)"})
$actual=@($methods|ForEach-Object {"$($_.split)/$($_.method)"})
if(Compare-Object $declared $actual -CaseSensitive){throw 'Incomplete family index'}
foreach($group in $index|Group-Object family){
    if(!$group.Name -or @($group.Group.split|Sort-Object -Unique).Count -ne 1){throw "Shared or missing family ID: $($group.Name)"}
}
if(@($index|Where-Object split -eq test|Group-Object family).Count -lt 6){throw 'Insufficient holdout families'}
$duplicates=@($methods|Group-Object shape|Where-Object {@($_.Group.split|Sort-Object -Unique).Count -gt 1})
if($duplicates.Count){
    $duplicates.Group|Export-Csv "$root/overlap.csv"
    throw "Cross-split AST shape, inspect $root/overlap.csv"
}
$shared=@($methods|Group-Object method|Where-Object Count -gt 1)
$shared.Group|Export-Csv "$root/shared-api.csv"
if($PreflightOnly){return $root.FullName}

# Preflight source inspection has no fitting API. Only the training directory now enters training.
$opts=@('-Xmx512m','-Dsemanticaudit.linkage=reference','-jar',$Jar)
& $java @opts train "$source/train" "$root/facts.db" > "$root/train.jsonl"
& $java @opts transfer-fit "$root/train.jsonl" > "$root/model.json"
& $java @opts transfer-fit "$root/train.jsonl" > "$root/refit.json"
$modelHash=(Get-FileHash "$root/model.json").Hash
if($modelHash -ne (Get-FileHash "$root/refit.json").Hash){throw 'Model replay mismatch'}
$frozen=Get-Content "$root/model.json" -Raw|ConvertFrom-Json -AsHashtable
$features=$frozen.variants.Proposed
if($frozen.ir -ne 8 -or $features.encoder -ne 'field-read-v1' -or $features.associations.roles.cutoff -ne 0.70 -or
    $features.associations.roles.margin -ne 0.05 -or $features.associations.minSupport -ne 3 -or
    $features.associations.minConfidence -ne 0.8 -or ($frozen.baselines.roles.cutoff -join ',') -ne '1,0.65,0.8'){
    throw 'Study configuration changed'
}
$freeze=[ordered]@{version=1;ir=8;model=$modelHash;sourceTable=(Get-FileHash "$root/inputs.csv").Hash
    registration=(Get-FileHash $registration).Hash;engine=(Get-FileHash $Jar).Hash;java=$frozen.jdk
    train=$frozen.train;input=(Get-FileHash "$root/train.jsonl").Hash;encoder=$features.encoder
    linkage='reference';support=3;confidence=0.8;budget=4096;cutoffs=@(1,0.65,0.8,0.7);margin=0.05
    seed=$null;externalCalls=0;groups=@('A','B','C','D','EXACT','NO_READ','NO_DIRECTION','NO_SUMMARY','NO_VERIFY','Proposed')}
$freeze|ConvertTo-Json -Depth 6|Set-Content "$root/freeze.json"
$freezeHash=(Get-FileHash "$root/freeze.json").Hash
foreach($part in 'dev','test'){
    & $java @opts test "$source/$part" "$root/facts.db" > "$root/$part.jsonl"
    foreach($suffix in '','-replay'){
        & $java @opts transfer-evaluate "$root/model.json" "$root/$part.jsonl" > "$root/$part$suffix.json"
    }
    if((Get-FileHash "$root/$part.json").Hash -ne (Get-FileHash "$root/$part-replay.json").Hash -or
        (Get-FileHash "$root/model.json").Hash -ne $modelHash -or (Get-FileHash "$root/freeze.json").Hash -ne $freezeHash){
        throw "Prediction or freeze changed: $part"
    }
}
if(((Get-FileHash -LiteralPath $files).Hash -join ',') -ne ($inputs.Hash -join ',')){throw 'Study input drift'}
$hashes=[ordered]@{}
foreach($file in 'model.json','dev.json','test.json','train.jsonl','dev.jsonl','test.jsonl','freeze.json','inputs.csv','bodies.csv','shared-api.csv'){
    $hashes[$file]=(Get-FileHash "$root/$file").Hash
}
[ordered]@{version=1;hashes=$hashes}|ConvertTo-Json -Depth 4|Set-Content "$root/seal.json"
(Get-FileHash "$root/seal.json").Hash|Set-Content "$root/seal.sha256"
$root.FullName
