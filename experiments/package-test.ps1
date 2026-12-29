#requires -Version 7.4
# Run from any directory. The analyzer is launched from a new folder with one JAR and no classpath.
param([Parameter(Mandatory)][string]$Jar,
      [Parameter(Mandatory)][string]$Jdk,
      [Parameter(Mandatory)][string]$Out)
$ErrorActionPreference='Stop'
if (![IO.Path]::IsPathFullyQualified($Out) -or (Test-Path -LiteralPath $Out)) {
    throw 'Use a fresh absolute output directory (-Out)'
}
$source=(Get-Item -LiteralPath $Jar).FullName
$jdkRoot=(Get-Item -LiteralPath $Jdk).FullName
$jdkBin=Join-Path $jdkRoot 'bin'
$root=(New-Item -ItemType Directory -Path $Out).FullName
$fixtures=Join-Path $PSScriptRoot '../fixtures/locks'
$engine='semantic-audit.jar'
$copy=Join-Path $root $engine
$hash=(Get-FileHash -LiteralPath $source).Hash
$version=([xml](Get-Content "$PSScriptRoot/../pom.xml" -Raw)).project.version
Copy-Item -LiteralPath $source -Destination $copy
if ((Get-FileHash -LiteralPath $copy).Hash -cne $hash) {throw 'Distribution copy mismatch'}

