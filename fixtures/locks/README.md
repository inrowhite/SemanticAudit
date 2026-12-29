# 锁协议冒烟样本

从仓库根目录执行 `./fixtures/locks/run.ps1`。脚本用 JDK 17+ 在独立 target 子目录编译三个受控文件，每次启动新 JVM。没有外部依赖。每个动态检查使用新锁，检查异常类型和当前线程的持有次数，再清理残留持有。共 14 项，包含训练端 4 项和测试端 10 项。

|输入|用途|
|---|---|
|[train/Inventory.java](train/Inventory.java)|仅此目录用于拟合，四个调用者、两组封装。委托方法自身不作为上层调用者计数|
|[test/Counter.java](test/Counter.java)|冻结后评估，六个调用者、七个获取站点，pin 和 claim 的训练频率均为零|
|[oracle/Check.java](oracle/Check.java)|运行时行为检查，不作为扫描输入|
|[oracle/sites.csv](oracle/sites.csv)|静态判定金标准，行号从 1 开始，仅供评测读取|

adjust 和 replace 的两种布尔输入分别覆盖正常释放和未释放路径。snapshot 验证别名，update 验证 finally。clear 没有释放。rotate 的运行时检查只观测入参 first，局部 second 的释放由源码标签单独验证。

预期四个偏离、三个满足。偏离表示违反本样本的局部释放约定。包装器的实现刻意很短，训练与测试共享底层 API，不能当作去重后的独立研究语料。样本不启动线程、不模拟死锁，也不评估真实安全影响。
