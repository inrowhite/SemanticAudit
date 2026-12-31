# P28 核心文献矩阵

2026-12-31 从[首版调研](research.md)直达以下四份论文，按原文表号和段落核对。选入直接提供角色相似度、规则支持、结构表示或检测器分层评价依据的工作。Engler、GrouMiner 原论文仍作背景，本表没有用二手讨论代替对它们的独立复核。工具说明不作实验论文计入。页内检索词分别为 F 的 `Table`、`baseline`、`FSE`，P 的 `Table`、`FSE`，C 的 `validation`、`baseline`、`2018`，A 的 `misuses in`、`detectors in`、`top-20`。

|编号与原文定位|问题与方法|规模和拆分|指标及对照|作者结论|局限与本项目用法（本地判断）|
|---|---|---|---|---|---|
|F · DeFreez、Thakur、Rubio-González，ESEC/FSE 2018，[Path-Based Function Embedding and Its Application to Error-Handling Specification Mining](https://thakur.cs.ucdavis.edu/assets/pubs/defreez_thakur_rubio_FSE2018.pdf)，§4、表 1、4|如何识别职能相似的函数？Func2vec 在过程间控制流图上游走，学习向量并合并错误处理规范。|Linux 约 200 万行。调参小集与金标准分开。GS1 人工核对 2,652 函数、265 类，GS2 依据命名取 2,017 对。该节未报告按实现家族留出。|路径与函数内顺序遍历比较函数对 AUROC、聚类 F1。另比较规范合并前后支持数。|路径遍历在两组均优于顺序遍历，部分规范合并后支持增加。|GS2 依赖命名。用反向操作和误导名称检验角色方向，另计站点表现，不能从支持数推断正确性。|
|P · Li、Zhou，ESEC-FSE 2005，[PR-Miner](https://www.cs.purdue.edu/homes/xyzhang/fall07/Papers/PRMiner.pdf)，§4 表 2–5|如何从代码推断隐式规则？将函数内元素编码为项集，挖掘闭合规则并筛查偏离。|Linux、PostgreSQL、Apache 各 3,037,403、381,192、84,724 行。各项目内部挖掘与复核，未报告家族拆分。|计闭合规则、人工分类靠前的偏离、时间和内存。与函数对模板比较表达范围，同数据独立工具得分未核实。|可提取超出简单函数对的多元素规范。|部分偏离未查，无法推算全量召回。可作共现对照，另查对象与顺序约束，按训练调用方法去重。|
|C · Alon、Zilberstein、Levy、Yahav，2018，[code2vec](https://arxiv.org/pdf/1803.09473)，arXiv:1803.09473 v5，§6 表 2、3|能否由方法体预测名称？用注意力聚合 AST 路径上下文。|10,072 个 Java 仓库，训练、验证、测试分别 14,162,842、415,046、413,915 个方法。过滤迁移和派生仓库，作者承认可能残留重复。|不区分大小写的名称子词精确率、召回率、F1。与 Paths+CRFs 等比较，部分对照只测抽样子集。|所提表示改善了方法名预测。|名称子词和角色真值不同。结构特征可做消融，另查跨家族规范化树重叠。|
|A · Amann、H. A. Nguyen、Nadi、T. N. Nguyen、Mezini，[A Systematic Evaluation of Static API-Misuse Detectors](https://arxiv.org/pdf/1712.00242)，IEEE TSE 2018 接收稿，§5、§7.1、表 1、7|如何统一评价静态 API 误用检测器？用 MUC 分类和 MUBenchPipe 分实验复核。|29 个可编译版本和 25 个人工例，共 64 处误用。P 取 5 个版本各工具前 20 项以内，共审 230 项。RUB 与 R 另测召回上限和常规召回，按实验取子集。|JADET、GrouMiner、TIKANGA、DMMC 横向比较，含已审精确率、复核一致性 κ、召回。|作者认为频繁用法不能充分刻画正确用法，还需更多训练实例。|编译失败排除及排名截断限制外推。分列可分析范围、候选命中和复核量，保留未执行原因。|
