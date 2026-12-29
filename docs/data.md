# IR、存储和证据契约 v8

## P20 报告入口 v2

每个输入保留独立的 file、sha256、kind、inputVersion、execution、coverage、counts 与 measurements。不同文件可以属于不同实验和版本，不能把各自的指标相加。单个文件只允许一个 JSON 对象，锁与历史 JSONL 例外，要求同类型同版本。拒绝空文件、重复键、重复内容、混合锁快照/预算、不完整 D 与 Proposed 配对、摘要计数冲突及不支持的版本。新锁行附 expectedRows，可识别少一整对的截断。旧版若整对丢失且没有行数或外部摘要，无法仅凭剩余记录发现。historical IR 5–8 只做报告读取，不影响训练端拒读旧快照。

|输入|口径|
|---|---|
|verification_run v1、锁行 v1、evaluate v3|先核对执行、输入覆盖和完整行数，再看各模式状态与原因|
|业务 v2、Web v1、history、scale|角色与站点分别计数，配置不全单列，历史与规模记录沿用原测量单位|
|P9/P10 test.json v1|推理端不读取标签。P9 仅适配原实验单类单次调用，P10 保留方法、义务和偏移；未标注结果不计算检出率|
|P9/P10 scores.json v1|独立评分后再写，按冻结样本的明确标签复算。规则支持以训练调用方法计数。P9 角色单独用 72 个已知方法。P10 不推断不存在的角色真值|
|P17 scores.json v1|只读同方向的 56 对，检查 8 个正对及五个策略的原始计数与比例，旧清单可用冻结策略重跑生成评分输入|
|P18 quality.json v1/v2|分开报告执行与可用性。v2 增加 Coverage 和 DependencyIssues。每条依赖问题保留编号、角色、阶段、原因及受影响的主包，主包的 UsedDependencies 以原始序号为准|

coverage 为 not_measured 表示没有统一的顶层覆盖分母，各模式详见 measurements。known 排除 unknownLabels。已判定矩阵只计明确判断，端到端把正例弃判计为 FN，负例弃判计为 TN。零分母为 null。相同语义组中的规则可共享训练方法，不能将支持数相加当成去重样本。P18 计数和分层校验限已读结构，所有未运行的检查保留 not_run。

## P19 字段与运行完整性

Facts.VERSION=8。读写效果都取 javac 的字段声明元素及其声明类型二进制名。顶层字段示例为 `exercise.Top#stock`，静态嵌套类为 `exercise.Top$Nested#stock`。无法确认声明时不按简单名称匹配。Structure v2、SQLite 表和锁站点 JSONL v1 保持原格式。前端缓存版本 4、证明引擎 5 与 IR 一同参与键计算。旧快照和引用旧 IR 的冻结模型拒读，需从原始拆分重新执行 train/test 和对应 fit，再生成对照及验证，不可直接改版本号。以下 v7 说明保留作历史记录。

verify 可在最后追加 `--summary <新文件.json>`。标准错误最后一行也写入 verification_run v1。execution 为 completed 或 failed，失败保留 failureStage 与 emitted，后者为已经写完的行数，缓冲设备仍可能在 flush 时失败。coverage 分为 not_run、complete、partial、all_unresolved、no_applicable_sites。先看 execution，失败时不可把已计算的统计当作成功发布的结果。files、diagnosticFiles 为文件数，calls、unresolvedCalls 统计源码调用，sites 统计 D 获取点，results 和 emitted 分别计预测行和输出行。statuses 按组分列，reasons 按组记录原因出现次数，同一站点可有多种原因。零行示例为 `{"execution":"completed","coverage":"all_unresolved","files":1,"diagnosticFiles":1,"calls":2,"unresolvedCalls":2,"sites":0,"results":0,"emitted":0}`（节选）。空站点文件本身不足以说明执行状态。

## P18 结构质量报告 v1

