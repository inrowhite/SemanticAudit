# SemanticAudit

[English](README.md) · 简体中文 · [架构图](docs/architecture-map.md) · [自动化检查](docs/ci.md) · [逐步示例](docs/examples.md) · [实验索引](experiments/README.md) · [发行说明](docs/release-notes.md) · [P28～P35 研究进展](research/README.md)

SemanticAudit 是面向 Java 开发者和静态分析研究者的离线研究框架。它从项目内的训练源码学习调用约定，再到独立测试源码中检查对象和退出路径。你可以从 JSONL 里的文件、行号和路径证据回到源码复核。

**Alpha 本地候选 · 0.1.0-alpha.1**。已验证范围以受控样本为限。静态路径和统计偏离都需要人工解释。仅提供 JAR 时可以盘点结构，无法据此判定是否存在漏洞。

## 从一次提前返回看起

[训练样本](fixtures/locks/train/Inventory.java)的四个方法都在退出前释放了拿到的锁。到了 [Counter.adjust](fixtures/locks/test/Counter.java#L13-L18)，封装方法换了名字。

```java
public void adjust(Lock key, boolean skip) {
    pin(key);
    if (skip) return;
    value++;
    unpin(key);
}
```

第 14 行 `pin(key)` 正常返回后，如果第 15 行的 `skip` 为真，方法会绕过 `unpin(key)`。因此这条路径在获取点留下 `witnessed_deviation`。在 [snapshot](fixtures/locks/test/Counter.java#L27-L32) 中，`finally` 通过别名释放了同一把锁，结果为 `satisfied`。

## 选择一种运行方式

以下命令使用 PowerShell 7.4+，请将 `JAVA_HOME` 设为完整 JDK 21 的安装目录。复现环境为 Windows 11、PowerShell 7.7、Corretto 21.0.13.1 和 Maven 3.9.9。其他平台及全新机器的联网安装尚未验证。

### 已有单个 JAR

CLI 只需完整 JDK 21 和 `semantic-audit.jar`。请将已有的本地候选包放在当前目录，用配套的 `SHA256SUMS` 核对摘要。源码树不含发行包，目前没有公开下载地址。要运行下方演示，请在源码根目录执行这些命令。

```powershell
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$jar = (Resolve-Path ./semantic-audit.jar).Path
Get-FileHash -Algorithm SHA256 $jar
& "$env:JAVA_HOME/bin/java" -jar $jar --version
& "$env:JAVA_HOME/bin/java" -jar $jar --help
& "$env:JAVA_HOME/bin/java" -jar $jar verify --help
```

### 从源码构建

另需 Maven 3.9.x，将 `MAVEN_HOME` 设为安装目录。请在源码根目录执行。已有完整离线依赖时直接跳到构建步骤。可从可信的已准备环境按原相对位置复制 `target/p23/m2`、`.semantic-audit/lib` 和 `.semantic-audit/web-lib`。保留 Maven 仓库标识 `central-only`。

**仅在允许联网且需要准备依赖时运行以下两条命令。** 第一条从 [Maven Central](experiments/central.xml) 准备构建插件和测试依赖，只运行指定的报告测试。第二条下载并校验 [Web 清单](fixtures/web/dependencies.csv)中的 21 份依赖。准备阶段生成的包不用于验收。

```powershell
./experiments/build.ps1 -Jdk $env:JAVA_HOME -MavenHome $env:MAVEN_HOME -Prepare
./experiments/web.ps1 -Jdk $env:JAVA_HOME -PrepareDependencies
```

**离线构建并运行完整 Java 测试。** 每次使用新目录。若依赖缺失或测试被跳过，构建脚本会停止。要一并复跑受控实验，可在构建命令末尾加上 `-Regression`。

```powershell
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$id = [guid]::NewGuid().ToString('N')
./experiments/build.ps1 -Jdk $env:JAVA_HOME -MavenHome $env:MAVEN_HOME -Run $id
$jar = (Resolve-Path "target/p23/$id/main/target/semantic-audit.jar").Path
& "$env:JAVA_HOME/bin/java" -jar $jar --version
& "$env:JAVA_HOME/bin/java" -jar $jar --help
```

## 复现受控样本

任选上面一种方式设置好 `$jar` 后，在同一 PowerShell 会话的源码根目录运行。演示使用仓库自带样本，每次写入新目录。

```powershell
./experiments/demo.ps1 -Jar $jar -Jdk $env:JAVA_HOME
```

|观察项|如何解读|
|---|---|
|锁协议|7 个获取站点。显式契约 D 和学习方案 Proposed 各有 4 个偏离、3 个满足。可从 `paths.csv` 查看 Proposed 的路径。[运行时的 14 项断言](fixtures/locks/README.md)另行统计。|
|缩小路径预算|每方法预算从 4096 降到 1 时，两组各有 7 个 `unknown`，原因为 `budget_exhausted`。缺少可用角色或规则时可能 `abstained`。两者都不能计为满足。|
|受控 JAR|只读盘点得到 1 个类，漏洞评估为 `not_run`，即未执行。另一次对照提供同源快照后，10 个源码方法全部匹配。|

CLI 的标准输出用于结果，标准错误用于诊断和运行摘要。退出码 `0` 表示命令完成或帮助已显示，`1` 表示运行失败，`2` 表示用法错误。即使成功，也请先核对 `execution`、`coverage` 和未知原因。详见[逐步示例与脱敏输出](docs/examples.md)。

使用自己的源码时，请将 UTF-8 训练和测试目录分开，只用训练快照拟合。保留 `oracle` 目录供评分，避免混入源码输入。快照可能含源码和注释，请留在本地。

## 学习方法在哪些样本上有帮助

[P22 合成留出实验](experiments/p22.md)由独立子代理设计，未开展第三方真实项目盲测。对训练中从未出现的签名，Proposed 命中 7 个协议偏离中的 6 个，EXACT 命中 2 个。放到完整留出集，显式契约 D 和 Proposed 都命中 **11/12** 个协议偏离，在 8 个满足站点上均为 0 误报。另有 3 个未知标签站点。

Proposed 在 18 个已知方法角色中判对 12 个、错分 4 个、弃判 2 个。误导命名家族的 4 个角色全部错分。[floorDrop](fixtures/study/test/Dispatch.java#L108) 的接收对象不明确，导致一个偏离未报警。这组数据支持零频样本上的召回改善，尚无降低误报或抵抗误导命名的证据。

## 继续阅读

- [架构与三种输入](docs/architecture-map.md) · [IR v8 与报告 v2](docs/data.md) · [已知局限](docs/limitations.md)
- [实验索引](experiments/README.md) · [发行说明](docs/release-notes.md) · [P28～P35 研究进展](research/README.md) · [贡献指南](CONTRIBUTING.md) · [变更记录](CHANGELOG.md)
- 项目采用 [Apache-2.0](LICENSE)。参阅[项目声明](NOTICE)、[第三方组件](THIRD_PARTY.md)及[发布范围](docs/scope.md)。请将数据库、快照和详细报告留在本地。
