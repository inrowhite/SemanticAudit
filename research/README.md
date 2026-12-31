# SemanticAudit · P28–P35

This research snapshot includes source code, protocols and aggregate measurements. The original synthetic samples, labels, models, per-unit records and sealed inputs stay local. The checks below run without them. They verify the public code and documentation only. The Java CLI and the Alpha release are unchanged.

## 研究结论

在两组新编写的 Java 计数器实现上，完整表示与单用局部增减行为均判对 12 个已知角色和 33 个业务站点。**没有观察到组合表示超越简单行为对照的收益。** 这些样本共享五种控制模板，行为锚和方向标注都依据增减语义。结果仅限该受控协议，不能外推为真实项目检测率。

|P35 预登记问题|结果|依据|
|---|---|---|
|RQ1 低频与未见迁移|证据不足|新实现的完整方法签名均属零频，缺少 1–5 桶|
|RQ2 对象与路径验证|受控样本支持|固定方向候选，按家族等权平均的每千站点误报从 211.11 降到 0，召回从 13/42 升到 1，覆盖均为 1|
|RQ3 名称扰动|受控样本支持|匿名和误导两组各由仅名称的 0/4 提升到完整表示的 4/4。仅名称策略在两组均弃判|
|RQ4 主动弃判与人工成本|证据不足|每家族判定 4/6，主动与随机已判错误均为零。端到端漏判均值从随机的 1 降到主动的 0。缺少盲审计时|

## 证据与方法

- P28–P29 的[文献矩阵](../docs/p28.md)覆盖八篇论文、九项任务。[研究登记](../docs/p29.md)区分历史假设、主要比较与证据不足条件。
- P30–P31 的[数据拆分](specs/controlled-dataset.md)与[重放契约](specs/evaluation-replay.md)规定家族隔离、先封存后评分和两套矩阵。正例弃判计入总体 FN，负例弃判计 TN，未知另列。历史等价计数只验证评分口径。
- [P32 消融](roles/p32-registration.md)在 12 个已知角色上移除局部行为后，源码和字节码分别少判对 2 和 8 个。字节码没有源码树、文档和行注释。站点路径共用源码模板，详见[提取限制](roles/extract.md)。
- [P33 对照](roles/p33-registration.md)的 12 个可运行组合沿用相同训练与评估拆分。源码仅名称精确匹配、字符 TF-IDF、树、树边图、行为与组合分别判对 4、6、6、6、12、12 个已知角色。未取得许可和版本可核实的预训练权重。见[算法](roles/baselines.md)和[计时汇总](roles/bench.md)。
- [P34 开发登记](roles/p34-registration.md)将边距阈值冻结为 0.12，单独按[固定覆盖规则](roles/risk.md)比较两种排序。边距未校准为概率。此前评估家族只用于探索。
- [P35 验证](roles/p35-registration.md)另取两个实现家族，独立标注的 47 项一致。独立复算覆盖 7,612 条预测、176 个分组和 28 个风险曲线点。实验仅涉及受控样本。更多要求见[研究登记规格](specs/research-registration.md)和[对照规格](specs/role-comparison.md)。

## 公开版检查

在仓库根目录运行，使用 Python 3.14 标准库，无需联网。

```powershell
python -B research/check_p28.py
python -B research/check_p29.py
python -B research/check_public.py
```

[拆分检查](p30.py)、[重放](p31.py)、[配对比较](roles/protocol.py)和[独立核算](roles/audit35.py)保留了研究逻辑。研究模块在此单独存放，登记中的历史路径和摘要指原实验版本。P30 的成员分组与允许交集从本地 plan.json 的 members、allowed 读取。研究对照的变体映射、控制项和同体分组由本地 variants.json 的 names、controls、triples 提供。两份配置均不公开。P31 公开版移除了内嵌参考数据和对私有生成器的依赖。P32–P35 的脚本需要本地实验输入和对应环境；公开仓库不能独立复现上述数值。这里没有发布新样本、标签、逐项结果、冻结模型、运行目录或归档包，也不更改已有 Alpha 案例。