保留 Facts v7、Structure v2 和原始 jar-stats v2。按输入顺序分配 A001 等编号。quality.json 的 Archives、Layers、Reasons 和 Failed 通过 Id 关联，Requested 等于 Reported 加失败数。成功项保留编号对应的原始 JSON。失败不算作零覆盖。Checks 记录执行范围，Totals 为成功返回的统计之和。无方法体时 Markdown 显示不适用。显式依赖的 Bodies 和 Calls 为 null，表示未读取。

直接调用总数等于 Local、Dependency、Inherited、OwnerAbsent 与 Unresolved 之和。Dynamic 单独统计。Reasons 中 inheritance 仅细分 Unresolved。selection 记录正常视图选择，其他诊断保留原始原因码。manifest.json 记录脚本、引擎和产物摘要。旧报告保留，重跑生成新目录，无数据库迁移。

## P15 实验清单 v1

复用 P14 行为报告 v1，不改 Facts 和 Structure。每轮使用独立目录，清单记录源文件、快照文件、归档、引擎、脚本、标签及 CSV 的 SHA-256。trials.csv 的 Name 和 Trial 对应 `<Name>-<Trial>.json`，Output 为该文件摘要。sites.csv 的 Id 与 predictions.csv、scored.csv 中的 Left 和 Right 使用同一 JVM 方法签名。Shape 和 Exact 是预测，Truth 仅由评分器追加。重新运行脚本即可重建，不迁移数据库。

## P14 行为对照报告 v1

Facts v7、Structure v2 与既有模型保持兼容。新增独立命令 `counter-compare <test.jsonl> <fixture.jar>`，结果仅用于对照。版本 1 记录源码快照 ID、归档 SHA-256、归档读取视图 release、向量编码器、编译器生成方法数量、分组统计和逐方法结果。release 固定为 21，样本编译目标版本另见实验清单。源码和字节码没有共同方法签名时拒绝对照。jar-stats 修正无 class 主包的诊断为 no_classes，旧结果若为 dependency_no_classes 可重跑核实。

每行按 id 关联 source、binary。任一端可记录 effect 或弃判 reason，缺失方法的对应端为空。effect 的 field 为声明标识，type 为 int 或 long，slot 为形参序号，读取 this 时用 -1。delta 取 -1、0、1，0 指直接读取。chain 按外层至叶节点列出被调方法。binaryShape 示例 `int/0/1/2` 表示对第一个参数的 int 字段加一，经过两层转发。binaryVectorHash 是排序后的写入向量字符串摘要，限当前编码器与 JDK 复现。cosine 只对两端都提取写入向量时计算。

status 可取 match、different、source_only、binary_only、both_unknown、missing_source、missing_binary。缺失、弃判和单端识别均不计为匹配。报告包含样本符号，保留在本地 target 下。

## P12 / P13 结构契约 v2

Structure.VERSION 和 jar-stats 报告升级至 2，源码 Facts v7、模型和快照保持不变。旧报告保留历史语义。重新扫描原归档生成新报告，消费端先检查 version。默认按 Java 21 选择多版本条目，复现 v1 的基础类视图时传入 `--release 8`。即使版本相同，类冲突优先级变化也可能影响统计。

- inheritance 在 links.declarationNotFound 内细分 superclass、superinterface 与 unresolved 原因计数，三项合计等于原桶。不能再把这些候选加到未命中总数上。
- comparison 保留严格 matchedCalls，lambdaAdditionalCalls 只补计尚未匹配到的重数。例如严格命中 3 次、补计 1 次时，resolvedSourceCalls 为 4。control 提供源码方法体数、双方可对照的体数、分支与回边存在性相同的体数、含 GAP 的源码体数。
- release 是读取视图，selectedVersions 为主包及嵌套库选中的版本化 class 条目数，含选中后单独跳过的模块描述符。classEntries 统计选择前条目。majorVersions 统计选择后进入解析的主版本。base_entry_replaced 和 versioned_entry_skipped 分别表示被替换的基础项与未选中的覆盖项。
- layers 的 application、container、nested 各有 classes、methods、bodies、calls，三者之和对应主报告。显式依赖 dependency 单列，仅读声明，bodies 和 calls 固定为 0。P11 的 nestedClasses 与 nestedMethods 保留。

