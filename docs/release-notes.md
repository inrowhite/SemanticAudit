# SemanticAudit v0.1.0-alpha.1

**Local candidate for review. No release has been published.**

SemanticAudit is an offline Java 21 research CLI. Fit a model on one source split and inspect explicit lock paths on another. Review the call site, receiver and modeled exits in JSONL. Use `jar-stats` for read-only archive inventory. Comparing selected counter operations across source and bytecode also requires a test snapshot from the same sources.

## Verify and run

Keep all seven files together. Use a trusted copy of `SHA256SUMS` to check the executable, source ZIP, per-file source digests, license and notices. A checksum alone cannot authenticate a publisher.

Set `JAVA_HOME` to a full JDK 21 installation. Run this in the directory containing the files with PowerShell 7.4 or later. The executable includes its runtime dependencies.

```powershell
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$files = @(
    'semantic-audit.jar'
    'SemanticAudit-0.1.0-alpha.1-source.zip'
    'SOURCE-SHA256.txt'
    'LICENSE'
    'NOTICE'
    'THIRD_PARTY.md'
)
$lines = @(Get-Content -LiteralPath ./SHA256SUMS)
if ($lines.Count -ne $files.Count) { throw 'Unexpected checksum count' }
foreach ($file in $files) {
    $hash = (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($lines -cnotcontains "$hash  $file") { throw "Checksum mismatch for $file" }
}
& "$env:JAVA_HOME/bin/java" -jar ./semantic-audit.jar --version
& "$env:JAVA_HOME/bin/java" -jar ./semantic-audit.jar --help
```

For the [controlled demo](examples.md), unpack the verified source ZIP into a fresh directory and place the verified JAR beside the root [README](../README.md). Building from source requires Maven 3.9.x and the documented dependency caches. When migrating to IR v8, extract both source splits again, refit the model and rebuild module and proof caches.

## Local verification

Testing used Windows 11, PowerShell 7.7, Corretto 21 and Maven 3.9.9. Two offline builds in separate directories produced byte-identical JARs on the same machine.

| Check | Result |
| --- | --- |
| Java tests | 103 passed in each build, none skipped |
| Standalone CLI and controlled regression | 38 process checks and 20 regression steps passed |
| Lock fixture | 14 runtime assertions passed. The explicit contract and learned model each reported four deviations and three satisfied sites. |
| Web fixture | Eight traces matched. One configuration remained unknown. |
| [Synthetic holdout](../experiments/p22.md) | Both approaches found 11 of 12 protocol deviations and raised no false alarms at eight compliant sites. The learned model assigned 12 of 18 known roles correctly, misclassified four and abstained on two. |

## Limits and licensing

Static evidence needs human review. A path cannot confirm a vulnerability. Archive inventory leaves vulnerability assessment unperformed. An independent agent designed the synthetic holdout. Real-project blind evaluation, hosted CI, fresh online installation and other operating systems remain unverified. See [interpretation limits](limitations.md).

SemanticAudit is licensed under [Apache-2.0](../LICENSE). Keep the [project notice](../NOTICE) and [third-party terms](../THIRD_PARTY.md) with the distribution. The JAR retains the upstream resources and supplies the MIT text for FastDoubleParser 1.0.90 and Boost Software License 1.0 text for fast_double_parser under `META-INF/semanticaudit/licenses/`.
