# Third-party materials

SemanticAudit maintains the Java sources, controlled examples and expected results in this tree. See the [research references](docs/research.md). The source distribution excludes dependency binaries and external source archives. The notices below apply to third-party materials only.

## Executable JAR

Maven Shade assembles the application and six Maven Central artifacts. The [dependency manifest](fixtures/web/dependencies.csv) lists each group, artifact, version and SHA-256 for the original input JAR. Match the six names below against that manifest when checking build inputs. The executable has its own checksum.

| Group | Artifact | Version | Use |
| --- | --- | --- | --- |
| org.springframework | spring-core | 6.2.15 | Repackaged ASM for reading class files |
| org.springframework | spring-jcl | 6.2.15 | Spring logging bridge |
| org.xerial | sqlite-jdbc | 3.49.1.0 | SQLite driver and bundled native libraries |
| com.fasterxml.jackson.core | jackson-annotations | 2.18.3 | JSON annotations |
| com.fasterxml.jackson.core | jackson-core | 2.18.3 | JSON parsing and writing |
| com.fasterxml.jackson.core | jackson-databind | 2.18.3 | Object mapping |

The assembly merges services and matching notice resources. It omits original dependency signatures and module descriptors. Preserve the following embedded documents together.

| Component | Paths relative to `META-INF/` in the executable |
| --- | --- |
| Spring | `license.txt` and `notice.txt`, including terms for repackaged components such as ASM, CGLIB and Objenesis |
| SQLite JDBC | `maven/org.xerial/sqlite-jdbc/LICENSE` and `maven/org.xerial/sqlite-jdbc/LICENSE.zentus` |
| Jackson | `LICENSE`, `NOTICE`, `FastDoubleParser-LICENSE`, `FastDoubleParser-NOTICE` and `thirdparty-LICENSE` |

## Supplemental texts for Jackson Core

Jackson Core 2.18.3 already contains a repackaged copy of FastDoubleParser. Its embedded `META-INF/maven/com.fasterxml.jackson.core/jackson-core/pom.xml` identifies `ch.randelshofer:fastdoubleparser` version 1.0.90. The original Jackson Core JAR contains the following differences.

- `NOTICE` and `FastDoubleParser-NOTICE` refer to MIT for FastDoubleParser. The file named `FastDoubleParser-LICENSE` contains Apache License 2.0 text.
- `FastDoubleParser-NOTICE` also cites `fast_double_parser` under BSL. The supplied `thirdparty-LICENSE` contains MIT text for `fast_float` and two-clause BSD text for `bigint`. It includes no separate BSL text for `fast_double_parser`.

We retain the supplied files and provide these two additional upstream texts. Both are under `licenses/` in the source archive and `META-INF/semanticaudit/licenses/` in the executable.

| Source | Included file | SHA-256 |
| --- | --- | --- |
| [FastDoubleParser v1.0.90](https://github.com/wrandelshofer/FastDoubleParser/blob/v1.0.90/LICENSE) | [MIT, Werner Randelshofer, 2024](licenses/FastDoubleParser-1.0.90-MIT.txt) | `81d823fe15b2f9dc51ae0fd8b19a77cea1e0ca3abf7b0252a2de410521fff05e` |
| [fast_double_parser, revision 07d9189](https://github.com/lemire/fast_double_parser/blob/07d9189a8fb815fe800cb15ca022e7a07093236e/LICENSE.BSL) | [Boost Software License 1.0, Daniel Lemire](licenses/fast_double_parser-Boost-1.0.txt) | `c343ed99bee51b85f012a1d71dea81569540f8a457e12cbd21bfedee38dc62bc` |

The [versioned notice](https://github.com/wrandelshofer/FastDoubleParser/blob/v1.0.90/NOTICE) links to an earlier MIT file dated 2023. The tagged license above carries the 2024 attribution. Both the original Jackson credits and the tagged text are retained. The fast_float and bigint texts remain in `META-INF/thirdparty-LICENSE`. The [SemanticAudit license](LICENSE), [project notice](NOTICE) and this inventory are also bundled under `META-INF/semanticaudit/`.

## Build and experiment inputs

The remaining 15 entries in the [Web fixture manifest](fixtures/web/dependencies.csv) are separate test inputs. The [build configuration](pom.xml) also declares JUnit Jupiter as a test dependency. The JDK, Maven, build plugins and PowerShell are supplied separately. [Optional historical inputs](experiments/history.csv) list two Apache Commons Lang source archives by version and digest. The controlled regression does not use those archives.