## P11 结构契约 v1

源码快照与既有缓存继续使用 Facts v7。新增独立 Structure.VERSION=1 与 jar-stats JSON v1，结构报告不作为训练快照输入。结构示例为 `probe.Book#twice(I)I` 和 `probe.Book$Reader#read(Ljava/lang/Object;)Ljava/lang/Object;`。比较双方按调用者与目标的二元组取出现次数的最小值累加。--compare 复用 test 快照的版本、拆分、JDK 与摘要校验，拒绝带诊断的源码。结构版本变化时从原始 JAR 和源码快照重新生成报告。

- sha256 为主包摘要，dependencyHashes 按显式依赖次序保存。entries 包含主包与其嵌套条目，dependencyEntries 单列外部依赖。classes、methods 包含嵌套库，nestedClasses、nestedMethods 是其中的子集。classEntries 包含跳过与解析失败的 class。synthetic、bridges、initializers 可重叠。annotations 只统计类和方法声明注解。
- bodies 指具有 Code 的方法，withLines 统计至少有一条行号信息的方法。graphs 为完成指令图构造的方法数。instructions 和 normalEdges 只统计已构造图，handlerRanges 为异常表范围数。
- directCalls 统计四类普通调用指令，包含接口与虚调用。exactDeclarations 按完整符号匹配主包及嵌套库。unmatchedDeclarations 进一步拆分为 links.dependencyMatches、ownerNotSupplied 和 declarationNotFound，分别表示显式依赖补齐、未提供声明类、已提供类但无精确声明。dynamicCalls 独立计数。
- comparison 默认空。提供 test 快照时给出类型、方法、已解析调用的源码数与匹配数，未解析源码调用另列。diagnostics 为原因计数，显式依赖的问题带 dependency_ 前缀。JSON 不含完整源码、类名表或调用路径。

## P10 可靠性模型与证据

沿用 IR v7。reliability-fit 的 Frozen v1 记录 JDK、IR、训练摘要、各文件摘要、业务模型、各簇字段词元 terms 及可确认同字段绑定的触发簇 sameField。reliability-evaluate 仅接受 test 拆分，拒绝训练文件重用、版本或 JDK 不兼容。报告 v1 保存模型摘要与训练、评估快照 ID。

methods 中每项对应文件、调用者和策略。actions 保存调用起点偏移、行号、目标签名、字段声明、方向、形参槽、语义簇、相似度、命名证据与包装链。obligations 通过 offset 关联动作，记录 policy、status、reason 和可选 proof。字段锚点缺失记 no_anchor，证据冲突记 conflict，多个候选记 ambiguous_anchor。脚本对无重载样本按调用者名称和正向动作序号对齐，再校验目标方法名。重复调用依靠偏移区分。

校准表与引擎模型独立。表的 N、Hits、Probability 分别为开发站点数、时序选择正确数和加一平滑后的可靠性。开发集未覆盖的分桶不输出概率。不可将此值当作偏离成立概率。

## P9 实验模型与评分

IR v7 保持不变。transfer-fit 的独立模型版本 1 持有训练摘要、来源摘要、三组无序关联模型与各验证组模型。transfer-evaluate 输出版本 1，包含 modelHash、train、test、sites、roles。每个站点保留组别、调用者、目标签名、行号、具体签名训练频次、状态、原因、角色、分数与可选路径证据。D 仅验证显式增加操作，无学习角色。NO_VERIFY 复用 Proposed 冻结角色，不做顺序或对象验证。

合成样本限制为单类、无重载，每个调用者对目标方法只调用一次。评分按组、调用者简单名和目标简单名连接，重复或意外缺行报错。NO_SUMMARY 的包装方法缺行按弃判处理。该连接键不适用于一般 Java 项目。样本、模型、原始预测与派生指标的 SHA-256 保存于每轮 manifest.json。

## P8 回边与摘要

