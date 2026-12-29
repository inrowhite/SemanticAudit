# Three ways to use SemanticAudit · 三种输入与输出

[English](../README.md) · [简体中文](../README.zh-CN.md) · [Examples](examples.md) · [Limitations](limitations.md)

|Input · 输入|Question · 可回答的问题|Output · 输出|
|---|---|---|
|Separate training and test sources · 独立训练与测试源码|Does each modeled exit release the same lock? · 在已建模的退出路径上，释放的是同一把锁吗？|Site verdicts and paths · 站点判定与路径|
|A JAR · 单个归档|Which classes and calls were readable? · 读到了哪些类和调用？|Counts and diagnostics · 结构计数与诊断|
|A fixture JAR and its source snapshot · 受控包与同源快照|Where do the two representations agree? · 两端哪些事实一致？|Matches and gaps · 匹配项与缺口|

## 1. Source protocols · 源码协议

```mermaid
flowchart TD
    A["Training sources"] --> B["train · javac facts"]
    B --> C["fit · learn roles and rules"]
    C --> D["Frozen model"]
    E["Test sources"] --> F["test · javac facts"]
    D --> G["verify · receiver and exit paths"]
    F --> G
    G --> H["Site JSONL and run summary"]
    H --> I["report · coverage and counts"]
    H --> J["Fixture scoring"]
    K["Oracle labels"] --> J
```

The front end disables annotation processing. Each split produces a local SQLite record and an IR v8 JSONL snapshot. Only the training snapshot reaches `fit`. The verifier emits one row per mode at each applicable lock site, using the explicit contract (D) and the learned protocol (Proposed). Unresolved calls and exhausted budgets can leave paths unknown.

前端关闭注解处理，分别生成本地 SQLite 记录与 IR v8 快照。只有训练快照参与拟合。静态验证从每个适用的锁获取站点出发，跟踪同一对象及退出路径，分别报告显式契约 D 和学习方案 Proposed 的结果。未解析调用和预算耗尽可能使判定未知。样本评分单独读取标签。

## 2. Read-only inventory · 只读结构盘点

```mermaid
flowchart LR
    A["JAR"] --> B["jar-stats"]
    C["Optional dependencies"] -->|Declarations only| B
    B --> D["Classes, methods and calls"]
    B --> E["Coverage gaps and diagnostics"]
```

The reader selects a release view, inspects class files without loading target classes and reports structural counts. No source snapshot is required. The P18 quality report records runtime dispatch, business semantics and vulnerability assessment as `not_run`.

读取器按指定 Java 版本选择归档条目，无需源码。它只读处理类文件，不加载或执行目标类。显式依赖仅补充声明。P18 质量报告将运行时分派、业务语义和漏洞评估保留为 `not_run`。

## 3. Controlled comparison · 受控双前端对照

```mermaid
flowchart TD
    A["One controlled source fixture"] --> B["test · source snapshot"]
    A --> C["Explicit javac and jar commands"]
    C --> D["Matching fixture JAR"]
    B --> E["jar-stats --compare"]
    D --> E
    B --> F["counter-compare"]
    D --> F
    E --> G["JVM signatures and call counts"]
    F --> H["Supported counter effects and abstentions"]
```

Both comparisons require a test snapshot from the same fixture. Keep the source and build inputs together to establish provenance. Shared JVM signatures alone cannot establish it. `counter-compare` checks a narrow set of integer field operations in plain fixture JARs. A structural match cannot prove equivalent behavior.

两种对照都需要同源测试快照。样本脚本只编译显式列出的受控文件。应保留源码和编译输入记录，仅凭 JVM 签名相同无法确认同源。`counter-compare` 只比较普通样本 JAR 中有限的整数字段操作。结构匹配不能证明行为等价。

[Module design · 模块设计](architecture.md) · [Data contracts · 数据契约](data.md) · [Experiment index · 实验索引](../experiments/README.md)
