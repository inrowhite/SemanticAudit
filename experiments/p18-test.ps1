#requires -Version 7.4
param([string]$Jar='target/semantic-audit-local.jar',
      [string]$Jdk='./.semantic-audit/tools/jdk21.0.13_1')
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$work=Join-Path target/quality-tests ([guid]::NewGuid().ToString('N'))
$null=New-Item -ItemType Directory "$work/empty"
$work=(Resolve-Path -LiteralPath $work).Path
& "$Jdk/bin/javac" --release 21 -g:none -proc:none -implicit:none -classpath "$work/empty" -sourcepath "$work/empty" -encoding UTF-8 -d "$work/bin" fixtures/holdout/src/Counters.java
function New-TestArchive($name,$entries) {
    $zip=[IO.Compression.ZipFile]::Open("$work/$name.jar",'Create')
    try {
        foreach ($key in $entries.Keys) {
            $null=[IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,"$work/$($entries[$key])",$key)
        }
    } finally {$zip.Dispose()}
}
Set-Content "$work/bad.jar" 'invalid'
New-TestArchive empty @{}
New-TestArchive lib @{'holdout/Loom.class'='bin/holdout/Loom.class'}
New-TestArchive plain @{'holdout/Tasks.class'='bin/holdout/Tasks.class'}
New-TestArchive boot @{'BOOT-INF/classes/holdout/Tasks.class'='bin/holdout/Tasks.class'
    'BOOT-INF/lib/lib.jar'='lib.jar';'holdout/Choir.class'='bin/holdout/Choir.class';'Bad.class'='bad.jar'}