2026-12-18 更新。Flow 增加 BACK_EDGE，next 指向循环重新求值位置，节点编号不保证拓扑有序。例如 `while(flag){flag=false;}` 的回边 value 为 WHILE_LOOP，next 指向 BRANCH(flag)。消费者必须处理环或显式弃判。Method.forwarding 表示满足转发语法条件，能否合成摘要还需检查目标及实参。例如 `private void f(Lock a, Lock b){start(b);}` 映射到槽位 1。Operation.chain 与验证 Event.chain 依次列出内层包装方法 ID，证明键包含最终槽位、动作和调用链。

IR v6 的 train/test 快照与模型须重新提取和拟合。LearningTest 覆盖拒绝 v6 快照。前端版本 3、证明引擎版本 4 隔离旧缓存，无须改表。模块缓存 payload 首行为 JSON 对象，含 types 类型名列表及 counts 统计，后续为原 Unit JSONL。摘要覆盖头和所有记录，导出跳过首行。命中时仅解码头，继续检查跨组重名、文件数和行边界。使用可信本地缓存，摘要只能检测意外损坏。

batch 的 checksumUs 与 decodeUs 分别为命中数据摘要校验和头部解码微秒数，包含在 lookupMs 内。spoolReadUs 为两次读取暂存文件的微秒数，包含在 writeMs 内。不同单位及嵌套阶段不能直接相加。

## P7 执行顺序与失效边界

2026-12-18 更新。节点字段沿用 v5，语义改变要求重建。旧快照不能修改版本号后复用。重新提取 train/test，再拟合训练模型。SQLite 表结构不变，前端版本 2 和证明引擎版本 3 隔离旧缓存。LearningTest 校验 v5 快照被拒绝，ScaleTest 比较缓存与联合解析输出。

例如 `Lock x = flag ? a : b;` 生成 BRANCH(flag)，两条边各自执行 BIND(local@声明偏移, [a]) 或 BIND(local@声明偏移, [b])，后续使用同一局部变量。布尔常量绑定使用 true/false，fresh@ 后缀为 new 表达式起点。CALL 的参数仍按源码顺序记录，节点按接收者、实参、调用顺序执行。共用起点的链式调用保留 ambiguous_call_offset。引用返回可能产生 RETURN → 清理 → GAP(possible_ownership_transfer)。实际进入回边时保留 loop_backedge_WHILE_LOOP 等原因。

模块缓存 payload 改为按 Path 顺序编码的 UTF-8 Unit JSONL，每条含行尾 LF。键增加组内排序后的有向依赖表和整组源码摘要。一次 batch 在单个事务内写入，全部组通过检查后提交。摘要不符时重算。输出按全局 Path 顺序读取暂存区并计算快照，分组方式不进入快照摘要。统计 groups 为联合解析组数，hits 和 parsed 仍按一级模块计数。以下各阶段说明仅代表当时版本。

## P6 模块缓存与报告

IR v5 不变。独立模块使用专用 SQLite 表 module_cache(id, hash, payload)，与快照库和方法证明库分离。键包含前端版本、IR 版本、拆分、JDK 版本与供应商、编码和编译策略、模块相对文件路径及原始字节摘要。增删文件、重命名或内容变化均影响该模块的键。缓存值为整个模块的 Unit 数组，单次事务写入，摘要失配时重建。缓存无自动淘汰，只使用可信本地目录。前端行为改变须更新 FRONTEND_VERSION。源文件仍全部读取并计算摘要。

batch 的标准输出是与 P1 兼容的 JSONL，标准错误为模块命中与分阶段耗时 JSON。输入无效时不发布部分快照。普通 train/test 的输出不变。模块缓存仅供空外部类路径的批处理，显式 Web 类路径不会进入该缓存。

report 输出版本 1。artifacts 按传入顺序列出文件名、SHA-256、类型、分组状态计数和测量值。拒绝空文件、重复内容和不识别的报告格式。业务场景按 role 和 site 分别计数，Web 的完整配置与缺失配置分开，实验组间没有汇总成一个缺陷总数。manifest.json 补充工作区相对路径、运行环境和各份原始指标摘要。

