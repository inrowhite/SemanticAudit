#requires -Version 7.4
param([string]$Jar='target/semantic-audit-local.jar',
      [string]$Jdk='./.semantic-audit/tools/jdk21.0.13_1',
      [string]$LibraryDir)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$root=Join-Path 'target/behavior' ([guid]::NewGuid().ToString('N'))
$null=New-Item -ItemType Directory "$root/empty"
$java=Join-Path $Jdk 'bin/java'
$javac=Join-Path $Jdk 'bin/javac'
$pack=Join-Path $Jdk 'bin/jar'
$timer=[Diagnostics.Stopwatch]::StartNew()
$variants='original','renamed'
$matrix=foreach ($v in $variants) {
    $dir="fixtures/behavior/$v"
    & $java -jar $Jar test $dir "$root/facts.db" > "$root/$v.jsonl"
    foreach ($release in 8,17,21) {
        foreach ($mode in 'debug','stripped') {
            $id="$v-$release-$mode"
            $flag=if ($mode -eq 'debug') {'-g'} else {'-g:none'}
            $null=New-Item -ItemType Directory "$root/$id"
            & $javac --release $release -proc:none -implicit:none -encoding UTF-8 -classpath "$root/empty" -sourcepath "$root/empty" $flag -d "$root/$id" "$dir/Meter.java"
            & $pack --create --file "$root/$id.jar" --date=2020-01-01T00:00:00Z -C "$root/$id" .
            foreach ($ext in 'json','replay') {
                & $java -Xmx512m -jar $Jar counter-compare "$root/$v.jsonl" "$root/$id.jar" > "$root/$id.$ext"
            }
            $output=(Get-FileHash "$root/$id.json").Hash
            if ($output -ne (Get-FileHash "$root/$id.replay").Hash) {throw "Replay mismatch $id"}
            [pscustomobject]@{Id=$id;Variant=$v;Release=$release;Mode=$mode;Source=(Get-FileHash "$root/$v.jsonl").Hash
                Archive=(Get-FileHash "$root/$id.jar").Hash;Output=$output}
        }
    }
}
$timer.Stop()
# Gold is evaluated outside Java and only after the last replay.
$gold=Import-Csv fixtures/behavior/oracle/roles.csv
if ($gold.Count -ne 16 -or $matrix.Count -ne 12) {throw 'Unexpected fixture size'}
$byName=@{}
$metrics=foreach ($item in $matrix) {
    $id=$item.Id; $v=$item.Variant
    $r=Get-Content "$root/$id.json" -Raw|ConvertFrom-Json
    if ($r.version -ne 1 -or $r.archive -ne $item.Archive -or $r.rows.Count -ne $gold.Count -or $r.generated -ne 1) {
        throw "Incomplete comparison $id"
    }
    $methods=@{}
    foreach ($row in $r.rows) {$methods.Add($row.id.Split('#')[-1].Split('(')[0],$row)}
    $vectors=0
    foreach ($g in $gold) {
        $row=$methods[$g.$v]
        $field=if ($v -eq 'original') {$g.field} else {$g.alias}
        $expected=switch ($g.expected) {both {'match'} binary {'binary_only'} unknown {'both_unknown'} default {throw 'Bad label'}}
        if (!$row -or $row.status -ne $expected) {throw "Unexpected $id $($g.original) $($row.status)"}
        foreach ($side in 'source','binary') {
            $e=$row.$side.effect
            if ($g.expected -eq 'unknown' -or ($side -eq 'source' -and $g.expected -eq 'binary')) {
                if ($e -or !$row.$side.reason) {throw "Unexplained abstention $id"}
            } elseif (!$e -or $e.field -cne "lab.Meter#$field" -or $e.type -ne $g.type -or
                $e.slot -ne [int]$g.slot -or $e.delta -ne [int]$g.delta -or $e.chain.Count -ne [int]$g.depth) {
                throw "Effect mismatch $id $side $($g.original)"
            }
        }
        if ($g.expected -eq 'both' -and [int]$g.delta -ne 0) {
            if ($null -eq $row.cosine -or [math]::Abs(1-$row.cosine) -gt 1e-10) {throw "Vector mismatch $id"}
            $vectors++
        }
        if ($v -eq 'renamed') {
            $base=$byName["original-$($item.Release)-$($item.Mode)"][$g.original]
            if ($base.binaryShape -cne $row.binaryShape) {throw "Rename mismatch $id"}
        }
    }
    $byName.Add($id,$methods)
    [pscustomobject]@{Id=$id;Matches=$r.counts.match;BinaryOnly=$r.counts.binary_only
        BothUnknown=$r.counts.both_unknown;Vectors=$vectors;Generated=$r.generated}
}
$rename=foreach ($g in $gold) {
    $a=$byName['original-21-stripped'][$g.original]
    $b=$byName['renamed-21-stripped'][$g.renamed]
    if ($a.binaryShape) {
        [pscustomobject]@{Method=$g.original;Alias=$g.renamed;Shape=$a.binaryShape;SameShape=($a.binaryShape -ceq $b.binaryShape)
            VectorChanged=if ($a.binaryVectorHash) {$a.binaryVectorHash -cne $b.binaryVectorHash}}
    }
}
$metrics | Export-Csv "$root/metrics.csv"
$rename | Export-Csv "$root/rename.csv"
# Optional local libraries are inventory-only. Do not pass them to counter-compare.
$inventory=@()
if ($LibraryDir) {
    $files=@(Get-ChildItem -LiteralPath $LibraryDir -File -Filter '*.jar' | Sort-Object Name)
    if (!$files.Count) {throw 'No local jars'}
    $inventory=@(foreach ($file in $files) {
        $raw=& $java -Xmx512m -jar $Jar jar-stats $file.FullName --release 21
        $s=$raw | ConvertFrom-Json
        if ($s.sha256 -ne (Get-FileHash -LiteralPath $file.FullName).Hash) {throw 'Input changed'}
        [pscustomobject]@{Hash=$s.sha256;Classes=$s.classes;Methods=$s.methods;Bodies=$s.bodies;Graphs=$s.graphs
            Diagnostics=($s.diagnostics | ConvertTo-Json -Compress)}
    })
    $inventory | Export-Csv "$root/inventory.csv"
}
$manifest=[ordered]@{Version=1;Directory=$root;Jdk=(& $java -version 2>&1 | Out-String).Trim()
    Jar=(Get-FileHash $Jar).Hash;Script=(Get-FileHash $PSCommandPath).Hash;Gold=(Get-FileHash fixtures/behavior/oracle/roles.csv).Hash
    OS=[Environment]::OSVersion.VersionString;CPU=$env:PROCESSOR_IDENTIFIER;ExternalCalls=0;Seed=$null
    ElapsedMs=$timer.ElapsedMilliseconds;Matrix=$matrix;Inventory=$inventory
    Metrics=(Get-FileHash "$root/metrics.csv").Hash;Rename=(Get-FileHash "$root/rename.csv").Hash}
$manifest | ConvertTo-Json -Depth 5 | Set-Content "$root/manifest.json"
$manifest | ConvertTo-Json -Depth 5 | Set-Content target/behavior/latest.json
$metrics
