# Source distribution

The source tree is a curated export. It includes this project's Java implementation, tests, synthetic fixtures, evaluation labels, experiment drivers, dependency coordinates, checksums and selected research notes. The list in [source-files.txt](source-files.txt) is exhaustive, including itself. Compare a new export with this list before distribution.

The [P28–P35 research snapshot](../research/README.md) includes code, protocols and aggregate results only. The fixtures and labels mentioned above belong to the earlier Java release. The later research datasets, predictions and models remain local.

Only the training split is used to fit models. Keep development and test sources separate. The oracle directories are for scoring or isolated runtime assertions. Prediction does not receive the scoring labels. For the holdout study, the registration and input files are byte-sensitive.

Installed tools, local dependency caches, target directories, databases and sidecars, snapshots, archives, generated reports, internal correspondence and review logs stay outside this tree. The [P19–P23 summary](delivery-p19-p23.md) replaces machine-specific evidence. The evaluation notes report controlled observations only.

SemanticAudit is licensed under [Apache-2.0](../LICENSE). Its [notice](../NOTICE) and [third-party inventory](../THIRD_PARTY.md) identify the components and additional terms included in the executable.