业务模型可附加本地 JSON 词表，键为分词后的词元，值为统一维度的非零有限数值数组。每行先归一化，再分字段、方法和读取通道加权，表外词回退到原稀疏表示。模型 ID 包含适配器版本与词表文件摘要，评估必须提供与训练完全一致的文件。

## P5 受控 Web 输出

沿用 IR v5，不更改 SQLite 模式、锁模型和业务模型。独立报告版本 1。predicted.json 包含 fixture、sha256、jdk、assumptions、cases 和 incompleteProfile。每条轨迹记录 steps、events、bindings、gaps。status 取 query_predicted、input_rejected 或 unknown。观测端 observed.json 单独保存每个请求的事件字符串列表。示例为 `["mvc:/preview","implicit:A:J","query:A:J"]`。样本使用合成值，不应把该格式直接用于导出真实身份数据。

comparison.csv 记录事件对照，review.csv 收集未知项。依赖摘要与复现方式见 [P5 记录](../experiments/web.md)。Web 解析不复用旧快照缓存，依赖或样本变更后重新运行实验。

## P4.5 字段读写与重建

Mutation 新增 fieldId 和 fieldType。方法的 returnedField 记录直接返回的非静态字段声明，未识别则为 null。例子中 `Depot.receive` 的 mutation 为 `{"slot":0,"field":"free","delta":1,"fieldId":"supply.Depot#free","fieldType":"int"}`，getAvailableUnits 的 returnedField 也是 supply.Depot#free。字段 ID 用于同一拆分内关联，不作为跨拆分的相似度特征。

锁模型版本 3，业务模型和预测版本 2。各组模型记录 encoder、归一化训练向量、方向表、阈值和成员。业务预测新增 roles，逐方法保留输入证据、方向、选中簇、得分和原因。角色候选包括无调用站点的方法。新版本拒绝旧 IR、模型或不匹配的提供者。SQLite 物理模式不变。升级须重新提取全部拆分并重新 fit。LearningTest 验证 v4 拒读，EmbeddingTest 覆盖字段符号隔离、提供者替换、方向冲突、无效向量和留出归类。

## P4 字段变化和版本迁移

Method 新增可空的 mutation。例如 `x.sheets++` 对应 `{"slot":0,"field":"sheets","delta":1}`。只对 private、static、final 方法内唯一的直接形参实例字段更新提取此记录。支持 int、long 的 ++、--、+=1、-=1 和同一字段显式加减整数 1。静态字段、条件写入、复杂表达式或多语句方法留空。未识别的操作不自动加入候选站点，报告覆盖率不能解释成全项目覆盖率。

升级需从源码重新生成两个拆分的事实和各自模型。SQLite 快照模式仍为 1，旧记录可保留。IR v3 缺少变化证据，读取时拒绝混用。验证器缓存版本升为 2。锁模型格式仍为 2，业务模型采用独立格式 1，不能互换。LearningTest 覆盖 v3 拒读，BusinessTest 覆盖正反向变化、未支持写入、错拆分、重复文件和模型重放。

business-fit 输出 trainSnapshot、sources 和 groups，每组保存 associations 与 rules。business-evaluate 输出 modelHash、trainSnapshot、testSnapshot 以及 results，每个站点包含频率、效果、相似度、规则、判定和证据。业务结果不使用锁验证缓存。示例和评分见 [印刷工单实验](../experiments/press.md)。

## P3 版本和重建

Method 新增 flow。无方法体时为 null，否则 entry 为 nodes 的入口下标。每个节点带 kind、span、value、operands、next 和 otherwise。-1 表示没有后继。BRANCH 的两条边对应守卫的真与假，逻辑取反通过交换边处理。CALL 以调用起始偏移对齐符号，operands 按实参顺序保存变量槽。BIND 的 value 是写入槽，来源为形参、local@偏移、fresh@偏移或未知标记。RETURN、THROW 经 finally 后到 EXIT，GAP 保留不支持的原因。例如 adjust 在第 15 行按 skip 分叉，真边进入 RETURN 再到 return 出口，假边进入释放调用。

