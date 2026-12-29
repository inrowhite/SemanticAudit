#requires -Version 7.4
# Reproduce the two examples using only the project's synthetic lock fixture.
param([string]$Jar='./semantic-audit.jar',[string]$Jdk=$env:JAVA_HOME)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
if ($PWD.Path -ne (Split-Path $PSScriptRoot)) { throw 'Run from the repository root' }
if (!$Jdk) { throw 'Set JAVA_HOME or pass -Jdk' }
$jdkPath=(Resolve-Path -LiteralPath $Jdk).Path
$java=Join-Path $jdkPath bin/java
if (!(& "$jdkPath/bin/javac" -version | Select-String '^javac 21\b')) { throw 'Use a full JDK 21' }
$engine=(Resolve-Path -LiteralPath $Jar).Path
$d=(New-Item -ItemType Directory "target/demo-$([guid]::NewGuid().ToString('N'))").FullName
Write-Host "Demo output $d"
$before=[Environment]::CurrentDirectory
try {
    [Environment]::CurrentDirectory=$PWD.Path
    & $java -jar $engine train fixtures/locks/train "$d/facts.db" > "$d/train.jsonl" 2> "$d/train.log"
    & $java -jar $engine fit "$d/train.jsonl" > "$d/model.json"
    & $java -jar $engine test fixtures/locks/test "$d/facts.db" > "$d/test.jsonl" 2> "$d/test.log"
    foreach ($budget in 4096,1) {
        & $java -jar $engine verify "$d/model.json" "$d/test.jsonl" $budget --summary "$d/run-$budget.json" > "$d/sites-$budget.jsonl" 2> "$d/verify-$budget.log"
        $run=Get-Content "$d/run-$budget.json" -Raw | ConvertFrom-Json
        if ($run.execution -ne 'completed' -or $run.sites -ne 7 -or $run.emitted -ne 14) { throw "Incomplete verification at $budget" }
        foreach ($mode in 'D','Proposed') {
            if ($budget -eq 1) {
                if ($run.coverage -ne 'partial' -or $run.statuses."$mode/unknown" -ne 7 -or
                    $run.reasons."$mode/budget_exhausted" -ne 7) { throw "Budget result changed for $mode" }
            } elseif ($run.coverage -ne 'complete' -or $run.statuses."$mode/witnessed_deviation" -ne 4 -or
                      $run.statuses."$mode/satisfied" -ne 3) { throw "Lock result changed for $mode" }
        }
    }
    $rows=Get-Content "$d/sites-4096.jsonl" | ConvertFrom-Json | Where-Object mode -eq Proposed
    $rows | Select-Object line,status,@{Name='Path';Expression={$_.evidence.path -join ' -> '}} |
        Export-Csv "$d/paths.csv"
    # Compile only Counter.java. Do not execute the resulting classes.
    $null=New-Item -ItemType Directory "$d/empty"
    & "$jdkPath/bin/javac" --release 21 -proc:none -implicit:none -encoding UTF-8 -g:none -classpath "$d/empty" -sourcepath "$d/empty" -d "$d/classes" fixtures/locks/test/Counter.java
    & "$jdkPath/bin/jar" --create --file "$d/counter.jar" --date=2020-01-01T00:00:00Z -C "$d/classes" .
    $archive=& "$PSScriptRoot/p18.ps1" -Jar $engine -Jdk $jdkPath -Archive "$d/counter.jar" -NoLatest
    $quality=Get-Content "$($archive.Directory)/quality.json" -Raw | ConvertFrom-Json
    if ($quality.Reported -ne 1 -or $quality.Totals.Classes -ne 1 -or $quality.Checks.vulnerabilityAssessment -ne 'not_run') {
        throw 'Unexpected archive inventory'
    }
    & $java -jar $engine jar-stats "$d/counter.jar" --compare "$d/test.jsonl" > "$d/comparison.json"
    $compare=(Get-Content "$d/comparison.json" -Raw | ConvertFrom-Json).comparison
    if ($compare.sourceMethods -ne 10 -or $compare.matchedMethods -ne 10) { throw 'Source comparison changed' }
    $summary=[ordered]@{
        directory=$d
        paths="$d/paths.csv"
        inventory="$($archive.Directory)/quality.json"
        deviationLines=@($rows | Where-Object status -eq witnessed_deviation | ForEach-Object line)
        satisfiedLines=@($rows | Where-Object status -eq satisfied | ForEach-Object line)
        budgetExhausted=$run.reasons.'Proposed/budget_exhausted'
        classes=$quality.Totals.Classes
        vulnerabilityAssessment=$quality.Checks.vulnerabilityAssessment
        matchedMethods=$compare.matchedMethods
        model=(Get-FileHash "$d/model.json").Hash
        engine=(Get-FileHash $engine).Hash
    }
    $summary | ConvertTo-Json | Set-Content "$d/summary.json"
    [pscustomobject]$summary
} finally {
    [Environment]::CurrentDirectory=$before
}
