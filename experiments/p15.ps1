#requires -Version 7.4
param([string]$Jar='target/semantic-audit-local.jar',
      [string]$Jdk='./.semantic-audit/tools/jdk21.0.13_1',
      [ValidateSet(3,5,7,9)][int]$Runs=3)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$root=Join-Path 'target/behavior-scale' ([guid]::NewGuid().ToString('N'))
$null=New-Item -ItemType Directory "$root/empty"
$java=(Get-Command (Join-Path $Jdk 'bin/java') -CommandType Application).Source
$javac=Join-Path $Jdk 'bin/javac'
$pack=Join-Path $Jdk 'bin/jar'
function Measure-Counter([string]$name,[string]$file,[int]$trial) {
    $start=[Diagnostics.ProcessStartInfo]::new()
    $start.FileName=$java
    $start.UseShellExecute=$false
    $start.CreateNoWindow=$true
    $start.RedirectStandardOutput=$true
    $start.RedirectStandardError=$true
    foreach ($arg in @('-Xmx512m','-jar',$Jar,'counter-compare',"$root/$name.jsonl",$file)) { $start.ArgumentList.Add($arg) }
    $timer=[Diagnostics.Stopwatch]::StartNew()
    $p=[Diagnostics.Process]::Start($start)
    try {
        $stdout=$p.StandardOutput.ReadToEndAsync()
        $stderr=$p.StandardError.ReadToEndAsync()
        $peak=0L
        while (!$p.WaitForExit(20)) {
            $p.Refresh()
            if (!$p.HasExited) { $peak=[math]::Max($peak,$p.PeakWorkingSet64) }
        }
        $timer.Stop()
        $json=$stdout.GetAwaiter().GetResult()
        $message=$stderr.GetAwaiter().GetResult()
        if ($p.ExitCode) {throw $message}
    } finally { $p.Dispose() }

    if (!$peak) {throw "No working set sample for $name"}
    $out="$root/$name-$trial.json"
    [IO.File]::WriteAllText((Join-Path $PWD $out),$json)
    $report=$json | ConvertFrom-Json
    if ($report.version -ne 1 -or $report.ir -ne 8 -or $report.encoder -ne 'field-read-v1' -or
        $report.release -ne 21 -or $report.generated -ne 0 -or $report.archive -ne (Get-FileHash $file).Hash) {
        throw "Unexpected report $name"
    }
    [pscustomobject]@{Name=$name;Trial=$trial;Methods=$report.rows.Count;Matches=$report.counts.match
        Ms=$timer.ElapsedMilliseconds;PeakBytes=$peak;Output=(Get-FileHash $out).Hash}
}
$families='Press','Copier','Orchard','Basket','Studio','Camera'
$cases='families','n100','n500','n2000'
$inputs=foreach ($name in $cases) {
    if ($name -eq 'families') {
        $dir='fixtures/behavior-scale/src'
        $files=foreach ($family in $families) {"$dir/$family.java"}
    } else {
        $dir="$root/$name-src"
        $null=New-Item -ItemType Directory $dir
        $files=@("$dir/Bench.java")
        $lines=foreach ($i in 1..([int]$name.Substring(1))) {
            $op=if ($i%2) {'++'} else {'--'}
            "static void update$i(Bench x){x.count$op;}"
        }
        @('package scale; final class Bench { int count;') + $lines + '}' | Set-Content $files[0] -Encoding utf8NoBOM
    }
    & $java -Xmx512m -jar $Jar test $dir "$root/facts.db" > "$root/$name.jsonl"
    & $javac --release 21 -g:none -proc:none -implicit:none -encoding UTF-8 -classpath "$root/empty" -sourcepath "$root/empty" -d "$root/$name" @files
    & $pack --create --file "$root/$name.jar" --date=2020-01-01T00:00:00Z -C "$root/$name" .
    [pscustomobject]@{Name=$name;Sources=@(Get-FileHash -Path $files | Select-Object -ExpandProperty Hash)
        Snapshot=(Get-FileHash "$root/$name.jsonl").Hash;Archive=(Get-FileHash "$root/$name.jar").Hash}
}
$trials=foreach ($trial in 1..$Runs) {
    foreach ($name in $cases) {
        Measure-Counter $name "$root/$name.jar" $trial
    }
}
$trials | Export-Csv "$root/trials.csv"
$summary=foreach ($name in $cases) {
    $group=@($trials | Where-Object Name -eq $name)
    if (@($group.Output | Sort-Object -Unique).Count -ne 1) {throw "Replay mismatch $name"}
    if ($name -ne 'families' -and ($group[0].Methods -ne [int]$name.Substring(1) -or $group[0].Matches -ne $group[0].Methods)) {
        throw "Missing effects $name"
    }
    $mid=[int][math]::Floor($Runs/2)
    [pscustomobject]@{Name=$name;Methods=$group[0].Methods;Matches=$group[0].Matches
        MedianMs=($group.Ms | Sort-Object)[$mid];MedianPeakMiB=[math]::Round(($group.PeakBytes | Sort-Object)[$mid]/1MB,2)}
}
$summary | Export-Csv "$root/summary.csv"
$report=Get-Content "$root/families-1.json" -Raw | ConvertFrom-Json
$sites=foreach ($row in $report.rows) {
    if ($row.id -cnotmatch '^scale\.(\w+)#(\w+)\(') {throw "Invalid id $($row.id)"}
    [pscustomobject]@{Family=$Matches[1];Method=$Matches[2];Id=$row.id;Status=$row.status
        SourceReason=$row.source.reason;BinaryReason=$row.binary.reason;Shape=$row.binaryShape
        Vector=$row.binaryVectorHash;Archive=$report.archive;Snapshot=$report.snapshot}
}
$sites | Export-Csv "$root/sites.csv"
$writes=@($sites | Where-Object Vector)
$pairs=for ($i=0;$i -lt $writes.Count;$i++) {
    $a=$writes[$i]
    for ($j=$i+1;$j -lt $writes.Count;$j++) {
        $b=$writes[$j]
        if ($a.Family -ceq $b.Family) {continue}
        $same=$a.Shape -ceq $b.Shape
        [pscustomobject]@{Left=$a.Id;Right=$b.Id;Shape=$same;Exact=($same -and $a.Vector -ceq $b.Vector)}
    }
}
$pairs | Export-Csv "$root/predictions.csv"
# Only the scorer reads labels. Keep every pair, including opposite directions.
$oracle='fixtures/behavior-scale/oracle/families.csv'
$gold=Import-Csv $oracle
if ($gold.Count -ne 6 -or $sites.Count -ne 48 -or $writes.Count -ne 36 -or $pairs.Count -ne 540) {
    throw 'Unexpected evaluation population'
}
$methods=@{}
foreach ($row in $report.rows) { $methods.Add($row.id,$row) }
$reasons=@{conditional='nonlinear_or_unsupported';multiple='not_single_write';step='non_unit';receiver='receiver_mismatch'}
$roles=@{}
foreach ($g in $gold) {
    $c=$g.family
    $probe=$methods["scale.$c#probe(Lscale/$c;Lscale/$c;Z)V"]
    if ($probe.status -ne 'both_unknown' -or $probe.source.reason -ne 'unsupported_source' -or
        !$probe.binary.reason -or $probe.binary.reason -ne $reasons[$g.guard]) {throw "Bad abstention $c"}
    $reader=$methods["scale.$c#$($g.reader)()I"]
    if ($reader.status -ne 'match' -or $reader.binaryShape -ne 'int/-1/0/0' -or
        $reader.binary.effect.field -cne "scale.$c#$($g.field)") {throw "Bad read $c"}
    foreach ($verb in 'add','remove') {
        $delta=if ($verb -eq 'add') {1} else {-1}
        $hash=$null
        foreach ($syntax in '','_','__') {
            $id="scale.$c#$verb$syntax(Lscale/$c;)V"
            $row=$methods[$id]
            if ($row.status -ne 'match' -or $row.id -cne $id -or $row.binaryShape -ne "int/0/$delta/0" -or
                $row.binary.effect.field -cne "scale.$c#$($g.field)" -or !$row.binaryVectorHash -or
                [math]::Abs(1-$row.cosine) -gt 1e-10 -or ($hash -and $hash -cne $row.binaryVectorHash)) {
                throw "Encoding drift $id"
            }
            $hash=$row.binaryVectorHash
            $roles.Add($id,"$($g.purpose)/$delta")
        }
    }
}
foreach ($pair in $pairs) {
    $pair | Add-Member -NotePropertyName Truth -NotePropertyValue ($roles[$pair.Left] -ceq $roles[$pair.Right])
}
$pairs | Export-Csv "$root/scored.csv"
$scores=foreach ($rule in 'Shape','Exact') {
    $tp=$fp=$fn=$tn=0
    foreach ($pair in $pairs) {
        if ($pair.$rule) {if ($pair.Truth) {$tp++} else {$fp++}}
        elseif ($pair.Truth) {$fn++} else {$tn++}
    }
    [pscustomobject]@{Rule=$rule;TP=$tp;FP=$fp;FN=$fn;TN=$tn;Precision=$tp/($tp+$fp);Recall=$tp/($tp+$fn)
        F1=2*$tp/(2*$tp+$fp+$fn);FPR=$fp/($fp+$tn)}
}
$scores | Export-Csv "$root/scores.csv"
$scores | Format-Table | Out-Host
$manifest=[ordered]@{Version=1;Directory=$root;Jdk=(& $java -version 2>&1 | Out-String).Trim()
    Jar=(Get-FileHash $Jar).Hash;Script=(Get-FileHash $PSCommandPath).Hash;Gold=(Get-FileHash $oracle).Hash
    OS=[Environment]::OSVersion.VersionString;CPU=$env:PROCESSOR_IDENTIFIER;ExternalCalls=0;Seed=$null
    Runs=$Runs;HeapMiB=512;Encoder=$report.encoder;Split='evaluation-only';Inputs=$inputs
    Tables=@(Get-FileHash "$root/*.csv" | Select-Object @{n='Name';e={Split-Path $_.Path -Leaf}},Hash)}
$manifest | ConvertTo-Json -Depth 6 | Set-Content "$root/manifest.json"
Copy-Item "$root/manifest.json" target/behavior-scale/latest.json
$summary
Write-Host $root
