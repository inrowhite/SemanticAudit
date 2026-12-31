# SemanticAudit

[简体中文](README.zh-CN.md) · [Architecture](docs/architecture-map.md) · [CI](docs/ci.md) · [Worked examples](docs/examples.md) · [Experiments](experiments/README.md) · [Release notes](docs/release-notes.md) · [P28–P35 research](research/README.md)

SemanticAudit is an offline Java 21 static analysis CLI for developers and researchers studying how a project uses its own APIs. Learn a protocol from one set of Java sources, then inspect paths through a separate set. Each lock finding identifies a call site and records the evidence or the gap that prevented a decision.

**Alpha candidate · 0.1.0-alpha.1** · Results require human review. A static path cannot confirm a vulnerability.

## Can a method return while it still holds a lock?

In [`Counter.adjust`](fixtures/locks/test/Counter.java#L13-L18), `pin` acquires the lock on line 14. The method contains a matching release, but line 15 can skip it.

```java
public void adjust(Lock key, boolean skip) {
    pin(key);
    if (skip) return;
    value++;
    unpin(key);
}
```

With `skip=true`, the verifier reports `witnessed_deviation` at the acquisition. In [`snapshot`](fixtures/locks/test/Counter.java#L27-L32), a `finally` block releases the same lock through an alias. That site is `satisfied` on the modeled paths.

| Question | Input | Output |
| --- | --- | --- |
| Which paths violate a learned protocol? | Separate UTF-8 training and test sources | SQLite snapshots, a fitted model, JSONL findings and a JSON summary |
| How much of a JAR could the reader inspect? | A JAR, with optional dependency declarations | `jar-stats` reports structure, coverage and unresolved references without running the archive |
| Where do source and bytecode agree? | A controlled JAR and a test snapshot from the same sources | `counter-compare` compares selected integer field operations by JVM method signature |

## Quick start

Choose one route, then run the demo in the same PowerShell session. Set `JAVA_HOME` to a **full JDK 21** installation. The commands use PowerShell 7.4+. Local testing used Windows 11, PowerShell 7.7, Corretto 21 and Maven 3.9.9. Other platforms remain unverified.

### A. Use a local executable JAR

Only the JDK and `semantic-audit.jar` are required for the CLI. Run this from the directory containing the JAR. For the demo, place the JAR at the root of the matching source tree. Compare the printed SHA-256 with `SHA256SUMS` before running Java. The source tree contains no binaries.

```powershell
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$jar = (Resolve-Path ./semantic-audit.jar).Path
Get-FileHash -Algorithm SHA256 $jar
& "$env:JAVA_HOME/bin/java" -jar $jar --version
& "$env:JAVA_HOME/bin/java" -jar $jar --help
& "$env:JAVA_HOME/bin/java" -jar $jar verify --help
```

The CLI help is in Chinese. Append `--help` to any subcommand to see its arguments.

### B. Build from source

Run from the repository root with `MAVEN_HOME` set to Maven 3.9.x. The build expects a Maven repository at `target/p23/m2` and the [21 fixture dependencies](fixtures/web/dependencies.csv) in `.semantic-audit/lib` and `.semantic-audit/web-lib`. For an offline machine, copy these three prepared directories from a trusted environment, preserving their relative paths and the Maven repository ID `central-only`.

**Network preparation only.** Skip this block if the caches are ready. With network access approved, these commands fetch missing dependencies from [Maven Central](experiments/central.xml). Preparation runs a subset of the tests to load build plugins and the test provider. The full offline test run follows separately. A fresh, networked installation remains unverified.

```powershell
./experiments/build.ps1 -Jdk $env:JAVA_HOME -MavenHome $env:MAVEN_HOME -Prepare
./experiments/web.ps1 -Jdk $env:JAVA_HOME -PrepareDependencies
```

**Offline build.** Each run uses a new directory. The script fails on test failures or skipped tests. Add `-Regression` to the build command to include the controlled experiments.

```powershell
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$id = [guid]::NewGuid().ToString('N')
./experiments/build.ps1 -Jdk $env:JAVA_HOME -MavenHome $env:MAVEN_HOME -Run $id
$jar = (Resolve-Path "target/p23/$id/main/target/semantic-audit.jar").Path
& "$env:JAVA_HOME/bin/java" -jar $jar --version
& "$env:JAVA_HOME/bin/java" -jar $jar --help
```

### Run the controlled demo

From the source root, use the `$jar` set by either route. The script creates fresh outputs for the lock example, a deliberately small verification budget and an inventory of a JAR built from the fixture.

```powershell
./experiments/demo.ps1 -Jar $jar -Jdk $env:JAVA_HOME
```

Expect **four deviations and three satisfied sites** for each strategy across the same seven lock acquisitions. The explicit contract (`D`) and learned protocol (`Proposed`) agree on this fixture. The separate lock runtime suite has 14 assertions.

Check coverage even when the command succeeds. `unknown` means evidence was insufficient, for example after the path budget ran out. `abstained` means the strategy declined a judgment. `not_run` marks an omitted check, including vulnerability assessment in the archive inventory. Exit codes are `0` for completion or help, `1` for execution failure and `2` for usage errors. Keep JSON on stdout separate from diagnostics on stderr.

## What the experiments show

In the [P22 synthetic holdout](experiments/p22.md), both the learned approach and the explicit contract found **11 of 12 protocol deviations**, with zero false positives among eight compliant sites. Three sites with unknown labels were counted separately. Of 18 known method roles, the learned approach assigned 12 correctly, misclassified four and abstained on two.

For operations with zero training calls, the learned approach found six of seven deviations versus two for exact matching. The experiment did not establish a reduction in false positives. All four roles in the misleading-name families were misclassified. An independent agent designed these synthetic families. No third-party blind evaluation on real projects was performed.

## Scope and contributing

- Read the [limitations](docs/limitations.md) before interpreting a finding. Archive inventory provides no general-purpose vulnerability detection.
- Keep inputs read-only, train and test separately, and reserve `oracle` files for evaluation. Snapshots may contain source material. Keep them local. See the [data contract](docs/data.md) and [source distribution](docs/scope.md).
- See [Contributing](CONTRIBUTING.md) and the [changelog](CHANGELOG.md). SemanticAudit uses [Apache-2.0](LICENSE). See the [project notice](NOTICE) and [third-party terms](THIRD_PARTY.md) for bundled components.
