#requires -Version 7.4
param([string]$Jar = 'target/semantic-audit-local.jar',
      [string]$Java = './.semantic-audit/tools/jdk21.0.13_1/bin/java.exe',
      [ValidateRange(2,100)][int]$Modules=10,
      [ValidateRange(1,100)][int]$Files=20,
      [ValidateRange(1,100)][int]$Methods=30,
      [ValidateRange(1,100)][int]$GroupSize=1,
      [ValidateRange(1,20)][int]$Runs=5)
$ErrorActionPreference = 'Stop'
$run = Join-Path 'target/scale' ([guid]::NewGuid().ToString('N'))
$root = Join-Path $run 'src'
$null = New-Item -ItemType Directory -Path $root
$body = (0..($Methods-1) | ForEach-Object {
    "    int read$_(boolean flag) { if (flag) return offset; return $_; }"
}) -join "`n"
for ($i = 0; $i -lt $Modules; $i++) {
    $module = 'm{0:d3}' -f $i
    $dir = Join-Path $root $module
    $null = New-Item -ItemType Directory -Path $dir
    for ($j=0; $j -lt $Files; $j++) {
        $src = "package $module;`nfinal class C$j {`n    int offset = $i;`n$body`n}`n"
        $path = Join-Path $dir "C$j.java"
        Set-Content -LiteralPath $path -Value $src -Encoding utf8NoBOM -NoNewline
        if ($i -eq 0 -and $j -eq 0) { $first=$path; $baseline=$src }
    }
}
if ($GroupSize -gt $Modules) { throw 'GroupSize exceeds module count' }
if ($GroupSize -gt 1) {
    $graph = [ordered]@{}
    for ($i=0; $i -lt $Modules; $i++) {
        $graph[('m{0:d3}' -f $i)] = @(if ($i % $GroupSize) { 'm{0:d3}' -f ($i-1) })
    }
    $graph | ConvertTo-Json | Set-Content "$run/deps.json"
}
$variant = $baseline.Replace('return offset;', 'return -offset;')
function Measure-SemanticBatch([int]$Trial, [string]$Mode, [string]$Cache) {
    $start = [Diagnostics.ProcessStartInfo]::new()
    $start.FileName = (Get-Command $Java -CommandType Application).Source
    $start.UseShellExecute = $false
    $start.CreateNoWindow = $true
    $start.RedirectStandardError = $true
    $start.RedirectStandardOutput = $true
    foreach ($arg in @('-Xmx512m','-jar',$Jar,'batch','test',$root,$Cache)) { $start.ArgumentList.Add($arg) }
    if ($GroupSize -gt 1) { $start.ArgumentList.Add("$run/deps.json") }
    $timer = [Diagnostics.Stopwatch]::StartNew()
    $p = [Diagnostics.Process]::Start($start)
    try {
        $stderr = $p.StandardError.ReadToEndAsync()
        $digest = [Security.Cryptography.SHA256]::HashDataAsync($p.StandardOutput.BaseStream).AsTask()
        $peak = 0L
        while (!$p.WaitForExit(20)) {
            $p.Refresh()
            if (!$p.HasExited) { $peak = [math]::Max($peak,$p.PeakWorkingSet64) }
        }
        $hash = [Convert]::ToHexString($digest.GetAwaiter().GetResult())
        $timer.Stop()
        $message = $stderr.GetAwaiter().GetResult()
        if ($p.ExitCode -ne 0) { throw $message }
        $s = $message | ConvertFrom-Json
        if ($s.counts.methods -ne $Modules*$Files*$Methods -or $s.counts.errors -ne 0) { throw 'Unexpected corpus size or errors' }
        $expectedHits = switch ($Mode) { 'warm' { $Modules } 'changed' { $Modules-$GroupSize } default { 0 } }
        if ($s.hits -ne $expectedHits) { throw "Expected $expectedHits hits for $Mode" }
        [pscustomobject]@{
            Trial=$Trial; Mode=$Mode; Modules=$s.modules; Files=$s.counts.files; Methods=$s.counts.methods
            Hits=$s.hits; Parsed=$s.parsed; ReadMs=$s.readMs; LookupMs=$s.lookupMs; ParseMs=$s.parseMs
            Groups=$s.groups; ChecksumUs=$s.checksumUs; DecodeUs=$s.decodeUs; SpoolReadUs=$s.spoolReadUs
            WriteMs=$s.writeMs; PipelineMs=$s.totalMs; WallMs=$timer.ElapsedMilliseconds
            PeakWorkingSetMiB=[math]::Round($peak/1MB,1); Snapshot=$s.snapshot; OutputSHA256=$hash
        }
    } finally { $p.Dispose() }
}
$measurements = foreach ($trial in 1..$Runs) {
    $db = Join-Path $run "cache-$trial.db"
    Set-Content $first $baseline -Encoding utf8NoBOM -NoNewline
    $cold = Measure-SemanticBatch $trial cold $db
    $warm = Measure-SemanticBatch $trial warm $db
    Set-Content $first $variant -Encoding utf8NoBOM -NoNewline
    $changed = Measure-SemanticBatch $trial changed $db
    $full = Measure-SemanticBatch $trial full '-'
    if ($cold.OutputSHA256 -ne $warm.OutputSHA256 -or $changed.OutputSHA256 -ne $full.OutputSHA256 -or
        $cold.OutputSHA256 -eq $changed.OutputSHA256) { throw 'Incremental output mismatch' }
    $cold; $warm; $changed; $full
}
$measurements | Export-Csv "$run/runs.csv"
$measurements | Where-Object Mode -eq 'full' | Export-Csv "$run/reference.csv"
function Get-SemanticMedian($values) {
    $sorted = @($values | Sort-Object)
    $middle = [int][Math]::Floor($sorted.Count / 2)
    if ($sorted.Count % 2) { return $sorted[$middle] }
    return ($sorted[$middle-1] + $sorted[$middle])/2
}
$summary = foreach ($mode in 'cold','warm','changed','full') {
    $items = @($measurements | Where-Object Mode -eq $mode)
    [pscustomobject]@{Mode=$mode; Runs=$Runs; Files=$items[0].Files; Methods=$items[0].Methods; Hits=$items[0].Hits
        ChecksumUs=Get-SemanticMedian $items.ChecksumUs; DecodeUs=Get-SemanticMedian $items.DecodeUs
        SpoolReadUs=Get-SemanticMedian $items.SpoolReadUs; WallMs=Get-SemanticMedian $items.WallMs; PipelineMs=Get-SemanticMedian $items.PipelineMs
        ParseMs=Get-SemanticMedian $items.ParseMs; PeakMiB=Get-SemanticMedian $items.PeakWorkingSetMiB}
}
$manifest = [ordered]@{Jdk=(& $Java -version 2>&1 | Out-String).Trim(); OS=[Environment]::OSVersion.VersionString
    CPU=$env:PROCESSOR_IDENTIFIER; LogicalProcessors=[Environment]::ProcessorCount; HeapMiB=512
    Generator=(Get-FileHash $PSCommandPath).Hash; Jar=(Get-FileHash $Jar).Hash
    GroupSize=$GroupSize; Modules=$Modules; FilesPerModule=$Files; MethodsPerFile=$Methods; Runs=$Runs; Results=$summary; Directory=$run}
$manifest | ConvertTo-Json -Depth 5 | Set-Content "$run/manifest.json"
if ($GroupSize -eq 1) { $manifest | ConvertTo-Json -Depth 5 | Set-Content target/scale/latest.json }
else { $manifest | ConvertTo-Json -Depth 5 | Set-Content "target/scale/group-$GroupSize.json" }
$summary
