#requires -Version 7.4
param([string]$Jar='target/semantic-audit.jar',[string]$Jdk=$env:JAVA_HOME,[switch]$Smoke)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$root="target/training/$([guid]::NewGuid().ToString('N'))"
$null=New-Item -ItemType Directory "$root/classes"
$root=(Resolve-Path $root).Path
$Jar=(Resolve-Path $Jar).Path
$java=(Get-Command "$Jdk/bin/java" -CommandType Application).Source
$source="$PSScriptRoot/bench/TrainingProbe.java"
& "$Jdk/bin/javac" -proc:none -implicit:none --release 21 -encoding UTF-8 -cp $Jar -d "$root/classes" $source
./fixtures/transfer/generate.ps1 -Root "$root/data"
& $java -Xmx384m -jar $Jar train "$root/data/train" "$root/prepare.db" > "$root/data/train.jsonl"
$trials=if($Smoke){1}else{5}
$expected=@{32=10416;64=85344;128=690880;256=5559680}
$tasks='same32','same64','same128','same256','sparse128','distinct128','opposite128','boundary32','fit0','pipeline0'
if ($Smoke){$tasks='same32','boundary32','fit0','pipeline0'}
function Invoke-TrainingTrial($task,[int]$size,$mode,$index){
    $run=New-Item -ItemType Directory "$root/$task$size-$mode-$index"
    $info=[Diagnostics.ProcessStartInfo]::new()
    $info.UseShellExecute=$false
    $info.CreateNoWindow=$true
    $info.FileName=$java
    $info.RedirectStandardError=$true
    $info.RedirectStandardOutput=$true
    $info.RedirectStandardInput=$true
    foreach($arg in @('-Xmx384m',"-Dsemanticaudit.linkage=$mode",'-cp',("$root/classes"+[IO.Path]::PathSeparator+$Jar),
            'TrainingProbe',$task,$size,"$root/data",$run.FullName)){$info.ArgumentList.Add("$arg")}
    $timer=[Diagnostics.Stopwatch]::StartNew()
    $p=[Diagnostics.Process]::Start($info)
    try {
        $stderr=$p.StandardError.ReadToEndAsync()
        foreach($state in 'cold','warm'){
            $peak=0L
            $line=$p.StandardOutput.ReadLineAsync()
            while(!$line.Wait(10)){
                $p.Refresh()
                if(!$p.HasExited){$peak=[math]::Max($peak,$p.WorkingSet64)}
                if($timer.Elapsed.TotalSeconds -gt 180){throw "Probe time limit $task"}
            }
            $wall=$timer.Elapsed.TotalMilliseconds
            $raw=$line.GetAwaiter().GetResult()
            if(!$raw){throw "Probe stopped before $state at $run"}
            $p.Refresh()
            $peak=[math]::Max($peak,$p.WorkingSet64)
            $lifetime=$p.PeakWorkingSet64
            Set-Content "$run/$state.json" $raw
            $r=$raw|ConvertFrom-Json
            if($r.state -ne $state -or !$r.stats.fits -or $r.stats.fallbacks -or $peak -le 0){throw "Invalid trial $run"}
            if($task -eq 'same' -and ($r.groups -ne 1 -or ($mode -eq 'reference' -and $r.lookups -ne $expected[$size]) -or
                $r.lookups -ne $r.stats.cosines -or ($mode -eq 'cached' -and $r.lookups -gt $size*($size-1)))){throw "Lookup drift $run"}
            [pscustomobject]@{Task=$task;Size=$size;Mode=$mode;Trial=$index;State=$state;Nanos=$r.nanos
                WallMs=$wall;SamplePeakBytes=$peak;ProcessPeakBytes=$lifetime;Cosines=$r.stats.cosines
                Comparisons=$r.stats.comparisons;CacheBytes=$r.stats.cacheBytes;Fits=$r.stats.fits
                Lookups=$r.lookups;Clusters=$r.clusters;Model=$r.model;Prediction=$r.prediction}
            $timer.Restart()
            $p.StandardInput.WriteLine('ok')
        }
        $p.WaitForExit()
        if($p.ExitCode){throw "Probe failed $run"}
    } finally {
        if(!$p.HasExited){$p.Kill();$p.WaitForExit()}
        Set-Content "$run/stderr.log" $stderr.GetAwaiter().GetResult()
        $p.Dispose()
    }
}
$rows=foreach($i in 1..$trials){
    $order=if($i%2){'reference','cached'}else{'cached','reference'}
    foreach($case in $tasks){
        if($case -notmatch '^([a-z]+)(\d+)$'){throw $case}
        $name=$Matches[1]; $n=[int]$Matches[2]
        foreach($mode in $order){
            $trial=@(Invoke-TrainingTrial $name $n $mode $i)
            $trial|Export-Csv "$root/trials.csv" -Append
            $trial
        }
    }
    Write-Host "P21 $i/$trials $root"
}
if($rows.Count -ne $trials*$tasks.Count*4){throw 'Missing trials'}
foreach($g in $rows|Group-Object Task,Size){
    if(@($g.Group|Group-Object Clusters,Model,Prediction).Count -ne 1){throw "Output mismatch $($g.Name)"}
}
if(@($rows|Where-Object Model|Group-Object Model).Count -ne 1){throw 'Pipeline and standalone fit disagree'}
function Get-MedianValue($items,$key){
    @($items.$key|Sort-Object)[$trials -shr 1]
}
$summary=foreach($group in $rows|Group-Object Task,Size,Mode,State){
    $x=$group.Group
    if($x.Count -ne $trials -or @($x|Group-Object Cosines,Comparisons,CacheBytes,Fits,Lookups).Count -ne 1){throw 'Trial count drift'}
    [pscustomobject]@{Task=$x[0].Task;Size=$x[0].Size;Mode=$x[0].Mode;State=$x[0].State;Trials=$trials
        MedianMs=[math]::Round((Get-MedianValue $x Nanos)/1e6,4);MedianWallMs=[math]::Round((Get-MedianValue $x WallMs),2)
        MedianSamplePeakMiB=[math]::Round((Get-MedianValue $x SamplePeakBytes)/1MB,2)
        MaxLifetimePeakMiB=[math]::Round(($x.ProcessPeakBytes|Measure-Object -Maximum).Maximum/1MB,2)
        Cosines=$x[0].Cosines;Comparisons=$x[0].Comparisons;CacheBytes=$x[0].CacheBytes;Fits=$x[0].Fits}
}
$summary|Export-Csv "$root/summary.csv"
[ordered]@{Version=1;Directory=$root;Java=(& $java -version 2>&1|Out-String).Trim();OS=[Environment]::OSVersion.VersionString
    CPU=$env:PROCESSOR_IDENTIFIER;LogicalProcessors=[Environment]::ProcessorCount;PowerShell=$PSVersionTable.PSVersion.ToString()
    Trials=$trials;HeapMiB=384;TimeoutSeconds=180;SampleMs=10;Seed=$null;ExternalCalls=0;LockBudget=4096
    Encoder='field-read-v1';Script=(Get-FileHash $PSCommandPath).Hash;Engine=(Get-FileHash $Jar).Hash
    InputHashes=@(Get-FileHash $source,fixtures/transfer/generate.ps1,"$root/data/train/Ledger.java","$root/data/test/Ledger.java","$root/data/train.jsonl","$root/trials.csv","$root/summary.csv"|Select-Object Hash,Path)
} | ConvertTo-Json -Depth 5|Set-Content "$root/manifest.json"
$summary