旧 IR v2 没有控制流，必须重新提取 train/test 并执行 fit。模型 JSON 版本升至 2，新增 protocols，包含簇对、训练调用者分组、支持比例与是否接受。旧版快照仍可留存，SQLite 快照表模式不变。LearningTest 检查版本拒读，ProtocolTest 检查规则、路径和缓存兼容性。

验证缓存为独立目录下的 proofs.db。proof(id,digest,payload) 以验证器版本、IR 版本、JDK、CFG、形参、已绑定事件和预算的摘要为键。SQLite 单条事务写入完整载荷，校验失败重算。只缓存静态证明，模型选择、角色证据、来源哈希和报告重新组装。改变验证语义须升级 ProofCache.ENGINE。全量模式省略缓存目录，重建可选择新目录。只使用可信本地缓存。

verify 输出版本 1，每行以 mode、snapshot、file、caller、line、column 定位结果。evidence 含 offset、object、path、gaps 和已访问的适用退出数 exits。witnessed_deviation 保存一条未偿路径，satisfied 保存一条代表路径，unknown 表示证据不足，abstained 表示规则或角色不可用。后两种状态需检查 reason 或 gaps。字段示例见 [P3 实验](../experiments/protocol.md)。

## P2 历史版本和兼容性

IR v2 为 Method 增加可空的 delegateSlot，表示单个无参调用所用接收者在形参中的零基位置。例如 pin(Lock key) 的值为 0，adjust 的值为 null。仅采纳 private、static 或 final 方法的单语句直接委托。该字段描述语法，不证明调用实际发生。SQLite 物理模式仍为 1，旧行可保留。v1 无此证据，须重新提取两个拆分再拟合。LearningTest 覆盖旧版拒读、内容篡改及训练测试重叠。

fit 只读取单份完整、无编译诊断的 train 快照，生成独立版本号为 1 的模型 JSON，包含训练来源摘要、向量、簇成员、阈值和规则样本。evaluate 读取模型与 test 快照，记录模型文件摘要和两个快照 ID，拒绝完全相同的源文件。两个步骤均要求和提取时相同的 JDK 版本。调用者负责正确指定拆分，摘要校验不能发现改名复制、部分重叠或人为错标。

结果中 unassigned 表示无法归簇，no_rule 表示无适用规则，unknown 表示有未归类或未解的相关操作，cooccurs 表示同一方法中出现了规则要求的项目，missing_item 表示缺项。后两项均未验证路径或对象。

## P1 已实现的子集

每次输入视为一个逻辑模块，训练和测试分别生成快照。JSONL 包含 version、snapshot、split、unit。unit 包含相对路径、原始字节摘要、包名、类型、方法、调用和诊断。示例调用的 caller 为 `sample.Counter#adjust(Ljava/util/concurrent/locks/Lock;Z)V`，select 为 `pin`，span.line 为 14。实参及方法体只保留范围，doc 仅包含 Javadoc。resolved 表示编译期符号绑定，不保证运行时唯一分派。

SQLite 由 user_version 0 事务初始化到 1，未知版本拒读。当前仅有 snapshot、file 两张表，method、call 为展开 JSON 的查询视图。快照摘要涵盖 IR 版本、运行时版本、拆分和有序文件记录。相同快照不重复插入。模式不兼容时使用新数据库从源码重建，保留旧库。下文其他表和报告属于后续设计。

```sql
SELECT s.split, c.path, c.caller, c.target, json_extract(c.fact,'$.span.line') AS line
FROM call c JOIN snapshot s ON c.snapshot_id = s.id
ORDER BY s.split, c.path, line;
```

默认使用 JDK 平台类和同批源码，外部类路径为空。只记录方法体内显式方法调用，未单独建模构造器调用、初始化块、方法引用与 lambda 执行边界。AST 在提取后释放。P6 的分批与增量解析仅覆盖独立模块。

## 身份与位置

项目以逻辑模块名和相对路径标识，禁止绝对路径进入可分享报告。文件用原始字节 SHA-256，记录字符集。位置为文件摘要加 UTF-16 起止偏移，左闭右开，展示行列从 1 开始。方法键由模块、二进制类名、方法名和擦除后 JVM 描述符组成。未解符号用文件与范围生成局部键，不得按同名跨文件合并。

