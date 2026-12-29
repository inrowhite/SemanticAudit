#requires -Version 7.4
param([string]$Jar='target/semantic-audit-local.jar',
      [string]$Jdk='./.semantic-audit/tools/jdk21.0.13_1',
      [ValidateRange(1,10)][int]$Runs=3)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$root=Join-Path 'target/packaging' ([guid]::NewGuid().ToString('N'))
$null=New-Item -ItemType Directory "$root/empty"
$java=(Get-Command (Join-Path $Jdk 'bin/java') -CommandType Application).Source
$javac=Join-Path $Jdk 'bin/javac'
$pack=Join-Path $Jdk 'bin/jar'
$paths=foreach ($dep in Import-Csv fixtures/web/dependencies.csv) {
    $lib=if ($dep.group -in 'org.xerial','com.fasterxml.jackson.core') {'.semantic-audit/lib'} else {'.semantic-audit/web-lib'}
    $file=Join-Path $lib "$($dep.artifact)-$($dep.version).jar"
    if ((Get-FileHash $file).Hash -ne $dep.sha256) {throw "Hash mismatch $file"}
    (Resolve-Path $file).Path
}
$cp=$paths -join [IO.Path]::PathSeparator
& $javac -proc:none -implicit:none -encoding UTF-8 -classpath $cp -sourcepath "$root/empty" -d "$root/classes" fixtures/web/src/Pilot.java
$expected=@(Get-ChildItem "$root/classes" -Recurse -Filter '*.class').Count
function Measure-Layout([string]$name,[string]$file,[int]$trial) {
    $start=[Diagnostics.ProcessStartInfo]::new()
    $start.FileName=$java
    $start.UseShellExecute=$false
    $start.CreateNoWindow=$true
    $start.RedirectStandardOutput=$true
    $start.RedirectStandardError=$true
    foreach ($arg in @('-Xmx512m','-jar',$Jar,'jar-stats',$file,'--release','21')) { $start.ArgumentList.Add($arg) }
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
    $out="$root/$name-$trial.json"
    Set-Content $out $json -NoNewline -Encoding utf8NoBOM
    $s=$json | ConvertFrom-Json
    $l=$s.layers
    if ($s.version -ne 2 -or $s.layout -ne $name -or $s.sha256 -ne (Get-FileHash $file).Hash -or
        $l.application.classes -ne $expected -or $s.nestedJars -ne $paths.Count -or
        $l.nested.classes -ne $s.nestedClasses -or $s.nestedClasses -le 0 -or
        $s.classes -ne $expected+$s.nestedClasses -or $s.methods -ne $l.application.methods+$s.nestedMethods -or
        $s.graphs -ne $s.bodies -or !$peak) {throw "Unexpected layout $name"}
    [pscustomobject]@{Layout=$name;Trial=$trial;Bytes=(Get-Item $file).Length;App=$expected;Libraries=$s.nestedJars
        Classes=$s.classes;Methods=$s.methods;WallMs=$timer.ElapsedMilliseconds;PeakMiB=[math]::Round($peak/1MB,1)
        Input=$s.sha256;Output=(Get-FileHash $out).Hash}
}
$rows=foreach ($name in 'boot','war') {
    $prefix=if ($name -eq 'boot') {'BOOT-INF'} else {'WEB-INF'}
    $dir=Join-Path $root $prefix
    $null=New-Item -ItemType Directory "$dir/lib"
    Copy-Item -LiteralPath "$root/classes" -Destination "$dir/classes" -Recurse
    foreach ($path in $paths) { Copy-Item -LiteralPath $path -Destination "$dir/lib/" }
    $file="$root/$name.jar"
    & $pack --create --no-compress --file $file --date=2020-01-01T00:00:00Z -C $root $prefix
    foreach ($trial in 1..$Runs) { Measure-Layout $name $file $trial }
}
if (@($rows | Group-Object Layout,Output).Count -ne 2) {throw 'Replay mismatch'}
$rows | Export-Csv "$root/runs.csv"
$manifest=[ordered]@{Version=2;Directory=$root;Jar=(Get-FileHash $Jar).Hash;Script=(Get-FileHash $PSCommandPath).Hash
    Jdk=(& $java -version 2>&1|Out-String).Trim();OS=[Environment]::OSVersion.VersionString;CPU=$env:PROCESSOR_IDENTIFIER
    Source=(Get-FileHash fixtures/web/src/Pilot.java).Hash;Dependencies=(Get-FileHash fixtures/web/dependencies.csv).Hash
    HeapMiB=512;Runs=$Runs;Seed=$null;ExternalCalls=0;Results=$rows}
$manifest | ConvertTo-Json -Depth 5 | Set-Content "$root/manifest.json"
$manifest | ConvertTo-Json -Depth 5 | Set-Content target/packaging/latest.json
$rows | Select-Object Layout,Trial,App,Libraries,Classes,Methods,WallMs,PeakMiB
