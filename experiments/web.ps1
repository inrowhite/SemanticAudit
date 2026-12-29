#requires -Version 7.4
param([string]$Jar = 'target/semantic-audit-local.jar',
      [string]$Jdk = './.semantic-audit/tools/jdk21.0.13_1',
      [switch]$PrepareDependencies)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$java = Join-Path $Jdk 'bin/java'
$javac = Join-Path $Jdk 'bin/javac'
$root = 'target/web'
$null = New-Item -ItemType Directory -Force $root
$paths = foreach ($dep in Import-Csv fixtures/web/dependencies.csv) {
    $file = "$($dep.artifact)-$($dep.version).jar"
    $dir = if ($dep.group -in 'org.xerial','com.fasterxml.jackson.core') { '.semantic-audit/lib' } else { '.semantic-audit/web-lib' }
    $path = Join-Path $dir $file
    if (!(Test-Path -LiteralPath $path) -and $PrepareDependencies) {
        $null = New-Item -ItemType Directory -Force $dir
        $url = "https://repo.maven.apache.org/maven2/$($dep.group.Replace('.','/'))/$($dep.artifact)/$($dep.version)/$file"
        Invoke-WebRequest -Uri $url -OutFile "$path.part"
        if ((Get-FileHash "$path.part").Hash -ne $dep.sha256) { throw "Checksum mismatch $file" }
        Move-Item -LiteralPath "$path.part" -Destination $path
    }
    if (!(Test-Path -LiteralPath $path)) { throw "Missing $file. Prepare explicitly with -PrepareDependencies." }
    if ((Get-FileHash $path).Hash -ne $dep.sha256) { throw "Checksum mismatch $file" }
    (Resolve-Path $path).Path
}
if ($PrepareDependencies) { Write-Output "Verified $($paths.Count) dependencies"; return }

# Separate JVMs. The predictor receives only the dependency list and fixed sample source.
& $java -jar $Jar web-pilot @paths > "$root/predicted.json"
$classes = Join-Path $root ('classes-' + [guid]::NewGuid().ToString('N'))
$cp = $paths -join [IO.Path]::PathSeparator
& $javac -encoding UTF-8 -proc:none -cp $cp -d $classes fixtures/web/src/Pilot.java fixtures/web/oracle/Observe.java
& $java -cp ($classes + [IO.Path]::PathSeparator + $cp) pilot.Observe > "$root/observed.json"

$p = Get-Content "$root/predicted.json" -Raw | ConvertFrom-Json -AsHashtable
$o = Get-Content "$root/observed.json" -Raw | ConvertFrom-Json -AsHashtable
if ($p.sha256 -ne (Get-FileHash fixtures/web/src/Pilot.java).Hash) { throw 'Source changed during run' }
if ($p.cases.Count -ne 8 -or $o.Count -ne 8) { throw 'Expected eight requests' }
$rows = foreach ($key in $p.cases.Keys) {
    $case = $p.cases[$key]
    $expected = if ($key.StartsWith('blank/')) { 'input_rejected' } else { 'query_predicted' }
    $match = $o.Contains($key) -and ($case.events -join '|') -ceq ($o[$key] -join '|') -and $case.status -ceq $expected
    [pscustomobject]@{
        Case = $key
        Status = $case.status
        Matched = $match
        Steps = $case.steps.Count
        Bindings = ($case.bindings | ForEach-Object { $_.comparison }) -join ','
        Trace = $case.events -join ' -> '
    }
}
$rows | Export-Csv "$root/comparison.csv"
if ($rows.Matched -contains $false) { throw 'Trace mismatch, inspect target/web/comparison.csv' }
if ($p.cases['/operator-copy'].bindings[0].comparison -ne 'different_actor' -or
    $p.cases['/ticket-copy'].bindings[0].comparison -ne 'different_job' -or
    $p.cases['/local'].steps.boundary -notcontains 'self' -or
    $p.cases['/preview'].bindings[0].origin -ne 'implicit') { throw 'Binding or boundary mismatch' }
$partial = $p.incompleteProfile
if ($partial.status -ne 'unknown' -or $partial.gaps -notcontains 'method_configuration_unknown' -or
    $partial.bindings.Count -ne 0) { throw 'Incomplete configuration must remain unknown' }
$queue = @($p.cases.Values | Where-Object status -eq 'unknown') + @($partial)
$queue | ForEach-Object {
    [pscustomobject]@{Route=$_.route; Reason=$_.gaps -join ','; Steps=$_.steps.Count; SourceHash=$p.sha256}
} | Export-Csv "$root/review.csv"
$rows
