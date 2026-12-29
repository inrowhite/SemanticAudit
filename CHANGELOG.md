# Changelog

## [0.1.0-alpha.1](docs/release-notes.md) · local candidate

- Include the [Apache-2.0 license](LICENSE), [project notice](NOTICE) and supplemental [third-party terms](THIRD_PARTY.md) in both source and binary distributions.
- Extract Java 21 facts with annotation processing disabled. Fit a local model on the training split, then inspect receiver-specific lock obligations and modeled exits on a separate test split.
- Report unknowns, abstentions and missing coverage. Read JAR structure offline. Pair a controlled JAR with a matching snapshot for structural or limited counter comparisons.
- Include [controlled examples](docs/examples.md), [synthetic experiments](experiments/README.md) and an isolated Maven build with standalone package checks.
- Upgrade older data by re-extracting both source splits, fitting again and rebuilding module and proof caches. See [IR v8 and report v2](docs/data.md).
- [Limitations](docs/limitations.md) include misleading method names, unresolved receivers and incomplete framework models. This candidate has no published release or verified hosted CI result.
