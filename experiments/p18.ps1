#requires -Version 7.4
param([Parameter(Mandatory)][string[]]$Archive,
      [string[]]$Dependency=@(),
      [switch]$NoLatest,
      [ValidateRange(8,26)][int]$Release=21,
      [string]$Jar='target/semantic-audit-local.jar',
      [string]$Jdk='./.semantic-audit/tools/jdk21.0.13_1')
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$false
$root=Join-Path target/quality ([guid]::NewGuid().ToString('N'))
$null=New-Item -ItemType Directory $root
$java=(Get-Command "$Jdk/bin/java" -CommandType Application).Source
$engine=(Get-FileHash -LiteralPath $Jar).Hash
$depIssues=[ordered]@{}
function Add-DependencyIssue($dep,$stage,$reason,$affected) {
    $key="$($dep.Id)|$stage|$reason"
    if (!$depIssues.Contains($key)) {
        $depIssues[$key]=[pscustomobject]@{Id=$dep.Id;Role='dependency';Hash=$dep.Hash;Stage=$stage;Reason=$reason
            Affected=[Collections.Generic.List[string]]::new()}
    }
    if ($affected -and !$depIssues[$key].Affected.Contains($affected)) {$depIssues[$key].Affected.Add($affected)}
}
function Get-InventoryInput($id,$path,[bool]$overLimit) {
    $item=[pscustomobject]@{Id=$id;Path=$null;Hash=$null;Stage=$null;Reason=$null}
    try {
        if ($overLimit) {$item.Stage='budget';$item.Reason='dependency_limit';return $item}
        $file=Get-Item -LiteralPath $path
        if ($file.PSIsContainer) {throw 'Not a file'}
        if ($file.Length -gt 512MB) {$item.Stage='budget';$item.Reason='archive_bytes';return $item}
        $item.Path=$file.FullName
        $item.Hash=(Get-FileHash -LiteralPath $file.FullName).Hash
    } catch {
        $item.Stage='open';$item.Reason='input_unreadable'
    }
    $item
}
$depHashes=[object[]]::new($Dependency.Count)
$deps=@(for ($d=0;$d -lt $Dependency.Count;$d++) {
    $item=Get-InventoryInput ('D{0:D3}' -f ($d+1)) $Dependency[$d] ($d -ge 64)
    $depHashes[$d]=$item.Hash
    if ($item.Reason) {Add-DependencyIssue $item $item.Stage $item.Reason $null}
    $item
})
function Get-InventoryError($stderr) {
    foreach ($line in $stderr) {
        try {$detail=([string]$line | ConvertFrom-Json -ErrorAction Stop)} catch {continue}
        if ($detail.version -eq 1 -and $detail.kind -eq 'inventory_error' -and
            $detail.role -in 'archive','dependency' -and $detail.stage -in 'open','budget','read','verify' -and
            $detail.reason -cmatch '^[a-z_]+$') {return $detail}
    }
    # An engine failure without a structured input diagnostic does not establish corrupt input.
    [pscustomobject]@{role='archive';stage='scan';reason='engine_error'}
}
function Measure-QualitySum($items,[string]$field) {
    [long](($items | Measure-Object -Property $field -Sum).Sum)
}
function Test-InventoryTotals($r) {
    $main=@($r.layers.application,$r.layers.container,$r.layers.nested)
    foreach ($field in 'classes','methods','bodies','calls') {
        $total=if ($field -eq 'calls') {$r.directCalls} else {$r.$field}
        if ((Measure-QualitySum $main $field) -ne $total) {throw "Layer mismatch $field"}
    }
    $rest=[long](($r.inheritance.unresolved.psobject.Properties.Value | Measure-Object -Sum).Sum)
    if ($r.layers.dependency.calls -or $r.layers.dependency.bodies -or
        $r.graphs -gt $r.bodies -or $r.withLines -gt $r.bodies -or
        $r.directCalls -ne ($r.exactDeclarations+$r.unmatchedDeclarations) -or
        $r.unmatchedDeclarations -ne ($r.links.dependencyMatches+$r.links.ownerNotSupplied+$r.links.declarationNotFound) -or
        $r.links.declarationNotFound -ne ($r.inheritance.superclass+$r.inheritance.superinterface+$rest)) {
        throw 'Inconsistent coverage counters'
    }
    $rest
}
$issues=[Collections.Generic.List[object]]::new()
$layers=[Collections.Generic.List[object]]::new()
$failed=[Collections.Generic.List[object]]::new()
$i=0
$rows=@(foreach ($path in $Archive) {
    $id='A{0:D3}' -f (++$i)
    $primary=Get-InventoryInput $id $path $false
    $hash=$primary.Hash
    if ($primary.Reason) {
        $failed.Add([pscustomobject]@{Id=$id;Role='archive';Hash=$hash;Stage=$primary.Stage;Reason=$primary.Reason})
        continue
    }
    $excluded=@{}
    foreach ($dep in $deps) {
        if ($dep.Reason) {$excluded[$dep.Id]=$dep}
    }
    # Never publish partial JVM state after an exception. Only dependency failures may
    # retry, in a fresh JVM, with at least one fewer input each time (at most 64).
    while ($true) {
        $active=@($deps | Where-Object {!$excluded.ContainsKey($_.Id)})
        $depArgs=@(foreach ($dep in $active) {'--dependency';$dep.Path})
        $raw=& $java -Xmx512m -jar $Jar jar-stats $primary.Path --release $Release @depArgs 2>&1
        if (!$LASTEXITCODE) {break}
        $errorInfo=Get-InventoryError $raw
        if ($errorInfo.role -ne 'dependency') {
            $failed.Add([pscustomobject]@{Id=$id;Role=$errorInfo.role;Hash=$hash;Stage=$errorInfo.stage;Reason=$errorInfo.reason})
            break
        }
        if ($errorInfo.ordinal -lt 1 -or $errorInfo.ordinal -gt $active.Count) {throw "Invalid dependency ordinal for $id"}
        $dep=$active[$errorInfo.ordinal-1]
        # Cumulative entry, method and expansion limits can depend on this particular main input.
        if ($errorInfo.reason -notin 'entry_limit','method_limit','expanded_bytes_limit') {
            $dep.Stage=$errorInfo.stage;$dep.Reason=$errorInfo.reason
        }
        $excluded[$dep.Id]=[pscustomobject]@{Id=$dep.Id;Hash=$dep.Hash;Stage=$errorInfo.stage;Reason=$errorInfo.reason}
    }
    if ($LASTEXITCODE) {continue}
    foreach ($dep in $excluded.Values | Sort-Object Id) {Add-DependencyIssue $dep $dep.Stage $dep.Reason $id}
    $r=$raw | ConvertFrom-Json
    if ($r.version -ne 2 -or $r.release -ne $Release -or $hash -ne $r.sha256 -or
        $r.dependencyDiagnostics.Count -ne $active.Count -or
        ($r.dependencyHashes -join ',') -ne ($active.Hash -join ',')) {throw "Unexpected inventory $id"}
    for ($d=0;$d -lt $active.Count;$d++) {
        foreach ($reason in $r.dependencyDiagnostics[$d].psobject.Properties.Name) {
            if ($reason -notmatch '^dependency_(module_info_skipped|versioned_entry_skipped|base_entry_replaced)$') {
                Add-DependencyIssue $active[$d] 'declarations' $reason $id
            }
        }
    }
    $rest=Test-InventoryTotals $r
    $raw | Set-Content "$root/$id.json" -Encoding utf8NoBOM
    foreach ($name in 'application','container','nested','dependency') {
        $v=$r.layers.$name
        $layers.Add([pscustomobject]@{Id=$id;Layer=$name;Classes=$v.classes;Methods=$v.methods
            Bodies=if ($name -ne 'dependency') {$v.bodies}
            Calls=if ($name -ne 'dependency') {$v.calls}})
    }
    $state=if (!$r.classes) {'no_parsed_classes'} elseif ($excluded.Count) {'partial'} else {'counted'}
    foreach ($item in $r.diagnostics.psobject.Properties) {
        $kind=if ($item.Name -match '^(dependency_)?(module_info_skipped|versioned_entry_skipped|base_entry_replaced)$') {
            'selection'
        } else {
            if ($r.classes) {$state='partial'}
            'diagnostic'
        }
        $issues.Add([pscustomobject]@{Id=$id;Kind=$kind;Reason=$item.Name;Count=$item.Value})
    }
    foreach ($item in $r.inheritance.unresolved.psobject.Properties) {
        $issues.Add([pscustomobject]@{Id=$id;Kind='inheritance';Reason=$item.Name;Count=$item.Value})
    }
    [pscustomobject]@{Id=$id;Hash=$hash;Layout=$r.layout;State=$state;UsedDependencies=@($active|ForEach-Object Id)
        Classes=$r.classes;Methods=$r.methods
        Bodies=$r.bodies;Graphs=$r.graphs;WithLines=$r.withLines;Direct=$r.directCalls;Local=$r.exactDeclarations
        Dependency=$r.links.dependencyMatches;Inherited=$r.inheritance.superclass+$r.inheritance.superinterface
        OwnerAbsent=$r.links.ownerNotSupplied;Unresolved=$rest;Dynamic=$r.dynamicCalls}
})
$totals=[ordered]@{}
foreach ($field in 'Classes','Methods','Bodies','Graphs','WithLines','Direct','Local','Dependency','Inherited','OwnerAbsent','Unresolved','Dynamic') {
    $totals[$field]=Measure-QualitySum $rows $field
}
function Format-Coverage($n,$d) {
    if (!$d) {return '不适用'}
    "$n / $d ($([math]::Round(100*$n/$d,2))%)"
}
$checks=[ordered]@{
    archiveStructure=if (!$rows.Count) {'failed'} elseif ($failed.Count) {'partial'} else {'performed'}
    dependencyBodies='not_run'
    runtimeDispatch='not_run'
    businessSemantics='not_run'
    vulnerabilityAssessment='not_run'
    sourceComparison='not_run'
}
$coverage=[ordered]@{Counted=@($rows|Where-Object State -eq counted).Count
    Partial=@($rows|Where-Object State -eq partial).Count
    NoParsedClasses=@($rows|Where-Object State -eq no_parsed_classes).Count;Failed=$failed.Count}