# A thin JAR must fail even if its manifest points to a valid external directory.
$zip=[IO.Compression.ZipFile]::OpenRead($copy)
try {
    $entry=$zip.GetEntry('META-INF/MANIFEST.MF')
    if (!$entry) {throw 'No JAR manifest'}
    $reader=[IO.StreamReader]::new($entry.Open())
    try {$manifest=$reader.ReadToEnd() -replace '\r?\n ',''} finally {$reader.Dispose()}
    $manifest|Set-Content -LiteralPath "$root/manifest.txt"
    $headers=$manifest -split '\r?\n'
    if (!$version -or $headers -cnotcontains "Implementation-Version: $version" -or
        $headers -cnotcontains 'Multi-Release: true') {throw 'Version or multi-release manifest mismatch'}
    if ($manifest -match '(?im)^Class-Path:' -or $manifest -cnotmatch '(?m)^Main-Class: org\.semanticaudit\.cli\.Main\r?$') {
        throw 'Expected an executable distribution without a manifest Class-Path'
    }
    foreach ($required in 'org/semanticaudit/cli/Main.class','org/sqlite/JDBC.class','META-INF/services/java.sql.Driver',
                          'META-INF/LICENSE','META-INF/NOTICE','META-INF/license.txt','META-INF/notice.txt',
                          'META-INF/FastDoubleParser-LICENSE','META-INF/FastDoubleParser-NOTICE','META-INF/thirdparty-LICENSE',
                          'META-INF/maven/org.xerial/sqlite-jdbc/LICENSE','META-INF/maven/org.xerial/sqlite-jdbc/LICENSE.zentus',
                          'com/fasterxml/jackson/databind/ObjectMapper.class','org/springframework/asm/ClassReader.class') {
        if ($zip.GetEntry($required).Length -le 0) {throw "Missing embedded entry $required"}
    }
    # Keep project terms separate from dependency resources with overlapping names.
    $licenses=[ordered]@{
        'LICENSE'=$null
        'NOTICE'=$null
        'THIRD_PARTY.md'=$null
        'licenses/FastDoubleParser-1.0.90-MIT.txt'='81D823FE15B2F9DC51AE0FD8B19A77CEA1E0CA3ABF7B0252A2DE410521FFF05E'
        'licenses/fast_double_parser-Boost-1.0.txt'='C343ED99BEE51B85F012A1D71DEA81569540F8A457E12CBD21BFEDEE38DC62BC'
    }
    $noticeHashes=foreach($name in $licenses.Keys){
        $entries=@($zip.Entries | Where-Object FullName -CEQ "META-INF/semanticaudit/$name")
        if($entries.Count -ne 1 -or !$entries[0].Length){throw "Missing or ambiguous distribution notice $name"}
        $stream=$entries[0].Open()
        try {$digest=(Get-FileHash -InputStream $stream -Algorithm SHA256).Hash} finally {$stream.Dispose()}
        if($digest -cne (Get-FileHash -LiteralPath "$PSScriptRoot/../$name").Hash -or
           ($licenses[$name] -and $digest -cne $licenses[$name])){throw "Distribution notice mismatch $name"}
        [pscustomobject]@{name=$name;sha256=$digest}
    }
    $noticeHashes | Export-Csv "$root/notices.csv"
    $workspace=(Get-Item "$PSScriptRoot/..").FullName.Replace('\','/')
    # Check project classes only. Ignore Java internal type names and http(s):// URLs.
    $classesChecked=0
    foreach ($e in $zip.Entries | Where-Object FullName -CLike 'org/semanticaudit/*.class') {
        $stream=$e.Open()
        try {
            $buffer=[byte[]]::new($e.Length)
            $stream.ReadExactly($buffer,0,$buffer.Length)
            $text=[Text.Encoding]::UTF8.GetString($buffer)
            $body=$text.Replace('\','/')
            if ($body.Contains($workspace,[StringComparison]::OrdinalIgnoreCase) -or
                $body -match '[a-z]:/(?!/)|file:/|/(home|Users|workspace|workspaces|mnt|opt|tmp|var/tmp|root)/' -or
                $text -match '\\\\[a-z0-9_.-]+\\[a-z0-9_.$-]+\\') {
                throw "Absolute path embedded in $($e.FullName)"
            }
            $classesChecked++
        } finally {$stream.Dispose()}
    }
    if (!$classesChecked) {throw 'No project classes checked'}
} finally {$zip.Dispose()}

foreach ($dir in 'tmp','empty','fixtures/train','fixtures/test') {
    $null=New-Item -ItemType Directory -Path "$root/$dir"
}
Copy-Item -LiteralPath "$fixtures/train/Inventory.java" -Destination "$root/fixtures/train"
Copy-Item -LiteralPath "$fixtures/test/Counter.java" -Destination "$root/fixtures/test"
$checks=[Collections.Generic.List[object]]::new()
$jvm=@('-Xmx512m','-Djava.io.tmpdir=tmp','-Duser.home=tmp','-Djava.library.path=empty')
function Invoke-DistributionTool([string]$name,[string]$tool,[string[]]$arguments,[int]$expected=0) {
    $psi=[Diagnostics.ProcessStartInfo]::new()
    $psi.FileName=(Get-Command (Join-Path $jdkBin $tool) -CommandType Application).Source
    $psi.WorkingDirectory=$root
    $psi.CreateNoWindow=$true
    $psi.UseShellExecute=$false
    $psi.RedirectStandardOutput=$true
    $psi.RedirectStandardError=$true
    # Never change the parent process, even on a failed assertion.
    foreach ($key in 'CLASSPATH','JAVA_TOOL_OPTIONS','JDK_JAVA_OPTIONS','_JAVA_OPTIONS','JAVA_OPTIONS','JDK_JAVAC_OPTIONS') {
        $null=$psi.Environment.Remove($key)
    }
    $psi.Environment['JAVA_HOME']=$jdkRoot
    $psi.Environment['PATH']=if ($IsWindows) {"$jdkBin;$env:SystemRoot\System32"} else {$jdkBin}
    $psi.Environment['TMP']=$psi.Environment['TEMP']=$psi.Environment['TMPDIR']="$root/tmp"
    foreach ($arg in $arguments) {$psi.ArgumentList.Add($arg)}
    $p=[Diagnostics.Process]::Start($psi)
    $stdout=[IO.File]::Create("$root/$name")
    $stderr=[IO.File]::Create("$root/$name.err")
    try {
        $outTask=$p.StandardOutput.BaseStream.CopyToAsync($stdout)
        $errTask=$p.StandardError.BaseStream.CopyToAsync($stderr)
        $p.WaitForExit()
        $null=$outTask.GetAwaiter().GetResult()
        $null=$errTask.GetAwaiter().GetResult()
        $code=$p.ExitCode
    } finally {$p.Dispose();$stdout.Dispose();$stderr.Dispose()}
    $item=[pscustomobject]@{output=$name;tool=$tool;arguments=$arguments;expected=$expected;actual=$code}
    $checks.Add($item)
    $item|ConvertTo-Json -Compress|Add-Content -LiteralPath "$root/commands.jsonl"
    if ($code -ne $expected) {throw "Exit $code instead of $expected for $name. Inspect $root/$name.err"}
}
function Invoke-DistributionCli([string]$name,[string[]]$arguments,[int]$expected=0) {
    Invoke-DistributionTool $name java ($jvm+@('-jar',$engine)+$arguments) $expected
    if ($expected -and ((Get-Item -LiteralPath "$root/$name").Length -or !(Get-Item -LiteralPath "$root/$name.err").Length)) {
        throw "Expected diagnostic on stderr only for $name"
    }
}
function Read-DistributionJson([string]$name) {
    Get-Content -LiteralPath "$root/$name" -Raw | ConvertFrom-Json -Depth 128
}
Invoke-DistributionTool 'jdk.txt' java @('-version')
Invoke-DistributionCli 'version.txt' @('--version')
if ((Get-Content "$root/version.txt" -Raw).Trim() -cne "SemanticAudit $version" -or
    (Get-Item "$root/version.txt.err").Length) {throw 'Incorrect CLI version'}
Invoke-DistributionCli 'help.txt' @('--help')
Invoke-DistributionCli 'help-short.txt' @('-h')
if ((Get-FileHash "$root/help.txt").Hash -ne (Get-FileHash "$root/help-short.txt").Hash) {throw 'Help aliases disagree'}
$help=Get-Content -LiteralPath "$root/help.txt" -Raw -Encoding UTF8
if (!$help.StartsWith("SemanticAudit $version ·")) {throw 'Incorrect version in help'}
if (!$help.Contains('用法') -or !$help.Contains('退出码')) {throw 'Expected Chinese UTF-8 help'}
$commands='train','test','batch','fit','evaluate','verify','business-fit','business-evaluate','transfer-fit',
          'transfer-evaluate','reliability-fit','reliability-evaluate','web-pilot','counter-compare','jar-stats','history','report'
foreach ($cmd in $commands) {
    Invoke-DistributionCli "help-$cmd.txt" @($cmd,'--help')
    $detail=Get-Content -LiteralPath "$root/help-$cmd.txt" -Raw
    if (!$help.Contains($cmd) -or !$detail.Contains($cmd) -or !$detail.Contains('用法') -or $detail -ceq $help) {
        throw "Incomplete help for $cmd"
    }
}
Invoke-DistributionCli 'unknown-command.txt' @('unknown-command') 2
Invoke-DistributionCli 'missing-argument.txt' @('fit') 2
if (!(Get-Content "$root/missing-argument.txt.err" -Raw -Encoding UTF8).Contains('fit --help')) {
    throw 'Expected usage recovery hint'
}
Invoke-DistributionCli 'missing-archive.txt' @('jar-stats','not-here.jar') 1
$failure=Read-DistributionJson 'missing-archive.txt.err'
if ($failure.kind -cne 'inventory_error' -or $failure.role -cne 'archive' -or $failure.reason -cne 'input_unreadable') {
    throw 'Missing structured input diagnostic'
}

$ids=@{}
foreach ($split in 'train','test') {
    $inputName=if ($split -eq 'train') {'Inventory.java'} else {'Counter.java'}
    $params=@($split,"fixtures/$split",'snapshots.db')
    Invoke-DistributionCli "$split.jsonl" $params
    Invoke-DistributionCli "$split-replay.jsonl" $params
    $record=Read-DistributionJson "$split.jsonl"
    if ($record.version -ne 8 -or $record.split -cne $split -or $record.snapshot -cnotmatch '^[a-f0-9]{64}$' -or
        $record.unit.problems.Count -or $record.unit.path -cne $inputName -or
        $record.unit.sha256 -ne (Get-FileHash "$root/fixtures/$split/$inputName").Hash -or
        (Get-FileHash "$root/$split.jsonl").Hash -ne (Get-FileHash "$root/$split-replay.jsonl").Hash) {
        throw "Invalid or non-repeatable snapshot $split"
    }
    $ids[$split]=$record.snapshot
}
Invoke-DistributionCli 'model.json' @('fit','train.jsonl')
$model=Read-DistributionJson 'model.json'
$accepted=@($model.protocols|Where-Object accepted)
if ($model.ir -ne 8 -or $model.trainSnapshot -cne $ids.train -or $accepted.Count -ne 1 -or
    $accepted[0].supported.Count -ne 4 -or $accepted[0].eligible -ne 4) {throw 'Lock training support mismatch'}
$modelHash=(Get-FileHash "$root/model.json").Hash
Invoke-DistributionCli 'evaluation.json' @('evaluate','model.json','test.jsonl')
$evaluation=Read-DistributionJson 'evaluation.json'
if ($evaluation.modelHash -ne $modelHash -or $evaluation.trainSnapshot -cne $ids.train -or
    $evaluation.testSnapshot -cne $ids.test -or $evaluation.baselines.Count -ne 3) {throw 'Evaluation mismatch'}
Invoke-DistributionCli 'sites.jsonl' @('verify','model.json','test.jsonl','4096','proofs','--summary','summary.json')
Invoke-DistributionCli 'warm.jsonl' @('verify','model.json','test.jsonl','4096','proofs','--summary','warm.json')
$summary=Read-DistributionJson 'summary.json'
$warm=Read-DistributionJson 'warm.json'
if ($summary.coverage -ne 'complete' -or $summary.snapshot -cne $ids.test -or $summary.sites -ne 7 -or
    $summary.emitted -ne 14 -or $summary.cacheMisses -ne 6 -or $warm.cacheHits -ne 6 -or
    (Get-FileHash "$root/sites.jsonl").Hash -ne (Get-FileHash "$root/warm.jsonl").Hash) {throw 'Verification mismatch'}
Invoke-DistributionCli 'report.json' @('report','sites.jsonl','summary.json','evaluation.json')
$report=Read-DistributionJson 'report.json'
if ($report.version -ne 2 -or ($report.artifacts.kind -join ',') -cne 'lock,verification_run,evaluation') {
    throw 'Unified report mismatch'
}
foreach ($entry in $report.artifacts) {
    if ($entry.sha256 -ne (Get-FileHash "$root/$($entry.file)").Hash) {throw "Report binding mismatch $($entry.file)"}
}
# Only the scorer sees labels. They are never copied into the standalone folder.
$rows=@(Get-Content "$root/sites.jsonl" | ConvertFrom-Json)
$labels=@(Import-Csv "$fixtures/oracle/sites.csv")
if ($labels.Count -ne 7 -or $rows.Count -ne 14) {throw 'Unexpected lock population'}
foreach ($mode in 'D','Proposed') {
    $counts=$report.artifacts[0].counts.$mode
    if ($counts.witnessed_deviation -ne 4 -or $counts.satisfied -ne 3) {throw "Report count drift $mode"}
    foreach ($label in $labels) {
        $found=@($rows | Where-Object { $_.mode -eq $mode -and $_.caller.Contains("#$($label.method)(") -and
            $_.line -eq [int]$label.line -and $_.status -ceq $label.expected -and $_.modelHash -eq $modelHash })
        if ($found.Count -ne 1) {throw "Site mismatch $mode line $($label.line)"}
    }
}

$compile=@('--release','21','-proc:none','-implicit:none','-encoding','UTF-8','-classpath','empty','-sourcepath','empty')
Invoke-DistributionTool 'compile.txt' javac ($compile+@('-g:none','-d','bin','fixtures/test/Counter.java'))
Invoke-DistributionTool 'archive.txt' jar @('--create','--file','counter.jar','--date=2020-01-01T00:00:00Z','-C','bin','.')
Invoke-DistributionCli 'inventory.json' @('jar-stats','counter.jar','--compare','test.jsonl')
$inventory=Read-DistributionJson 'inventory.json'
if ($inventory.version -ne 2 -or $inventory.sha256 -ne (Get-FileHash "$root/counter.jar").Hash -or
    $inventory.classes -ne 1 -or $inventory.withLines -ne 0 -or $inventory.graphs -ne $inventory.bodies -or
    $inventory.comparison.sourceMethods -ne 10 -or $inventory.comparison.matchedMethods -ne 10 -or
    $inventory.comparison.matchedCalls -ne 16 -or $inventory.comparison.unresolvedSourceCalls -ne 0) {
    throw 'Controlled archive inventory mismatch'
}
# An independent JDBC reader checks the actual SQLite contents, never the engine classpath during CLI calls.
Copy-Item -LiteralPath "$PSScriptRoot/bench/PackageReadback.java" -Destination $root
Invoke-DistributionTool 'compile-reader.txt' javac ($compile+@('-d','probe','PackageReadback.java'))
Invoke-DistributionTool 'readback.txt' java ($jvm+@('-cp',"probe$([IO.Path]::PathSeparator)$engine",'PackageReadback',$ids.train,$ids.test,$engine))
if ((Get-Content -LiteralPath "$root/readback.txt" -Raw) -notmatch '^PASS SQLite') {throw 'Readback failed'}
if ((Get-FileHash -LiteralPath $copy).Hash -cne $hash) {throw 'Distribution changed during validation'}
[ordered]@{version=1;release=$version;status='PASS';sha256=$hash;packaging='standalone';classpath='none_for_cli'
    classesChecked=$classesChecked;pathCheck='project_classes_and_manifest'
    commands=$checks.Count;helpCommands=$commands.Count;sqlite='read_only_verified';train=$ids.train;test=$ids.test
    model=$modelHash;lockSites=$summary.sites;rows=$summary.results;proposed=$report.artifacts[0].counts.Proposed
    inventoryClasses=$inventory.classes;matchedMethods=$inventory.comparison.matchedMethods
    artifacts=@(Get-FileHash "$root/*.json","$root/*.jsonl","$root/*.jar","$root/*.db" |
        Select-Object @{N='name';E={Split-Path $_.Path -Leaf}},Hash)
}|ConvertTo-Json -Depth 6|Set-Content -LiteralPath "$root/result.json"
"PASS standalone $hash"