事件键由快照、调用者、调用范围、摘要内序号组成。对象用入口参数槽、接收者或分配站点标识，定义版本区分重赋值。角色描述操作，协议族限制配对，对象标识约束实例，三者分别存储。

## SQLite 逻辑表

以下每行包含一组表，括号首项为主键，复合键用 + 表示。所有局部事实键均在 snapshot 命名空间内，推断记录在 run 命名空间内。引用列建立外键，批量写入时启用外键检查。

|层|表及关键字段|
|---|---|
|输入|snapshot(id, tree_hash, classpath_hash, jdk, options_hash), file(id, module, path, digest, encoding, split), method(id, file_id, signature, span, annotations, body_hash)|
|图|node(id, method_id, kind, span, payload), edge(src+dst+kind+slot, certainty, guard), call(id, node_id, target_id?, resolution, arg_map), summary(method_id+version, effects, dependencies, complete)|
|语义|vector(cache_key, codec, dimension, blob_hash), assignment(method_id+model_id+slot, cluster_id, role, score, evidence), event(id, call_id, origin, role, object_id, scope, certainty)|
|学习|run(id, snapshot_id, split_hash, config_hash, seed, tool_version, model_hash, state), rule(id, template, roles, bindings, scope, n, s, v, u), example(rule_id+method_id, outcome, event_ids)|
|验证|verdict(rule_id+event_id, status, witness, gaps, fingerprint), review(fingerprint+revision, decision, rationale), diagnostic(id, stage, subject, reason)|

edge.kind 包括 AST_CHILD、NORMAL、EXCEPTION、CALL、DEF_USE、ARG_BIND。按 method.file_id、edge 的正反方向及类型、call.target_id、event.role 和 verdict.status 建索引。原始 AST 默认只在内存中保留，持久化所需节点、边与证据范围。大向量放入本地 .semantic-audit/blobs/，以摘要校验，数据库保留指针。标签由独立评测程序读取，不进学习库。

## 增量与复现

- 文件缓存键包含内容、模块、编译选项、依赖摘要、前端版本。签名或分派变化沿反向调用边重算，处理新增重载和此前未解引用。无法界定影响时重建模块与依赖方。
- 向量键包含规范化特征、上下文摘要、特征器、词表、模型及预处理版本。训练成员变化使全局拟合产物和相关判定失效。仅评估输入变化不得重训。框架配置变化使关联入口的隐式事件和证据失效。
- 批次事务写入 staging，只有依赖齐全且状态 complete 的运行可复用。记录随机种子、预算、版本、拆分和配置。重复运行比较去除时间和 run ID 后的排序结果。模式变化先拒读不兼容缓存，可重建派生数据，人工复核记录单独保留。

## 报告示意

以下是预期结构，ID 为便于阅读的别名。正式报告按触发点输出一行，包含规则与样本引用，完整路径可回查图边。

```json
{
  "kind": "lock_release_obligation",
  "status": "witnessed_deviation",
  "location": {"file": "test/Counter.java", "line": 14, "method": "sample.Counter.adjust"},
  "trigger": "pin(key)",
  "path": ["pin(key) returns", "skip=true", "return"],
  "object": "parameter[0]",
  "rule": {"after": "acquire", "require": "release", "binding": "same_receiver", "support": 4, "eligible": 4, "confidence": 1.0},
  "examples": ["train/Inventory.java#take", "train/Inventory.java#reset"],
  "roleEvidence": {"origin": "delegate", "symbol": "java.util.concurrent.locks.Lock.lock()", "similarity": null},
  "limits": ["explicit exits only", "ownership transfer outside scope"],
  "review": "pending",
  "possibleFalsePositive": "调用者约定接管锁",
  "suggestion": "核对锁所有权，若由本方法负责，获取成功后用 finally 覆盖提前返回。"
}
```

这里的 1.0 仅表示四个训练调用者均满足模板，无法据此估计漏洞成立概率。
