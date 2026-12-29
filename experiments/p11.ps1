#requires -Version 7.4
param([string]$Jar='target/semantic-audit-local.jar',
      [string]$Jdk='./.semantic-audit/tools/jdk21.0.13_1')
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$root=Join-Path 'target/jar-stats' ([guid]::NewGuid().ToString('N'))
$null=New-Item -ItemType Directory "$root/empty"
$java=Join-Path $Jdk 'bin/java'
$javac=Join-Path $Jdk 'bin/javac'
$pack=Join-Path $Jdk 'bin/jar'
& $java -jar $Jar test fixtures/jar/src "$root/facts.db" > "$root/source.jsonl"
function Measure-ArchiveStructure([string]$Name,[string]$File,[string[]]$Options) {
    $hash=(Get-FileHash -LiteralPath $File).Hash
    $timer=[Diagnostics.Stopwatch]::StartNew()
    & $java -Xmx512m -jar $Jar jar-stats $File @Options > "$root/$Name.json"
    $timer.Stop()
    & $java -Xmx512m -jar $Jar jar-stats $File @Options > "$root/$Name-replay.json"
    $resultHash=(Get-FileHash "$root/$Name.json").Hash
    if ($resultHash -ne (Get-FileHash "$root/$Name-replay.json").Hash) {throw "Unstable output $Name"}
    $r=Get-Content "$root/$Name.json" -Raw | ConvertFrom-Json
    if ($hash -ne $r.sha256 -or $r.classes -eq 0 -or $r.bodies -ne $r.graphs -or
        $r.directCalls -ne $r.exactDeclarations+$r.unmatchedDeclarations -or
        $r.unmatchedDeclarations -ne $r.links.dependencyMatches+$r.links.ownerNotSupplied+$r.links.declarationNotFound) {
        throw "Invalid inventory $Name"
    }
    $inherited=$r.inheritance.superclass+$r.inheritance.superinterface
    $residual=0
    foreach ($reason in $r.inheritance.unresolved.psobject.Properties) { $residual+=$reason.Value }
    if ($r.version -ne 2 -or $inherited+$residual -ne $r.links.declarationNotFound) {throw 'Inheritance count mismatch'}
    if ($Name -in 'debug','stripped') {
        $c=$r.comparison
        if ($c.sourceTypes -ne 3 -or $c.sourceTypes -ne $c.matchedTypes -or
            $c.resolvedSourceCalls -ne 4 -or $c.matchedCalls -ne 3 -or $c.lambdaAdditionalCalls -ne 1 -or
            $c.control.compared -ne 5 -or $c.control.sourceBodies -ne 5 -or
            $c.sourceMethods -ne 6 -or $c.sourceMethods -ne $c.matchedMethods -or $c.unresolvedSourceCalls -ne 0 -or
            $r.bridges -ne 1 -or $r.dynamicCalls -ne 1 -or !$r.handlerRanges -or
            ($Name -eq 'stripped' -and $r.withLines) -or ($Name -eq 'debug' -and !$r.withLines)) {throw "Fixture mismatch $Name"}
    }
    [pscustomobject]@{Name=$Name;Classes=$r.classes;Methods=$r.methods;Graphs=$r.graphs;Calls=$r.directCalls
        Inherited=$inherited;Internal=$r.exactDeclarations;Dependency=$r.links.dependencyMatches;WallMs=$timer.ElapsedMilliseconds
        Input=$hash;Output=$resultHash}
}
$results=@(
    foreach ($mode in 'debug','stripped') {
        $debugFlag=if ($mode -eq 'debug') {'-g'} else {'-g:none'}
        $null=New-Item -ItemType Directory "$root/$mode"
        & $javac --release 17 -proc:none -implicit:none -encoding UTF-8 -classpath "$root/empty" -sourcepath "$root/empty" $debugFlag -d "$root/$mode" fixtures/jar/src/probe/Book.java
        & $pack --create --file "$root/$mode.jar" --date=2020-01-01T00:00:00Z -C "$root/$mode" .
        Measure-ArchiveStructure $mode "$root/$mode.jar" @('--compare',"$root/source.jsonl")
    }
    foreach ($prefix in 'BOOT-INF','WEB-INF') {
        $folder=Join-Path $root "$prefix/lib"
        $null=New-Item -ItemType Directory $folder
        $null=New-Item -ItemType Directory "$root/$prefix/classes/probe"
        Copy-Item -LiteralPath "$root/debug/probe/Book.class" -Destination "$root/$prefix/classes/probe/"
        $reader='probe/Book$Reader.class'
        $copy='probe/Book$Copy.class'
        & $pack --create --file "$folder/helpers.jar" --date=2020-01-01T00:00:00Z -C "$root/debug" $reader -C "$root/debug" $copy
        & $pack --create --no-compress --file "$root/$prefix.jar" --date=2020-01-01T00:00:00Z -C $root $prefix
        Measure-ArchiveStructure $prefix "$root/$prefix.jar" @('--compare',"$root/source.jsonl")
        $r=Get-Content "$root/$prefix.json" -Raw | ConvertFrom-Json
        if ($r.nestedClasses -ne 2 -or $r.nestedJars -ne 1 -or $r.classes -ne 3 -or $r.methods -ne 11 -or
            $r.comparison.matchedMethods -ne 6 -or $r.exactDeclarations -ne 5) {throw "Layout mismatch $prefix"}
    }
    $paths=@{}
    foreach ($dep in Import-Csv fixtures/web/dependencies.csv) {
        if ($dep.artifact -notin 'jackson-core','mybatis','spring-webmvc','spring-web') {continue}
        $lib=if ($dep.artifact -eq 'jackson-core') {'lib'} else {'web-lib'}
        $file=".semantic-audit/$lib/$($dep.artifact)-$($dep.version).jar"
        if ((Get-FileHash $file).Hash -ne $dep.sha256) {throw "Unexpected input $file"}
        $paths[$dep.artifact]=$file
    }
    foreach ($name in 'jackson-core','mybatis','spring-webmvc') {
        Measure-ArchiveStructure $name $paths[$name] @()
    }
    Measure-ArchiveStructure 'jackson-base' $paths['jackson-core'] @('--release','8')
    $base=Get-Content "$root/jackson-base.json" -Raw | ConvertFrom-Json
    $current=Get-Content "$root/jackson-core.json" -Raw | ConvertFrom-Json
    if ($base.methods -ne 3342 -or $base.selectedVersions -or $current.selectedVersions -ne 4) {throw 'Release mismatch'}
    Measure-ArchiveStructure 'mvc-linked' $paths['spring-webmvc'] @('--dependency',$paths['spring-web'])
)
if (!$results[-1].Dependency -or $results[-1].Methods -ne $results[-3].Methods) {throw 'Dependency index mismatch'}
$manifest=[ordered]@{Directory=$root;Version=1;Jar=(Get-FileHash $Jar).Hash;Script=(Get-FileHash $PSCommandPath).Hash
    Jdk=(& $java -version 2>&1 | Out-String).Trim();OS=[Environment]::OSVersion.VersionString
    HeapMiB=512;Source=(Get-FileHash "$root/source.jsonl").Hash;Results=$results;Seed=$null;ExternalCalls=0}
$manifest | ConvertTo-Json -Depth 5 | Set-Content "$root/manifest.json"
$manifest | ConvertTo-Json -Depth 5 | Set-Content target/jar-stats/latest.json
$results | Select-Object Name,Classes,Methods,Graphs,Calls,Internal,Dependency,Inherited,WallMs
