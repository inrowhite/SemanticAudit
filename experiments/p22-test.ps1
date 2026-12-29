#requires -Version 7.4
param([string]$Jar='target/semantic-audit.jar',[string]$Jdk=$env:JAVA_HOME,[string]$Root)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
if(!$Root){$Root=& "$PSScriptRoot/p22-predict.ps1" -Jar $Jar -Jdk $Jdk}
$Root=(Resolve-Path -LiteralPath $Root).Path
$dir=New-Item -ItemType Directory "target/study-checks/$([guid]::NewGuid().ToString('N'))"
$expected=(Get-Content "$Root/seal.sha256" -Raw).Trim()
if ($expected -ne (Get-FileHash "$Root/seal.json").Hash){throw 'Seal digest mismatch'}
$seal=Get-Content "$Root/seal.json" -Raw|ConvertFrom-Json -AsHashtable
$required='model.json','dev.json','test.json','train.jsonl','dev.jsonl','test.jsonl','freeze.json','inputs.csv','bodies.csv','shared-api.csv'
if ($seal.version -ne 1 -or (Compare-Object $required @($seal.hashes.Keys) -CaseSensitive)){throw 'Unexpected file set'}
foreach($file in $required){
    if((Get-FileHash "$Root/$file").Hash -ne $seal.hashes[$file]){throw "Invalid input $file"}
}
$scorer="$PSScriptRoot/score-study.ps1"
foreach($trial in 1,2){
    & pwsh -NoProfile -NonInteractive -File $scorer -Root $Root -Out "$dir/score$trial" *> "$dir/score$trial.log"
}
$checks=foreach($file in 'roles.csv','rules.csv','sites.csv','metrics.csv','failures.csv'){
    $hash=(Get-FileHash "$dir/score1/$file").Hash
    if ($hash -ne (Get-FileHash "$dir/score2/$file").Hash){throw "Score mismatch $file"}
    [pscustomobject]@{File=$file;Hash=$hash}
}
$checks|Export-Csv "$dir/equivalence.csv"
$bad=New-Item -ItemType Directory "$dir/tampered"
foreach($file in ($required+@('seal.json','seal.sha256'))){Copy-Item -LiteralPath "$Root/$file" -Destination $bad}
Add-Content -LiteralPath "$bad/test.json" -Value ' '
$PSNativeCommandUseErrorActionPreference=$false
& pwsh -NoProfile -NonInteractive -File $scorer -Root $bad.FullName -Out "$dir/rejected" *> "$dir/rejected.log"
if($LASTEXITCODE -eq 0 -or (Test-Path "$dir/rejected/metrics.csv")){throw 'Modified prediction accepted'}
$PSNativeCommandUseErrorActionPreference=$true
if ($expected -ne (Get-FileHash "$Root/seal.json").Hash){throw 'Seal changed'}
[ordered]@{version=1;predictions=$Root;seal=$expected;results=$dir.FullName;scorer=(Get-FileHash $scorer).Hash
    comparison='identical';modifiedPrediction='rejected';humanReviewMinutes=$null}|ConvertTo-Json|Set-Content "$dir/replay.json"
"PASS P22 sealed predictions and independent score replay $dir"
