#requires -Version 7.4
param([string]$Jar='target/semantic-audit.jar',[string]$Jdk=$env:JAVA_HOME)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$java=Join-Path $Jdk bin/java
$root="target/input-checks/$([guid]::NewGuid().ToString('N'))"
$null=New-Item -ItemType Directory $root
& $java -jar $Jar train fixtures/locks/train "$root/facts.db" > "$root/train.jsonl"
& $java -jar $Jar fit "$root/train.jsonl" > "$root/model.json"
$cases=[ordered]@{
    no_applicable_sites=@('class Empty {}')
    all_unresolved=@('class A {void f(Missing x){x.lock();x.unlock();}}')
    partial=@('class A {void f(Missing x){x.lock();x.unlock();}}','class B {void g(java.util.concurrent.locks.Lock k){k.lock();k.unlock();}}')
}
foreach($name in $cases.Keys){
    $null=New-Item -ItemType Directory "$root/$name"
    $i=0
    foreach($source in $cases[$name]){
        Set-Content "$root/$name/Case$i.java" $source
        $i++
    }
    & $java -jar $Jar test "$root/$name" "$root/facts.db" > "$root/$name.jsonl"
    & $java -jar $Jar verify "$root/model.json" "$root/$name.jsonl" --summary "$root/$name.json" > "$root/$name-sites.jsonl"
    $r=Get-Content "$root/$name.json" -Raw|ConvertFrom-Json
    if($r.files -ne $cases[$name].Count -or $r.unresolvedCalls -ne 2*[int]($name -ne 'no_applicable_sites') -or
        $r.execution -ne 'completed' -or $r.coverage -ne $name -or $r.sites -ne [int]($name -eq 'partial') -or
        $r.results -ne 2*$r.sites -or $r.emitted -ne @(Get-Content "$root/$name-sites.jsonl").Count){throw "Coverage drift $name"}
}
$PSNativeCommandUseErrorActionPreference=$false
& $java -jar $Jar verify "$root/model.json" "$root/partial.jsonl" 0 --summary "$root/failed.json" 2> "$root/failed.log" > "$root/failed-sites.jsonl"
if($LASTEXITCODE -eq 0 -or (Get-Content "$root/failed.json" -Raw|ConvertFrom-Json).execution -ne 'failed'){throw 'Invalid budget succeeded'}
$PSNativeCommandUseErrorActionPreference=$true
@(Get-ChildItem $root -File) | Get-FileHash | Export-Csv "$root/evidence.csv"
"PASS P19 coverage and execution $root"
