#requires -Version 7.4
# Invoke from the project root. Each invocation owns one new working tree.
[CmdletBinding(DefaultParameterSetName='Offline')]
param(
    [string]$Jdk=$env:JAVA_HOME,
    [string]$MavenHome='./.semantic-audit/tools/apache-maven-3.9.9',
    [ValidatePattern('^[A-Za-z0-9][A-Za-z0-9_-]{0,45}$')][string]$Run=([guid]::NewGuid().ToString('N')),
    [Parameter(ParameterSetName='Prepare',Mandatory)][switch]$Prepare,
    [Parameter(ParameterSetName='Offline')][switch]$Regression
)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
if((Get-Location).Path -ne (Split-Path $PSScriptRoot)){throw 'Run ./experiments/build.ps1 from the project root'}
if(!$Jdk){$Jdk='./.semantic-audit/tools/jdk21.0.13_1'}
$Jdk=(Resolve-Path -LiteralPath $Jdk).Path
$MavenHome=(Resolve-Path -LiteralPath $MavenHome).Path
$java=Join-Path $Jdk bin/java
if(!(& "$Jdk/bin/javac" -version |Select-String '^javac 21\b')){throw 'A full JDK 21 is required'}
if(!(Test-Path "$MavenHome/lib/maven-core-3.9.*.jar")){throw 'Set -MavenHome to Maven 3.9.x'}
if($Run -eq 'm2' -or (Test-Path -LiteralPath "target/p23/$Run")){throw 'Choose a new run ID'}
$cache=(New-Item -ItemType Directory -Force target/p23/m2).FullName
$dest=(New-Item -ItemType Directory "target/p23/$Run/main").FullName
Write-Host "Output $dest"
# Copy only declared project inputs. Never inherit a previous run or local report.
Copy-Item -LiteralPath pom.xml -Destination $dest
$files=Get-Content -LiteralPath docs/source-files.txt
$notices='LICENSE','NOTICE','THIRD_PARTY.md','licenses/FastDoubleParser-1.0.90-MIT.txt','licenses/fast_double_parser-Boost-1.0.txt'
foreach($required in $notices){
    if($files -cnotcontains $required){throw "Missing distribution input $required"}
}
foreach($name in $files) {
    if($name -cnotin $notices){
        if($name -cnotmatch '^(src|experiments|fixtures)/'){continue}
        if($name -cnotmatch '^(?:[\w.-]+/)+[\w.-]+\.(java|ps1|csv|xml|md)$' -or
           $name -match '/(\.{1,2}|target|\.semantic-audit)/'){throw "Unexpected input path $name"}
    }
    $item=Get-Item -LiteralPath $name
    for($node=$item;$node.FullName -ne $PWD.Path;){
        if(!$node -or $node.Attributes -band [IO.FileAttributes]::ReparsePoint){throw "Linked input $name"}
        $node=if($node -is [IO.DirectoryInfo]){$node.Parent}else{$node.Directory}
    }
    $to=Join-Path $dest $name
    $null=New-Item -ItemType Directory -Force (Split-Path $to)
    Copy-Item -LiteralPath $item.FullName -Destination $to
}
function Test-MavenInputs {
    $expected=@{}
    foreach($dep in Import-Csv -LiteralPath "$dest/experiments/maven-inputs.csv"){
        if($expected.ContainsKey($dep.path) -or $dep.path -notmatch '^[\w./-]+\.(pom|jar)$' -or
           $dep.path.Contains('..') -or $dep.path.StartsWith('/')){throw 'Invalid Maven input manifest'}
        $expected[$dep.path]=$dep.sha256
    }
    $actual=@(Get-ChildItem -LiteralPath $cache -Recurse -File | Where-Object Extension -In '.jar','.pom')
    if(!$actual.Count -or $actual.Count -ne $expected.Count){throw 'Unexpected Maven cache contents. Prepare a dedicated target/p23/m2 using -Prepare.'}
    foreach($item in $actual){
        $key=[IO.Path]::GetRelativePath($cache,$item.FullName).Replace('\','/')
        if((Get-FileHash -LiteralPath $item.FullName).Hash -ne $expected[$key]){throw "Maven checksum mismatch: $key"}
    }
    Write-Host "Verified $($actual.Count) Maven JARs and POMs"
}
if(!$Prepare){
    Test-MavenInputs
    foreach($dep in Import-Csv fixtures/web/dependencies.csv){
        $folder=if($dep.group -in 'org.xerial','com.fasterxml.jackson.core'){'lib'}else{'web-lib'}
        $name=".semantic-audit/$folder/$($dep.artifact)-$($dep.version).jar"
        if(!(Test-Path -LiteralPath $name) -or (Get-FileHash -LiteralPath $name).Hash -ne $dep.sha256){
            throw "Missing or invalid $name. See fixtures/web/dependencies.csv."
        }
        $null=New-Item -ItemType Directory -Force "$dest/.semantic-audit/$folder"
        Copy-Item -LiteralPath $name -Destination "$dest/$name"
    }
}
$before=[Environment]::CurrentDirectory
$homeBefore=$env:JAVA_HOME
try {
    $env:JAVA_HOME=$Jdk
    Push-Location $dest
    try {
        [Environment]::CurrentDirectory=$dest
        @(Get-ChildItem -Recurse -File) |Get-FileHash|Export-Csv inputs.csv
        $options=@("-Dmaven.home=$MavenHome","-Dclassworlds.conf=$MavenHome/bin/m2.conf",
            "-Dmaven.multiModuleProjectDirectory=$dest",'-cp',"$MavenHome/boot/*",
            'org.codehaus.plexus.classworlds.launcher.Launcher','-gs','experiments/central.xml',
            '-s','experiments/central.xml','-B','-ntp','-V',"-Dmaven.repo.local=$cache",'-DargLine=-Xmx768m')
        if($Prepare){$options+=@('-C','-Dtest=RunReportTest')}else{$options+='-o'}
        $options+='package'
        [ordered]@{java=$java;arguments=$options;os=[Environment]::OSVersion.VersionString
            powershell="$($PSVersionTable.PSVersion)";prepare=[bool]$Prepare;regression=[bool]$Regression
            seed=$null;budget=4096;externalModelCalls=0}|ConvertTo-Json|Set-Content environment.json
        & $java @options *> maven.log
        if(!(Select-String maven.log -Pattern 'BUILD SUCCESS')){throw 'Maven package failed'}
        Test-MavenInputs
        if($Prepare){Write-Host "Preparation only. Run offline without -Prepare. Cache $cache";return}
        $results=@(Get-ChildItem target/surefire-reports/TEST-*.xml |ForEach-Object {
            $suite=([xml](Get-Content $_.FullName -Raw)).testsuite
            [pscustomobject]@{Suite=$suite.name;Tests=[int]$suite.tests;Failed=[int]$suite.failures
                Errors=[int]$suite.errors;Skipped=[int]$suite.skipped}
        })
        $results|Export-Csv junit.csv
        $passed=($results|Measure-Object Tests -Sum).Sum
        if($passed -lt 103 -or $results.Count -lt 20 -or
           @($results|Where-Object {!$_.Tests -or $_.Failed -or $_.Errors -or $_.Skipped}).Count){throw 'Incomplete Java tests'}
        Write-Host "PASS JUnit $passed, 0 failed, 0 errors, 0 skipped"
        $jar=(Resolve-Path target/semantic-audit.jar).Path
        Get-FileHash $jar|Export-Csv engine.csv
    } finally {
        Pop-Location
        [Environment]::CurrentDirectory=$before
    }
    if($Regression){
        ./fixtures/locks/run.ps1 *> "$dest/runtime.log"
        if(@(Select-String -Path "$dest/runtime.log" -Pattern '^PASS').Count -ne 14){throw 'Lock runtime'}
        Push-Location $dest
        try {
            [Environment]::CurrentDirectory=$dest
            ./experiments/regression.ps1 -Jdk $Jdk -Jar $jar
        } finally {Pop-Location}
    }
    Write-Host "PASS offline package $jar"
} catch {
    $_ |Out-String|Set-Content "$dest/failure.log"
    throw
} finally {
    [Environment]::CurrentDirectory=$before
    $env:JAVA_HOME=$homeBefore
}
