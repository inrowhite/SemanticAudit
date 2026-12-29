# P3 锁协议验证 · 2026-12-18

在项目根目录执行 `./experiments/locks.ps1 | Format-Table`。Windows、JDK 21.0.13.1、IR v3、模型 v2、验证预算每方法 4096 个节点。确定性流程，无随机种子，外部模型调用为零。沿用 [P2 参数](locks.md)。模型和标签分别由两个步骤读取，所有预测落盘后才读取 oracle。

|来源|摘要|
|---|---|
|训练 fixtures/locks/train|44a2521ae33ba84a386c1a19addba920afa112371d308225c76891054a83d937|
|测试 fixtures/locks/test|5e060fcf6b5bad380fa8eceba7f067fbc542b9e537413e6a284ea4d6fb81bbce|
|模型 SHA-256|dbfd77ebf5a2a1a9d649107624fc5796b8db5920eafc866c47b05182e941d0d3|

## 对照结果

固定七个获取站点，四个偏离、三个满足。未报警包含弃判，精确率在零预测时无定义。

|组别|覆盖|TP|FP|TN|FN|Precision|Recall|F1|FPR|
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
|A|0/7|0|0|3|4|N/A|0|0|0|
|B|0/7|0|0|3|4|N/A|0|0|0|
|C|7/7|1|0|3|3|1|0.25|0.40|0|
|D|7/7|4|0|3|0|1|1|1|0|
|Proposed|7/7|4|0|3|0|1|1|1|0|

D 从 java.util.concurrent.locks.Lock 的 lock 与 unlock 调用及其单层委托产生义务，不使用训练规则。Proposed 额外要求 C 组候选簇方向一致、训练端逐路径验证达到支持数 3 与置信度 0.8，测试时获取和释放均需匹配冻结簇。两者共享同一验证器。训练中 add、take、read、reset 均满足，合计 4/4。无法据此证明学习带来了超出已知锁契约的收益。

## 站点核对

|Counter.java 行号|方法|D 与 Proposed 判定|复核依据|
|---|---|---|---|
|14|adjust|witnessed_deviation|skip 为真时提前返回|
|21|replace|witnessed_deviation|invalid 为真时显式抛出|
|29|snapshot|satisfied|alias 指向同一参数，返回经过 finally|
|35|update|satisfied|正常和异常退出均经过释放|
|44|rotate|witnessed_deviation|第 46 行只释放新分配的 second|
|45|rotate|satisfied|释放接收者与本次获取相同|
|50|clear|witnessed_deviation|正常退出时仍持有锁|

第 14 行的证据字段节选如下。

```json
{"object":"param[0]","path":["L14 acquire param[0]","L15 skip=true","L15 return","exit return"],"gaps":[],"exits":2}
```

## 负对照与边界

- 将两个 reserve 调用各重复一次，保留原有释放。共现仍为 4/4，验证后支持 2、偏离 1、未知 1。take 的整数比较没有可证明的具体条件。Proposed 七处弃判，D 仍给出四处偏离。
- 不同入参可能指向同一对象，预算不足、循环、未解析调用和可能的所有权转交均不作确定判断。未支持的路径会保守地影响同一方法的其他站点。布尔参数可消除矛盾分支，复杂守卫只能用于保守闭合检查。
- 仅建模同步方法的显式退出。假设锁有效、合法释放正常返回；不建模隐式异常、动态锁实现、跨线程转交或任意对象图。候选来自可识别的获取操作，未识别的封装可能没有记录。覆盖率以样本内七个已知站点为分母。
- 缓存只复用方法路径验证，提取和训练仍为全量。首次六个方法未命中，重跑命中六个。修改末尾 clear 后五个命中，一个重算。关闭缓存、缓存命中及摘要损坏后重算的对应输出逐字节相同。
- 该数据集用于工程回归。P4 应留出完全独立的封装族，在没有 JDK 已知配对契约的业务协议上检验学习价值。
