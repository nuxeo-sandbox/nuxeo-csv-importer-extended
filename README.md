# Description

This repository contains an extension of the Nuxeo Platform CSV importer: it also accepts a zip file holding a `metadata.csv` file and the files to import.

> [!IMPORTANT]
> This `lts2023` branch holds the LTS 2023 version of the plugin, which is no longer updated. The version for LTS 2025 is in the [`master`](https://github.com/nuxeo-sandbox/nuxeo-csv-importer-extended) branch.

> [!NOTE]
> Nuxeo also has a built-in zip import, supported as part of the platform. Before using this plugin, check whether the built-in import is enough for you: see [Plugin or built-in zip import?](#plugin-or-built-in-zip-import)

# How to build

```
git clone -b lts2023 https://github.com/nuxeo-sandbox/nuxeo-csv-importer-extended
cd nuxeo-csv-importer-extended
mvn clean install
```

The build also creates a Docker image. To build the plugin without it, use:

```
mvn -DskipDocker=true clean install
```


# How to use

This plugin extends the default CSV importer. All the [documentation of the CSV importer](https://doc.nuxeo.com/nxdoc/nuxeo-csv/) remains applicable. In addition, the **CSV** tab of the Web UI creation dialog also accepts a zip file holding:
- a `metadata.csv` file at the root of the zip, which follows the [format](https://doc.nuxeo.com/nxdoc/nuxeo-csv/#csv-file-definition) of the Nuxeo CSV importer
- the files to import, at the root of the zip or in subfolders

To attach a file to a document, put the path of the file inside the zip in the file column of the CSV file, for example `file:content`:

```csv
name,type,dc:title,file:content
contracts,Folder,Contracts,
contracts/contract-1,File,Contract 1,pdf/contract-1.pdf
photo-1,File,Photo 1,photo-1.jpg
```

- As with the CSV importer, `name` can be a path to create documents in subfolders (`contracts/contract-1` is created in the `contracts` folder created by the previous line).
- The document gets the name of the file as filename (`contract-1.pdf`).
- Files can also be referenced in complex and list properties, written in JSON, like `[{"file": {"content": "pdf/annex.pdf"}}]` for `files:files`.
- When a file is not in the zip, or is larger than the [maximum size](#maximum-file-size), the line is reported as an error and its document is not created.

A sample zip file is available [here](nuxeo-csv-importer-extended-core/src/test/resources/files/test-csv-importer.zip).

> [!TIP]
> `metadata.csv` must be at the root of the zip, otherwise the import fails with an error. On macOS, using **Compress** on a folder puts the folder itself in the zip: select the files inside the folder instead, then use **Compress**.

## Maximum file size

To protect the server against zip bombs (small zip files holding huge files once uncompressed), each file read from the zip is limited to 500 MB once uncompressed. When `metadata.csv` is larger, the import fails. To change this limit, set this property in `nuxeo.conf`, in bytes, or `-1` for no limit:

```
# 1 GB
nuxeo.csv.importer.extended.max.file.size=1073741824
```

## File names not encoded in UTF-8

Some zip tools, especially on Windows, do not encode file names in UTF-8. When such a name holds non-ASCII characters (like `é`), the zip file cannot be read: the import fails with an `invalid CEN header` error.

With the LTS 2025 version of the plugin (`master` branch), set the charset of these names in the `org.nuxeo.ecm.zip.file.reader.charset.fallback` configuration property, for example with this XML extension in Nuxeo Studio. The zip file is read as UTF-8 first, then with this charset. This platform property also applies to the other zip features of Nuxeo, like the built-in zip import.

```xml
<extension target="org.nuxeo.runtime.ConfigurationService" point="configuration">
  <property name="org.nuxeo.ecm.zip.file.reader.charset.fallback">cp850</property>
</extension>
```

# Plugin or built-in zip import?

Nuxeo has a built-in zip import, provided by the File Manager (`CSVZipImporter`). It is part of the platform and supported, while this plugin is not (see [Support](#support)). If the built-in import is enough for you, prefer it.

## Using the built-in zip import

1. Create a zip file holding a `meta-data.csv` file (with a dash) at its root, and the files to import.
2. In Web UI, drag and drop the zip file on a folder (or use the **Import** tab of the creation dialog), then click **Create**. Do not click **Add Properties**: it creates a single document holding the zip file.

With the REST API, call the `FileManager.Import` operation with the zip file as input and the target folder (path or id) in the `currentDocument` context variable.

Example of `meta-data.csv`:

```csv
id,type,dc:title,dc:description,file.content
contract-1,File,Contract 1,Signed contract,contract-1.pdf
photo-1,File,Photo 1,,images/photo-1.jpg
```

- `id`: the name of the document. When a document with this name already exists in the target folder, it is updated. Without an `id` column, documents get a random name.
- Never leave an `id` empty: the line would then update the target folder itself.
- `type`: the document type, required to create a document.
- Properties: use `prefix:field` for schemas with a prefix, like `dc:title`, and `schema.field` for schemas without prefix, like `file.content`. A column that does not match a property is ignored, so `file:content` is ignored.
- Values: only text, integers, longs and dates written as `dd/MM/yyyy` are imported. Other values (decimals, booleans, lists, complex properties, other date formats) are ignored.
- Files: only for properties named `content`, like `file.content`. The document gets the path of the file in the zip as filename (`images/photo-1.jpg`). When the file is not in the zip, the property is left empty.
- Save the CSV file without BOM (Excel's "CSV UTF-8" format adds one): with a BOM, the first column is not recognized.

## Comparison

| | Built-in zip import | This plugin |
|---|---|---|
| Support | Part of the platform, supported | Sandbox plugin, not supported |
| CSV file in the zip | `meta-data.csv` | `metadata.csv` |
| In Web UI | Drop the zip file on a folder, then click **Create** | **CSV** tab of the creation dialog |
| Subfolders | No, all the documents are created in the target folder | Yes, `name` can be a path like `folder/document` |
| Values | Text, integers, longs and `dd/MM/yyyy` dates | All the values supported by the CSV importer, including lists and complex properties |
| Files | Properties named `content` | Any file property, also in complex and list properties |
| Execution | Immediate, during the upload request | In the background, with a progress bar |
| Errors | Only in the server logs. An invalid line (unknown type, `id` holding a `/`, ...) stops the import | Import report with the result of each line, also by email if requested |
| CSV file with BOM | First column not recognized | Supported |

In short, the built-in import is enough for simple imports: documents with text, number or date properties and their main file, all in the same folder. Use this plugin when you need subfolders, other types of values, files in complex properties or an import report.

# Known limitations
This plugin is a work in progress.

- Only the size of each file of the zip is limited (see [Maximum file size](#maximum-file-size)), not the total size of an import: a zip file can hold many files, and each line referencing a file reads it again.

# Support

**These features are not part of the Nuxeo Production platform.**

These solutions are provided for inspiration and we encourage customers to use them as code samples and learning resources.

This is a moving project (no API maintenance, no deprecation process, etc.) If any of these solutions are found to be useful for the Nuxeo Platform in general, they will be integrated directly into platform, not maintained here.

# Nuxeo Marketplace
This plugin is published on the [marketplace](https://connect.nuxeo.com/nuxeo/site/marketplace/package/nuxeo-csv-importer-extended)

# License

[Apache License, Version 2.0](http://www.apache.org/licenses/LICENSE-2.0.html)

# About Nuxeo

Nuxeo Platform is an open source Content Services platform, written in Java. Data can be stored in both SQL & NoSQL databases.

The development of the Nuxeo Platform is mostly done by Nuxeo employees with an open development model.

The source code, documentation, roadmap, issue tracker, testing, benchmarks are all public.

Typically, Nuxeo users build different types of information management solutions for [document management](https://www.nuxeo.com/solutions/document-management/), [case management](https://www.nuxeo.com/solutions/case-management/), and [digital asset management](https://www.nuxeo.com/solutions/dam-digital-asset-management/), use cases. It uses schema-flexible metadata & content models that allows content to be repurposed to fulfill future use cases.

More information is available at [www.nuxeo.com](https://www.nuxeo.com)
