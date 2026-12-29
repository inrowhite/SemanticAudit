#requires -Version 7.4
param([string]$Jar='target/semantic-audit-local.jar',
      [string]$Java='./.semantic-audit/tools/jdk21.0.13_1/bin/java.exe')
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$root=Join-Path 'target/transfer' ([guid]::NewGuid().ToString('N'))
./fixtures/transfer/generate.ps1 -Root $root
$clock=[Diagnostics.Stopwatch]::StartNew()
& $Java -jar $Jar train "$root/train" "$root/facts.db" > "$root/train.jsonl"
& $Java -jar $Jar transfer-fit "$root/train.jsonl" > "$root/model.json"
foreach ($split in 'dev','test') {
    & $Java -jar $Jar test "$root/$split" "$root/facts.db" > "$root/$split.jsonl"
    & $Java -jar $Jar transfer-evaluate "$root/model.json" "$root/$split.jsonl" > "$root/$split.json"
}
$clock.Stop()
& $Java -jar $Jar transfer-evaluate "$root/model.json" "$root/test.jsonl" > "$root/replay.json"
if ((Get-FileHash "$root/test.json").Hash -ne (Get-FileHash "$root/replay.json").Hash) {throw 'Replay mismatch'}
./experiments/score-transfer.ps1 -Root $root
& "$PSScriptRoot/scored-input.ps1" -Root $root -Kind p9
$hashes=[ordered]@{}
$hashes['scores.json']=(Get-FileHash "$root/scores.json").Hash
foreach ($f in 'train.jsonl','dev.jsonl','test.jsonl','model.json','test.json','dev.json','roles.csv','sites.csv','metrics.csv','decisions.csv','calibration.csv','assignments.csv','quality.csv') {
    $hashes[$f]=(Get-FileHash "$root/$f").Hash
}
$manifest=[ordered]@{Directory=$root;Version=1;Jdk=(& $Java -version 2>&1 | Out-String).Trim()
    Jar=(Get-FileHash $Jar).Hash;Generator=(Get-FileHash fixtures/transfer/generate.ps1).Hash
    Scorer=(Get-FileHash experiments/score-transfer.ps1).Hash;Hashes=$hashes;ElapsedMs=$clock.ElapsedMilliseconds
    CPU=$env:PROCESSOR_IDENTIFIER;LogicalProcessors=[Environment]::ProcessorCount
    Seed=$null;ExternalCalls=0;OS=[Environment]::OSVersion.VersionString}
$manifest | ConvertTo-Json | Set-Content "$root/manifest.json"
$manifest | ConvertTo-Json | Set-Content target/transfer/latest.json
