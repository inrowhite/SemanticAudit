# P5 Web 框架行为对照 · 2026-12-18

**八个请求的事件序列均与运行时观察一致。** 五个请求到达查询，三个空工单请求在输入检查处停止。另有一个配置证据不全的静态情景返回 unknown。实验检验固定工单样本上的框架建模，不衡量漏洞检出率。

## 环境与复现

使用 Windows、JDK 21.0.13.1、IR v5、PrintPilot 报告 v1，Spring Framework 6.2.15、Spring Security 6.5.7、MyBatis 3.5.19、SQLite JDBC 3.49.1.0。依赖锁定在 [清单](../fixtures/web/dependencies.csv)，只供受控实验。无训练过程、随机采样或模型调用。按 [样本说明](../fixtures/web/README.md) 执行 `./experiments/web.ps1`。

|文件|SHA-256|
|---|---|
|Pilot.java|4bc83d0b264f071bcecb0d867e47b526d9b843eb1c4f62afe0bdbb61b8c1dbca|
|Observe.java|ff29d4234bdd975db29e1bfdf284d4dc98df9e445e444001a9000383ae97a7ca|
|dependencies.csv|192938ed0ad3ac54b9a1c3e3ebd562c551792f73c0c05f2bfdb9426c0a7cedec|
|predicted.json|01355d744e1360cdb3d478d3aa9dec8415abe201bff7b55d7c10bbbfcc779d0d|
|observed.json|a318a2c4366bed46188c84f7b4329a414fa82b49bfd6a25cf0ebf3d4bcbc85a3|

两次运行的预测文件和观察文件分别逐字节一致。更换换行符、JDK 或依赖后应重新记录摘要。

## 证据来自哪里

1. [PrintPilot](../src/main/java/org/semanticaudit/framework/PrintPilot.java) 只读 [Pilot.java](../fixtures/web/src/Pilot.java) 的 javac 事实。从 GetMapping、RequestParam、唯一调用目标与直线 CFG 传播参数来源。Desk.preview 的形参顺序为工单、操作员，检查表达式的顺序相反。核对时按符号来源绑定，不能只比较参数个数。
2. 受控配置显式假设 Desk 为 Spring 管理的代理、MVC 拦截器和 MyBatis 查询插件已注册。样本使用 [Spring 方法安全](https://docs.spring.io/spring-security/reference/servlet/authorization/method-security.html) 调用非空检查。代理调用和实例内部调用依照 [Spring 代理语义](https://docs.spring.io/spring-framework/reference/core/aop/proxying.html) 分开记录。仅识别样本中的位置参数表达式，不执行任意 SpEL。
3. [Observe](../fixtures/web/oracle/Observe.java) 在独立 JVM 使用 [MockMvc](https://docs.spring.io/spring-framework/reference/testing/mockmvc.html) 发起请求，检查真实 AOP 代理。通过 [MyBatis 插件](https://mybatis.org/mybatis-3/configuration.html#plugins) 记录实际查询，核对绑定顺序和内存 SQLite 返回值。没有启动服务器或访问外部数据源。
4. 评分脚本读取两份已生成的文件，比较每个请求的完整事件序列和参数值。结构化路径包含原方法签名、调用点行号和参数来源。运行时只独立观测事件，未独立验证静态路径的每一个源码行号。

## 结果

|请求|检查顺序|结果|
|---|---|---|
|/preview|隐式 A、J|查询 A、J|
|/manual|显式 A、J|查询 A、J|
|/local|显式 A、J，随后实例内部调用|查询 A、J，无重复隐式事件|
|/operator-copy|显式 B、J，再隐式 A、J|首个事件操作员不同|
|/ticket-copy|显式 A、B，再隐式 A、J|首个事件工单不同|
|空工单 /preview|隐式 A、空值|拒绝输入，无查询|
|空工单 /manual|显式 A、空值|拒绝输入，无查询|
|空工单 /local|显式 A、空值|拒绝输入，无查询|

## 复核负担与边界

八条完整配置轨迹中没有未知项。单独遮蔽 /preview 的方法代理配置信息后，模型在第二步停止，保留 method_configuration_unknown，生成一条含两个步骤的待复核项。review.csv 记录路径、原因、步骤数及源码摘要。该数量是复核工作量的代理指标，尚无人工耗时、人员成本或误报率数据。

本次使用 Spring 测试上下文与内存查询。没有覆盖 Spring Boot 自动配置、完整过滤器链、动态 SQL、生产身份系统或跨项目扫描。条件、循环、未知注解表达式和未建模绑定不在直线样本契约内。不同主体或资源的事件仅表示参数来源不同，所有结果只用于解释模型行为。
