# Contributing to SemanticAudit

Start with a small, synthetic reproduction. State the JDK, Maven and PowerShell versions, expected and observed behavior, split, budget, seed or deterministic configuration, and which checks did not run. Share only sanitized excerpts. Keep real archives, credentials, source snapshots, SQLite files and generated reports local.

1. Read the [architecture](docs/architecture-map.md) and [data contract](docs/data.md). Keep module contracts independent. An IR change needs a version bump, migration or rebuild guidance, updated examples and compatibility tests.
2. Keep inputs read-only. Do not invoke a target project's build, tests or annotation processors. Fixture compilation must list controlled files explicitly and disable annotation processing.
3. Separate training, inference and scoring. Never fit on an oracle, a label, a repair or a later revision. Cover opposite roles and uncertain cases. A new rule needs normal and exceptional exits, receiver mismatch and insufficient evidence.
4. Follow [dependency preparation](README.md), then run the checks below from a fresh repository root. Keep the runtime assertions separate from the engine scores. Include failures and skipped checks in your results. Run performance probes alone.
5. Review the [source manifest](docs/source-files.txt) when adding or renaming files. Keep fixture and registration bytes stable. Preserve [Apache-2.0](LICENSE), the [project notice](NOTICE) and [third-party notices](THIRD_PARTY.md).

```powershell
./fixtures/locks/run.ps1
./experiments/build.ps1 -Jdk $env:JAVA_HOME -MavenHome $env:MAVEN_HOME -Regression
```

请使用独立的合成反例，记录未执行项、失败和复测。不得把统计异常或静态路径写成已确认漏洞。需要重建时保留旧证据和索引。
