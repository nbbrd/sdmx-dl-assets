# sdmx-dl assets

Generated assets of [sdmx-dl](https://github.com/nbbrd/sdmx-dl), published as GitHub release assets so that the main repository stays clean.

## Flow catalog

The [`catalog`](https://github.com/nbbrd/sdmx-dl-assets/releases/tag/catalog) release is refreshed daily by the [catalog workflow](.github/workflows/catalog.yml) with the sdmx-dl API of the latest snapshot:

| Asset           | Content                                                                                                                           |
|-----------------|-----------------------------------------------------------------------------------------------------------------------------------|
| `flows.csv.gz`  | Same as `sdmx-dl search flows "" -m 0 -l en --plain-text`, without `Score` (columns `Source`, `Database`, `Ref`, `Name`, `Description`) |
| `sources.csv`   | Same as `sdmx-dl list sources -l en`, public sources only                                                                         |
| `manifest.json` | Format version, date, sdmx-dl version, counts, and size and SHA-256 of the other assets                                           |
| `report.md`     | Changes since the previous snapshot and sources that failed (also used as release notes)                                          |

Stable download URL: `https://github.com/nbbrd/sdmx-dl-assets/releases/download/catalog/<asset>`

Only the sources whose confidentiality is `PUBLIC` are queried and published (in `flows.csv.gz` as well as in `sources.csv`).
The flows of a source that fails are kept from the previous snapshot, so a temporary outage does not remove them.
The catalog is not published if it lost more than half of its flows; run the workflow manually with `force` to override.

## History

The workflow loads each public source and commits the statistics of the day to [`history/`](history)
(a rerun on the same day replaces the rows of that day); the daily commit also keeps the scheduled workflow enabled.

[`history/runs.csv`](history/runs.csv) has one row per day:
`Date`, `Version`, `Status` (`published`, `forced` or `rejected` by the guard), `Seconds` (total dump time), `Sources`, `Failures`, `Flows`, `Added`, `Removed`, `Versioned`, `Modified`, `NewContent`, `GzipBytes` (size of `flows.csv.gz`).

[`history/sources.csv`](history/sources.csv) has one row per source and per day:

| Column               | Meaning                                                                                               |
|----------------------|-------------------------------------------------------------------------------------------------------|
| `Status`             | `ok`, `empty`, `partial` (some databases failed), `kept` (failed, flows kept from previous) or `failed` |
| `Error`              | Failure types: `timeout`, `http-<code>`, `ssl`, `connection`, `parse` or `other`                      |
| `Seconds`            | Time spent loading the source (four sources are loaded in parallel)                                   |
| `Flows`              | Number of flows                                                                                       |
| `Added`, `Removed`   | Flows added or removed since the previous snapshot, version bumps excluded                            |
| `Versioned`          | Flows whose ref only changed in version                                                               |
| `Modified`           | Flows with the same ref but another name or description (`NameChanged`, `DescriptionChanged`)         |
| `NewContent`         | Flows whose searchable text (source, database, id, name, description) is new, i.e. to embed again     |
| `NoDescription`      | Flows without description                                                                             |
| `NameIsId`           | Flows whose name is their id                                                                          |
| `DuplicateNames`     | Flows sharing their name with another flow of the same source                                         |
| `NonEnglishNames`    | Flows whose name looks non-English despite `-l en` (heuristic)                                        |

## Scripts

The workflow runs [`Catalog.java`](.github/scripts/catalog/Catalog.java) with [JBang](https://www.jbang.dev), which resolves its dependencies (`sdmx-dl-standalone`, picocli, picocsv). To run it locally:

```shell
jbang -Dsdmxdl.version=<snapshot> .github/scripts/catalog/Catalog.java dump --out out/dump
jbang -Dsdmxdl.version=<snapshot> .github/scripts/catalog/Catalog.java report --dump out/dump --out out/catalog --history out/history --sdmxdl-version test [--previous flows.csv.gz] [--force]
```