$files=foreach ($name in 'bad','missing','empty','plain','boot') {"$work/$name.jar"}
$digests=foreach ($trial in 1,2) {
    $result=& "$PSScriptRoot/p18.ps1" -NoLatest -Jar $Jar -Jdk $Jdk -Archive $files -Dependency "$work/lib.jar"
    $dir=$result.Directory
    $r=Get-Content "$dir/quality.json" -Raw | ConvertFrom-Json
    if ($r.Version -ne 2 -or $r.Coverage.Counted -ne 1 -or $r.Coverage.Partial -ne 1 -or
        $r.Coverage.NoParsedClasses -ne 1 -or $r.Coverage.Failed -ne 2 -or $r.DependencyIssues.Count -ne 0) {
        throw 'Invalid quality v2 coverage'
    }
    if ($r.Requested -ne 5 -or $r.Reported -ne 3 -or $r.Failed.Count -ne 2 -or
        $r.Failed[0].Reason -ne 'archive_error' -or $r.Failed[1].Reason -ne 'input_unreadable' -or
        $r.Checks.archiveStructure -ne 'partial' -or $r.Checks.vulnerabilityAssessment -ne 'not_run') {throw 'Bad status'}
    $empty,$plain,$boot=$r.Archives
    # Three Loom calls in wind plus one in paint.
    if ($empty.State -ne 'no_parsed_classes' -or $plain.Classes -ne 1 -or $plain.Dependency -ne 4 -or
        $plain.WithLines -ne 0 -or $boot.Layout -ne 'boot' -or $boot.Classes -ne 3 -or $boot.State -ne 'partial' -or
        $r.Reasons.Reason -notcontains 'invalid_class' -or $r.Reasons.Reason -notcontains 'no_classes') {throw 'Bad coverage'}
    foreach ($l in $r.Layers | Where-Object Id -eq A005) {
        if ($l.Classes -ne 1 -or ($l.Layer -eq 'dependency' -and $null -ne $l.Bodies)) {throw 'Layer drift'}
    }
    $doc=Get-Content "$dir/report.md" -Raw
    if (!$doc.Contains('不适用') -or $doc.Contains($work)) {throw 'Report drift'}
    (Get-FileHash "$dir/quality.json","$dir/report.md").Hash -join ','
}
if ($digests[0] -ne $digests[1]) {throw 'Replay mismatch'}
New-TestArchive invalid @{'Bad.class'='bad.jar'}
[IO.File]::WriteAllBytes("$work/large.bin",[byte[]]::new(4MB+1))
New-TestArchive limited @{'Big.class'='large.bin'}
function Invoke-InventoryCase([string[]]$Inputs,[string[]]$Libraries=@()) {
    $result=& "$PSScriptRoot/p18.ps1" -NoLatest -Jar $Jar -Jdk $Jdk -Archive $Inputs -Dependency $Libraries
    $doc=Get-Content "$($result.Directory)/report.md" -Raw
    $raw=Get-Content "$($result.Directory)/quality.json" -Raw
    if ($raw.Contains('quality-tests') -or $doc.Contains('quality-tests')) {throw 'Local path exposed'}
    $q=$raw | ConvertFrom-Json
    if ($q.Requested -ne ($q.Reported+$q.Failed.Count) -or
        $q.Requested -ne ($q.Coverage.Counted+$q.Coverage.Partial+$q.Coverage.Failed+$q.Coverage.NoParsedClasses) -or
        $q.Checks.dependencyBodies -ne 'not_run' -or $q.Checks.vulnerabilityAssessment -ne 'not_run') {
        throw 'Invalid accounting'
    }
    $q
}
$mains=@("$work/plain.jar","$work/lib.jar")
$standalone=Invoke-InventoryCase $mains
if ($standalone.Coverage.Counted -ne 2) {throw 'Expected two valid archives'}
$sessions=foreach ($trial in 1,2) {
    $shared=Invoke-InventoryCase $mains @("$work/bad.jar")
    $issue=$shared.DependencyIssues[0]
    if ($shared.DependencyIssues.Count -ne 1 -or $issue.Role -ne 'dependency' -or $issue.Id -ne 'D001' -or
        $issue.Stage -ne 'read' -or $issue.Reason -ne 'archive_error' -or ($issue.Affected -join ',') -ne 'A001,A002' -or
        $shared.Checks.archiveStructure -ne 'performed' -or $shared.Failed.Count -ne 0 -or $shared.Coverage.Partial -ne 2 -or
        $shared.Archives[0].UsedDependencies.Count -or $shared.Archives[1].UsedDependencies.Count -or
        ($shared.Totals|ConvertTo-Json -Compress) -ne ($standalone.Totals|ConvertTo-Json -Compress)) {
        throw 'Damaged dependency misattributed'
    }
    $shared|ConvertTo-Json -Depth 6 -Compress
}
if ($sessions[0] -cne $sessions[1]) {throw 'Shared dependency replay drift'}
$mixed=Invoke-InventoryCase @("$work/plain.jar","$work/bad.jar") @("$work/missing.jar","$work/lib.jar","$work/limited.jar","$work/invalid.jar")
if ($mixed.Coverage.Failed -ne 1 -or $mixed.Failed[0].Id -ne 'A002' -or $mixed.Failed[0].Role -ne 'archive' -or
    $mixed.Failed[0].Reason -ne 'archive_error' -or $mixed.Archives[0].Dependency -ne 4 -or $null -ne $mixed.Dependencies[0] -or
    ($mixed.Archives[0].UsedDependencies -join ',') -ne 'D002,D004' -or $mixed.Coverage.Partial -ne 1) {
    throw 'Mixed dependency scope drift'
}
$codes=@($mixed.DependencyIssues|ForEach-Object {"$($_.Id)/$($_.Stage)/$($_.Reason)"})
foreach ($want in 'D001/open/input_unreadable','D003/budget/class_bytes_limit','D004/declarations/dependency_invalid_class') {
    if ($codes -notcontains $want) {throw "Missing issue $want"}
}
$none=Invoke-InventoryCase @("$work/empty.jar","$work/invalid.jar")
if ($none.Checks.archiveStructure -ne 'performed' -or $none.Coverage.NoParsedClasses -ne 2 -or
    $none.Reasons.Reason -notcontains 'invalid_class') {throw 'Missing invalid class coverage'}
$failedAll=Invoke-InventoryCase @("$work/limited.jar","$work/missing.jar","$work/bad.jar") @("$work/missing.jar")
if ($failedAll.Reported -ne 0 -or $failedAll.Coverage.Failed -ne 3 -or $failedAll.Checks.archiveStructure -ne 'failed' -or
    $failedAll.DependencyIssues.Count -ne 1 -or $failedAll.DependencyIssues[0].Affected.Count -ne 0 -or
    $failedAll.Failed[0].Stage -ne 'budget' -or $failedAll.Failed[0].Reason -ne 'class_bytes_limit') {
    throw 'Unexpected all-failed status'
}
'PASS P18 layers, explicit dependencies, coverage, partial failures and replay'
