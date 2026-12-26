# AGENTS.md

Nuxeo plugin extending the platform CSV importer: the **CSV** tab of the Web UI creation dialog also accepts a zip file holding a `metadata.csv` file and the files it references. The user documentation is in `README.md`. Its "Plugin or built-in zip import?" section was verified at runtime on LTS 2023 and LTS 2025: do not re-investigate it unless needed.

## Branches

| Branch | Nuxeo | Status |
|---|---|---|
| `master` | LTS 2025 | The only branch to update, until LTS 2027 is released |
| `lts2023` | LTS 2023 | Frozen |
| `lts2021` | LTS 2021 | Frozen |

- Work on `master` only. Do not commit to `lts2023` or `lts2021` (no fixes, no backports) unless the user explicitly asks.
- When LTS 2027 is released, `master` moves to LTS 2027 and the LTS 2025 code goes to an `lts2025` branch.

## Build and test

- `mvn clean install` (the Docker module is commented out in the root `pom.xml`).
- Tests: `nuxeo-csv-importer-extended-core/src/test/java/org/nuxeo/labs/TestCSVImporterExtendedImpl.java` (JUnit 4, `FeaturesRunner`). Tests build their zip files with `ZipOutputStream` (`createZip()`).

## Code

- `CSVImporterExtendedImpl` sends zip files to `CSVImporterExtendedWork`, and the other files to the standard importer.
- `CSVImporterExtendedWork` extends the platform `CSVImporterWork` and only overrides how `metadata.csv` and the files are read from the zip. Keep delegating to the platform class: copying its `work()` loses the BOM handling, the error reports and the line limit (`nuxeo.csv.importer.max.lines`).
- Zip files are opened with `ZipFileReader.newZipFile()`, which supports a charset fallback for non-UTF-8 file names.
- Each file read from the zip is limited by `nuxeo.csv.importer.extended.max.file.size` (default 500 MB). Bytes are counted while reading, because the size declared in a zip file can be wrong.
- An error of the import report shown in Web UI needs its label in `nuxeo-csv-importer-extended-webui/src/main/resources/web/nuxeo.war/ui/i18n/messages.json`.
- `@since` on new public API uses the plugin version, like `2025.0.0`.

## GitHub workflows

All workflows are manual (`workflow_dispatch`) and run on the selected branch: select `master` for LTS 2025.
