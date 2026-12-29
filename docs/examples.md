# Read a finding · 读懂一次判定

[Quick start](../README.md) · [中文入口](../README.zh-CN.md) · [Demo source](../experiments/demo.ps1) · [Data contract](data.md)

Start at the source root with `$jar` set by either quick start. The demo needs a full JDK 21 and the matching source fixtures. The CLI itself runs with the JDK and executable JAR alone. This walkthrough needs no Maven install or network.

在源码根目录使用首页设置的 `$jar`。演示只读取仓库的受控样本。每次创建独立输出，日志和快照留在本地，不更新已有索引。

```powershell
$demo = ./experiments/demo.ps1 -Jar $jar -Jdk $env:JAVA_HOME
Import-Csv $demo.paths | Format-Table -Wrap
Get-Content "$($demo.directory)/run-1.json" -Raw
(Get-Content $demo.inventory -Raw | ConvertFrom-Json).Checks
```

## 1. Follow a path · 沿路径复核

`train` extracts [Inventory.java](../fixtures/locks/train/Inventory.java). Only its facts go to `fit`. The frozen model and the separate `test` snapshot of [Counter.java](../fixtures/locks/test/Counter.java) go to `verify`. The demo never reads an oracle. Compare two excerpts from `sites-4096.jsonl`, reduced to the fields needed here.

```json
{"mode":"Proposed","line":14,"status":"witnessed_deviation","evidence":{"object":"param[0]","path":["L14 acquire param[0]","L15 skip=true","L15 return","exit return"]}}
```

```json
{"mode":"Proposed","line":29,"status":"satisfied","evidence":{"path":["L28 local@690=param[0]","L29 acquire param[0]","L30 empty=true","L30 return","L31 release param[0]","exit return"]}}
```

Line 14 has a modeled exit with an outstanding acquisition. Line 29 uses an alias in `finally`. Look at [lines 44–46](../fixtures/locks/test/Counter.java#L44-L46) for another distinction. The release covers only the second object. A count of method names misses that distinction.

第 14 行的路径在释放前返回。第 29 行经由别名在 `finally` 中释放。第 44 行和第 45 行拿到两把不同的锁，释放第二把无法满足第一把的义务。先确认锁的所有权与建模假设，再决定是否需要修改程序。

|Mode · 策略|Deviation lines · 偏离行号|Satisfied lines · 满足行号|
|---|---|---|
|D · explicit contract|14, 21, 44, 50|29, 35, 45|
|Proposed · learned protocol|14, 21, 44, 50|29, 35, 45|

## 2. Account for missing evidence · 保留不确定性

The second pass gives the same verifier one step per method. Read `run-1.json` before interpreting an empty path. Selected fields follow.

```json
{"execution":"completed","coverage":"partial","budget":1,"sites":7,"statuses":{"D/unknown":7,"Proposed/unknown":7},"reasons":{"D/budget_exhausted":7,"Proposed/budget_exhausted":7}}
```

`unknown` records missing evidence on an applicable path. `abstained` records a withheld decision, for example when there is no usable role or rule. Neither counts as satisfaction. In [P22](../experiments/p22.md) two known roles were left unassigned. Labels marked unknown are a separate scoring category.

此轮执行成功，路径证据却不足。`unknown` 表示相关证据不足，`abstained` 表示策略弃判。标签自身未知又是另一种情况。退出码 0 表示完成或显示帮助，1 表示执行失败，2 表示用法错误。

## 3. Inventory and compare · 先盘点，再对照

The demo explicitly compiles only `Counter.java` with annotation processing and implicit compilation disabled. It packages one class and never runs it. The read-only inventory under `target/quality` records the checks performed for that pass.

```json
{"archiveStructure":"performed","dependencyBodies":"not_run","runtimeDispatch":"not_run","businessSemantics":"not_run","vulnerabilityAssessment":"not_run","sourceComparison":"not_run"}
```

A separate `jar-stats --compare` call pairs this JAR with its own test snapshot. In `comparison.json`, 10 of 10 source methods match. This measures structure. For controlled integer effects, see the separate [P14 experiment](../experiments/p14.md).

只读盘点可独立进行，`not_run` 表示没有执行该项检查。随后另一次命令传入同源测试快照，对上 10 个源码方法。相同签名无法证明行为相同。
