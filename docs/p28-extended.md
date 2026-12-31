# P28 扩展文献矩阵

2026-12-31 按下表顺序列出的检索式定向查找 arXiv 原稿，每式检查前两项，直接打开目标 PDF 核查。每个主题取一项能定位数据、对照和评价单位的原始实验。排除目标检测应用、对抗样本综述和解释不确定性后续论文，因其与选定的分类损失、选择性风险或原始解释方法问题不同。本表只摘录指定子实验，不作穷尽性综述。年份与出处采用预印本首发记录。

- L  `site:arxiv.org Class-Balanced Loss Based on Effective Number of Samples`
- X  `site:arxiv.org Why Should I Trust You LIME`
- S  `site:arxiv.org SelectiveNet selective classification`
- M  `site:arxiv.org CodeXGLUE code translation java C#`

|编号|作者、年份、原文与定位|研究问题与方法|数据、单位与拆分|指标与对照|作者结论（限所引实验）|局限与项目关系（本地判断）|
|---|---|---|---|---|---|---|
|L|Cui、Jia、Lin、Song、Belongie，2019，[Class-Balanced Loss Based on Effective Number of Samples](https://arxiv.org/pdf/1901.05555#page=6)，数据说明、表 2–3|类别长尾时如何减轻多数类主导？按类内有效样本数的倒数加权损失。|iNaturalist 2018 官方训练集 437,513 张、8,142 类，按官方验证集评估，验证数未核实。另在 CIFAR 中只削减训练集，测试集不变。|图像分类，iNaturalist 验证 Top-1/5 错误率，CIFAR 测试错误率，对照普通 Softmax、Sigmoid、Focal 等损失。|作者报告长尾分类可从重加权获益，最优权重参数依数据而变。|有训练图像的少数类无法代表零频签名。分开记录低频、未见与家族，重加权的收益待测。|
|X|Ribeiro、Singh、Guestrin，2016，[“Why Should I Trust You?”](https://arxiv.org/pdf/1602.04938#page=6)，§5.1–5.2、图 6–7|局部解释能否找回分类器使用的特征？LIME 在扰动邻域拟合可解释代理。|书籍、DVD 评论各 2,000 条，各训 1,600、测 400，逐预测核对。|逻辑回归和决策树的参考特征平均召回，对照 greedy、Parzen 等。|作者从高特征召回推断局部解释对这些模型较忠实。|找回决策特征无法说明决策正确。项目需另查引用的证据及实际复核耗时。|
|S|Geifman、El-Yaniv，2019，[SelectiveNet](https://arxiv.org/pdf/1901.09192#page=4)，§5–6、表 1–2|允许拒判时如何控制风险？联合学习预测与选择，在独立无标签验证集校准覆盖阈值。|CIFAR-10 原划分 50,000 张训练、10,000 张测试，10 类，校准实际划出数量未核实。|图像级选择性风险、目标与实际覆盖率，对照最大 Softmax 响应和 MC-dropout。|作者报告风险与覆盖的权衡有所改善，也展示未校准时覆盖偏离目标。|仅已判风险会遗漏弃判正例。项目还需按全体已知标签计算召回，报告未知数。|
|M|Lu、Guo、Ren、Huang 等，2021，[CodeXGLUE](https://arxiv.org/pdf/2102.04664#page=4)，§3.5、§5.7、表 12|如何比较双向代码翻译？从移植项目匹配 Java 与 C# 方法，去重并筛选词元重合和数据流，比较编码器与解码器组合。|11,800 对，随机选开发 500、测试 1,000，余 10,300 对为差额推算。§3.5 未报告按家族隔离。|按方向列 BLEU、准确率、CodeBLEU，以 Transformer、PBSMT、RoBERTa (code) 等对照。|表中 CodeBERT 的双向综合 CodeBLEU 最高，单向得分并非都最高。|词元筛选可能排除异名实现。项目须单列语义等价依据、算法重用和冻结模型迁移，翻译分数不能替代运行核验。|
