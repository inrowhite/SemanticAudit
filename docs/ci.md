# Controlled regression · 自动化检查

[Workflow](../.github/workflows/ci.yml) · [Local setup](../README.md) · [中文复现步骤](../README.zh-CN.md)

## When the job runs

With GitHub Actions enabled, a push to `main` or a pull request opened, updated with commits or reopened against `main` requests one Windows job. Tag pushes do not trigger it. The job has a 45-minute limit. It requests only `contents: read`, checks out one revision with a pinned checkout action and disables credential persistence. It requires no personal token or repository secrets.

The workflow contains no release, tag creation, branch update, artifact upload or shared cache step. It uses the project's source and controlled fixtures only. Keep private inputs, snapshots and databases out of the source tree. The normal job log shows step progress and selected demo counts. Detailed test outputs remain in the runner workspace.

## Verifying the dedicated cache

[The Maven input list](../experiments/maven-inputs.csv) records relative paths and SHA-256 digests for 210 POMs and JARs in the prepared Maven 3.9.9 cache. The preparation build requests strict Maven checksums and compares the cache after resolution. The offline build checks before and after Maven runs. Use a dedicated cache. Extra POMs or JARs, missing entries or a digest mismatch stop the build. Preserve the old directory for review and prepare a separate clean workspace if checks fail. The recorded hashes describe the evaluated inputs and do not authenticate the initial download.

## How to reproduce it

1. Use a fresh checkout, PowerShell 7.4+, a full JDK 21 and Maven 3.9.x. The workflow selects the tools already installed on `windows-2022` and fails if the required versions are unavailable. Set `JAVA_HOME` and `MAVEN_HOME` directly on a local machine.
2. Follow the [dependency preparation instructions](../README.md). Only the two preparation commands need network access after checkout. Maven uses the [Central mirror](../experiments/central.xml) for plugins and dependencies. The Web script verifies the SHA-256 values of the [21 declared JARs](../fixtures/web/dependencies.csv). Preparation runs a subset of tests to populate the local Maven repository.
3. With `target/p23/m2`, `.semantic-audit/lib` and `.semantic-audit/web-lib` populated, run the commands below from the repository root. Offline users can supply those three trusted directories at the same relative paths and skip the online preparation. Keep the `central-only` repository identifier.

```powershell
$ErrorActionPreference = 'Stop'
$id = [guid]::NewGuid().ToString('N')
./experiments/build.ps1 -Jdk $env:JAVA_HOME -MavenHome $env:MAVEN_HOME -Run $id -Regression
$jar = (Resolve-Path "target/p23/$id/main/target/semantic-audit.jar").Path
./experiments/demo.ps1 -Jar $jar -Jdk $env:JAVA_HOME
```

The hosted job uses `ci` as its run ID in an empty workspace. Local runs use new IDs. [The build](../experiments/build.ps1) runs Maven offline for the full Java suite and fails on skipped tests. It runs the lock runtime assertions separately from the engine scores. [The regression](../experiments/regression.ps1) checks the standalone JAR, Web fixture and controlled experiments. The [demo](../experiments/demo.ps1) uses that same JAR with fresh outputs. A successful run does not establish production detection accuracy.

## Verification status · 验证状态

The hosted workflow, dependency downloads on a fresh runner and other operating systems remain unverified. Local offline results apply to the prepared toolchain and dependency set. Hosted timings should not be used as a performance baseline.

启用 Actions 后，向 `main` 推送，或面向 `main` 的拉取请求在创建、追加提交或重新打开时，会请求一轮限时检查。工作流只申请读取仓库内容的权限，不使用个人令牌，不创建标签、发布版本或上传附件。依赖准备需要联网，随后以离线模式打包、执行 Java 测试和受控回归，并用同一份 JAR 复跑示例。锁样本运行时断言与静态站点评分分开核对。托管环境、全新机器联网准备和其他平台仍待实测。
