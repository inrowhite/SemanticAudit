# 相关工作与技术决策

下面是针对首版决策的定向调研。工具能力来自论文和项目文档，尚未在同一语料上做性能比较。

## 研究脉络

|工作|可借鉴的方法|对设计的影响|
|---|---|---|
|[Engler 等，Bugs as Deviant Behavior，2001](https://www.cs.purdue.edu/homes/xyzhang/spring07/Papers/engler.pdf)|从代码中的一致行为和偏离推测错误|保留反例和样本分母，频繁错误也可能形成主流模式|
|[Li 与 Zhou，PR-Miner，2005](https://www.cs.purdue.edu/homes/xyzhang/fall07/Papers/PRMiner.pdf)|用频繁项集挖掘隐式编程规则|作为 A 的方法来源，方法级共现会丢失顺序和对象|
|[Nguyen 等，GrouMiner，2009](https://static.aminer.org/pdf/20170130/pdfs/sigsoft/h63qjqx0wvh1bczo5ylje7wnaym4nesm.pdf)|用图表示多个对象的使用模式|先保留控制与数据边，限制候选模板，推迟一般子图挖掘|
|[DeFreez 等，Func2vec，2018](https://thakur.cs.ucdavis.edu/assets/pubs/defreez_thakur_rubio_FSE2018.pdf)|在过程间控制流图上随机游走，学习函数向量并迁移错误处理规范|最直接的前置工作。仅凭向量聚类和规则迁移不足以主张新颖性|
|[Alon 等，code2vec](https://arxiv.org/abs/1803.09473)|聚合 AST 路径表示代码|值得比较结构特征，方法名预测能力不能直接代表操作方向识别能力|
|[Amann 等，静态 API 误用检测器系统评估](https://arxiv.org/abs/1712.00242)|分类误用并用 MUBench 比较检测器|同时评估规则能否学出、候选是否命中、验证后是否保留，分阶段定位失败|

## 可证伪的贡献

- H1 在相同训练预算下，未见封装上的角色表示能提高低频组召回。若只在同名或复制方法上提升，拒绝泛化结论。
- H2 对象和路径约束能降低每千触发点误报数。若下降来自大量弃判，应同时呈现覆盖率损失。
- H3 在去掉已知库契约后，项目内数据仍能提供有用规范。加入手写规则和只传播库摘要的强对照。若两者持平，锁实验只证明工程可行性。
- 关键混淆因素是循环论证。用“经常与释放同现”决定加锁角色，再用相同样本验证释放规则会夸大效果。首版角色特征禁用目标配对信息，后续引入上下文时使用按调用者族交叉拟合的特征。

## 工具比较与提案

|候选|优势|代价与决策|
|---|---|---|
|[javac Trees](https://docs.oracle.com/en/java/javase/21/docs/api/jdk.compiler/com/sun/source/util/Trees.html)|公共 API 可关联 AST、符号和源码位置|首选，固定 JDK。需自行建受限 CFG，缺失类路径时标记不完整|
|[JavaParser 与 Symbol Solver](https://github.com/javaparser/javaparser)|轻量源码遍历，能独立配置符号解析|快速原型备选，需比对泛型、重载和缺依赖场景的解析结果|
|[Spoon](https://github.com/INRIA/spoon)|丰富 Java 元模型，适合转换和研究原型|引入额外模型映射，若后续做自动修复再评估|
|[SootUp](https://github.com/soot-oss/SootUp)|已有调用图及过程内、过程间分析组件|复杂控制流的备选后端。采用字节码时要解决构建产物可信性和源码回映|
|[MUDetect](https://github.com/stg-tud/MUDetect)|现有 API 误用检测研究实现|可对比图模式表达能力。先验证构建和输入兼容性，暂不作为依赖|

首版建议 Java 21 单进程、Maven 单工程分包。测试样本固定 Java 17 语法以扩大可运行环境。大型项目先按模块分批提取并释放编译器 AST，通过 SQLite 关联摘要。图数据库需额外部署，等多跳查询成为实测瓶颈再评估。

本地稀疏向量便于解释和消融，但难处理无词面重叠且无实现的接口。预训练代码模型可能提高召回，需要固定权重、处理截断与训练污染。外部 Embedding 另有源码隐私和版本漂移成本。LLM 可提供候选角色与证据引用，必须单独标记来源、记录成本，并允许完全关闭。
