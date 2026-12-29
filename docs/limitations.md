# Interpretation limits · 如何使用结果

|Evidence|What remains open|
|---|---|
|A rule has strong support in training.|Repeated mistakes can be common. Training support is a count of applicable callers, independent of the path verdict.|
|A site has a witnessed deviation.|Check the ownership convention, object mapping and modeled exits. A static witness does not establish runtime reachability or security impact.|
|All modeled exits are satisfied.|Implicit JVM exceptions, unsupported aliasing, callbacks, dynamic dispatch and missing framework configuration may fall outside the model.|
|A run completed.|Check coverage, diagnostic files, unresolved calls, budget limits, abstentions and unexecuted checks. With no applicable sites, use the run summary.|
|A JAR was read.|The reader does not run the archive or assess arbitrary JARs for vulnerabilities. Missing dependency declarations affect resolution. The controlled comparison needs matching source evidence.|
|A synthetic holdout score looks high.|Report the explicit contract alongside the learned model. Include abstained positives in end-to-end misses. No third-party real-project blind trial has been run.|

## 复核顺序

1. 先读执行状态、覆盖范围和原因。遇到失败、缺依赖或预算耗尽要保留原诊断。零分母不计成 0% 或 100%。
2. 回到调用行和对象槽，检查显式退出、所有权与别名。工单 Web 模型只适用于固定的受控入口和配置。
3. 分开记录静态结论、受控运行时断言和人工判断。训练支持度、向量相似度和静态见证都不能解释为漏洞概率。
4. 使用独立输入清单。目录名保护无法发现改名复制或语义泄漏。IR v8 要重新提取旧源码拆分并重建模型和缓存。报告 v2 无法仅靠旧格式剩余行识别整对删除。
5. 快照、数据库和原始报告可能包含代码与身份信息。请保存在本地，提交问题时仅提供最小合成反例。历史与完整安装的跨平台可复现性尚未验证。

[Examples](examples.md) · [Data contract](data.md) · [Holdout](../experiments/p22.md)