if (($coverage.Values | Measure-Object -Sum).Sum -ne $Archive.Count) {throw 'Archive accounting mismatch'}
$report=[ordered]@{Version=2;Release=$Release;Requested=$Archive.Count;Reported=$rows.Count
    Failed=$failed;Checks=$checks;Dependencies=$depHashes;Totals=$totals;Archives=$rows;Layers=$layers;Reasons=$issues
    Coverage=$coverage;DependencyIssues=@($depIssues.Values)}
$report | ConvertTo-Json -Depth 6 | Set-Content "$root/quality.json"
$rows | Export-Csv "$root/archives.csv"
$layers | Export-Csv "$root/layers.csv"
$issues | Export-Csv "$root/reasons.csv"
$t=$totals
$doc=@(
    '# 归档结构质量报告'
    ''
    "Java $Release 读取视图。请求 $($Archive.Count) 个归档，生成 $($rows.Count) 份结构统计，失败 $($failed.Count) 个。各包独立统计，合计不去重。"
    "结构统计执行状态为 $($checks.archiveStructure)。完整计数 $($coverage.Counted)，部分计数 $($coverage.Partial)，无可解析类 $($coverage.NoParsedClasses)，失败 $($coverage.Failed)。"
    ''
    '**未执行漏洞检测、业务语义判断、源码对照、运行时分派验证或外部依赖方法体分析。** 此报告不能用于判断系统是否安全。'
    ''
    "共 $($t.Classes) 个类、$($t.Methods) 个方法声明。控制流图覆盖已读取方法体 $(Format-Coverage $t.Graphs $t.Bodies)，含行号的方法体 $(Format-Coverage $t.WithLines $t.Bodies)。"
    ''
    '|编号|布局|统计状态|类|方法|图 / 方法体|有行号 / 方法体|'
    '|---|---|---|---:|---:|---|---|'
    foreach ($row in $rows) {
        "|$($row.Id)|$($row.Layout)|$($row.State)|$($row.Classes)|$($row.Methods)|$(Format-Coverage $row.Graphs $row.Bodies)|$(Format-Coverage $row.WithLines $row.Bodies)|"
    }
    foreach ($err in $failed) {"|$($err.Id)|未知|失败 $($err.Role) / $($err.Stage) / $($err.Reason)|—|—|—|—|"}
    ''
    'counted 表示取得结构计数，partial 表示存在额外诊断，no_parsed_classes 表示没有解析出类。编号与 SHA-256 的映射保存在 quality.json。'
    if ($depIssues.Count) {
        ''
        '## 依赖诊断'
        ''
        'declarations 表示声明索引存在缺口。其他阶段失败的依赖已从对应主包统计中排除。共享预算触顶只说明该次组合超限。'
        ''
        '|角色|编号|阶段|原因|受影响主包|'
        '|---|---|---|---|---|'
        foreach ($issue in $depIssues.Values) {
            "|$($issue.Role)|$($issue.Id)|$($issue.Stage)|$($issue.Reason)|$($issue.Affected -join ', ')|"
        }
    }
    ''
    '## 分层'
    ''
    '普通包的 application 仅指主包，业务归属未知。容器和内嵌库计入主报告。显式依赖仅建声明索引，按每份报告单列，不计入主包总数。'
    ''
    '|编号|层|类|声明|方法体|直接调用|'
    '|---|---|---:|---:|---:|---:|'
    foreach ($l in $layers) {
        if ($l.Classes) {"|$($l.Id)|$($l.Layer)|$($l.Classes)|$($l.Methods)|$($l.Bodies)|$($l.Calls)|"}
    }
    ''
    '## 调用声明'
    ''
    "直接调用 $($t.Direct) 次，其中主包精确匹配 $($t.Local)，外部依赖匹配 $($t.Dependency)，继承候选 $($t.Inherited)，缺少声明所属类型 $($t.OwnerAbsent)，其他未解析 $($t.Unresolved)。另有动态调用 $($t.Dynamic) 次。"
    ''
    '继承候选只表示静态声明关系。缺失类型可能来自未提供的 JDK 或其他依赖。动态调用单列。'
    ''
    '|编号|直接调用|主包匹配|外部依赖|继承候选|缺少类型|其他未解析|动态调用|'
    '|---|---:|---:|---:|---:|---:|---:|---:|'
    foreach ($r in $rows) {"|$($r.Id)|$($r.Direct)|$($r.Local)|$($r.Dependency)|$($r.Inherited)|$($r.OwnerAbsent)|$($r.Unresolved)|$($r.Dynamic)|"}
    ''
    '## 选择、跳过和未解析原因'
    ''
    'selection 记录版本选择或模块描述符跳过，diagnostic 记录读取限制，inheritance 细分其他未解析调用。各项单位不同，不能相加。'
    ''
    '|编号|类别|原因|计数|'
    '|---|---|---|---:|'
    foreach ($q in $issues) {"|$($q.Id)|$($q.Kind)|$($q.Reason)|$($q.Count)|"}
)
$doc | Set-Content "$root/report.md"
$manifest=[ordered]@{Version=1;Directory=$root;Engine=$engine;Script=(Get-FileHash $PSCommandPath).Hash
    Jdk=(& $java -version 2>&1 | Out-String).Trim();OS=[Environment]::OSVersion.VersionString
    PowerShell=$PSVersionTable.PSVersion.ToString();HeapMiB=512;Release=$Release
    Split='inventory-only';Seed=$null;Model=$null;ExternalCalls=0
    Files=@(Get-FileHash "$root/*" | Select-Object @{n='Name';e={Split-Path $_.Path -Leaf}},Hash)}
$manifest | ConvertTo-Json -Depth 4 | Set-Content "$root/manifest.json"
if (!$NoLatest) {Copy-Item "$root/manifest.json" target/quality/latest.json}
[pscustomobject]@{Directory=$root;Reported=$rows.Count;Failed=$failed.Count;Totals=$totals}
