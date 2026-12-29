# 打印工单 Web 样本

本目录仅用于离线框架行为对照。所有身份、打印任务和请求均为合成值。Checks 只验证两个参数非空。没有登录、授权策略、真实业务数据或外部 HTTP 端口。

|文件|职责|
|---|---|
|[src/Pilot.java](src/Pilot.java)|唯一分析输入，包含 Counter、Desk、Checks、Tickets 和 Settings|
|[oracle/Observe.java](oracle/Observe.java)|独立进程内构建 Spring 上下文、MockMvc、MyBatis Mapper、查询插件和内存 SQLite，记录实际事件|
|[dependencies.csv](dependencies.csv)|21 个制品的坐标和首次下载后的 SHA-256，复跑时校验内容一致性|
|[web.ps1](../../experiments/web.ps1)|隔离预测和观察，核对八组事件，导出不完整配置的待复核项|

在当前工作区根目录执行 `./experiments/web.ps1`。首次在其他环境运行时先按根目录 README 构建分析器，再使用以下命令。依赖准备阶段只从 Maven Central 下载清单内缺失的 JAR 并校验摘要，单独执行。正常实验不请求网络。

```powershell
./experiments/web.ps1 -PrepareDependencies
./experiments/web.ps1 -Jdk $env:JAVA_HOME -Jar target/semantic-audit.jar
```

脚本仅使用 javac -proc:none 编译固定的两个受控样本文件，每次使用独立的 target/web/classes-* 目录。Spring 只在观察进程运行。静态分析阶段使用 JDK 编译器的显式类路径，不加载样本类，不调用测试入口。WebPilotTest 需要已准备好的 .semantic-audit/web-lib，未准备时会跳过该组测试。

固定请求参数为 actor=A、job=J、other=B。blank 组省略业务内容，传入空字符串作为 job。运行时观察会检查异常类型、调用顺序、MyBatis 参数映射和查询结果，发现差异时抛错。配置不完整另作静态弃判实验，不计入八个运行时请求。
