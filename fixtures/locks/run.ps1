$ErrorActionPreference = 'Stop'
$classes = Join-Path $PSScriptRoot ('target/' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $classes | Out-Null
$javac = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/javac' } else { 'javac' }
$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/java' } else { 'java' }
$sources = 'train/Inventory.java','test/Counter.java','oracle/Check.java' |
    ForEach-Object { Join-Path $PSScriptRoot $_ }
& $javac --release 17 -proc:none -d $classes @sources
if ($LASTEXITCODE -ne 0) { throw 'Compilation failed' }
& $java -cp $classes sample.Check
if ($LASTEXITCODE -ne 0) { throw 'Fixture check failed' }
