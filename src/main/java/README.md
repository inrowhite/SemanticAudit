# 源码布局

根包为 org.semanticaudit。P1 包含 cli、source、ir 和 storage。P2 增加 semantic、cluster 和 mining。P3 在 source 中构建 CFG，analysis 绑定事件并筛选规范，verification 生成路径证据，storage 缓存静态证明。后续按 [模块契约](../../../docs/architecture.md) 逐步扩展。
