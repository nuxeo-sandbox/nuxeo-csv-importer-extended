package org.nuxeo.labs;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.nuxeo.ecm.csv.core.CSVImporterExtendedImpl.ZIP_MIMETYPE;
import static org.nuxeo.ecm.csv.core.CSVImporterExtendedWork.MAX_FILE_SIZE_PROP_NAME;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.Serializable;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import jakarta.inject.Inject;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.nuxeo.common.utils.FileUtils;
import org.nuxeo.ecm.core.api.Blob;
import org.nuxeo.ecm.core.api.Blobs;
import org.nuxeo.ecm.core.api.CoreSession;
import org.nuxeo.ecm.core.api.DocumentModel;
import org.nuxeo.ecm.core.api.DocumentModelList;
import org.nuxeo.ecm.core.api.PathRef;
import org.nuxeo.ecm.core.test.DefaultRepositoryInit;
import org.nuxeo.ecm.core.test.annotations.Granularity;
import org.nuxeo.ecm.core.test.annotations.RepositoryConfig;
import org.nuxeo.ecm.csv.core.CSVImportLog;
import org.nuxeo.ecm.csv.core.CSVImporter;
import org.nuxeo.ecm.csv.core.CSVImporterExtendedImpl;
import org.nuxeo.ecm.csv.core.CSVImporterOptions;
import org.nuxeo.ecm.csv.core.CSVImporterOptions.ImportMode;
import org.nuxeo.ecm.platform.test.PlatformFeature;
import org.nuxeo.runtime.api.Framework;
import org.nuxeo.runtime.test.runner.Deploy;
import org.nuxeo.runtime.test.runner.Features;
import org.nuxeo.runtime.test.runner.FeaturesRunner;
import org.nuxeo.runtime.test.runner.TransactionalFeature;
import org.nuxeo.runtime.test.runner.WithFrameworkProperty;

@RunWith(FeaturesRunner.class)
@Features({ PlatformFeature.class, TransactionalFeature.class })
@RepositoryConfig(init = DefaultRepositoryInit.class, cleanup = Granularity.METHOD)
@Deploy({ "nuxeo-csv-importer-extended-core", //
        "org.nuxeo.ecm.platform.types", //
        "org.nuxeo.ecm.platform.webapp.types", //
        "org.nuxeo.ecm.csv.core", //
        "nuxeo-csv-importer-extended-core:OSGI-INF/test-types-contrib.xml", //
        "nuxeo-csv-importer-extended-core:OSGI-INF/test-zip-charset-contrib.xml" })
public class TestCSVImporterExtendedImpl {

    protected static final CSVImporterOptions OPTIONS = new CSVImporterOptions.Builder().sendEmail(false)
                                                                                        .importMode(ImportMode.CREATE)
                                                                                        .build();

    @Inject
    protected CoreSession coreSession;

    @Inject
    protected CSVImporter csvImporter;

    @Inject
    protected TransactionalFeature txFeature;

    protected DocumentModel testFolder;

    @Before
    public void createTestFolder() {
        testFolder = coreSession.createDocument(coreSession.createDocumentModel("/", "testFolder", "Folder"));
        txFeature.nextTransaction();
    }

    @Test
    public void shouldBeCustomService() {
        CSVImporter importer = Framework.getService(CSVImporter.class);
        assertTrue(importer instanceof CSVImporterExtendedImpl);
    }

    @Test
    public void shouldImportCsvZip() throws IOException {
        File zipFile = FileUtils.getResourceFileFromContext("files/test-csv-importer.zip");
        String importId = launchImport(Blobs.createBlob(zipFile, ZIP_MIMETYPE));

        assertTrue(getErrors(importId).isEmpty());
        DocumentModelList children = getImportedDocuments();
        assertEquals(6, children.size());
        assertEquals(2, children.stream().filter(child -> "Folder".equals(child.getType())).count());
        Blob blob = (Blob) getDocument("TheFolder/TheFolder2/excel").getPropertyValue("file:content");
        assertNotNull(blob);
        assertEquals("spreadsheet.xlsx", blob.getFilename());
    }

    @Test
    public void shouldImportCsvFile() throws IOException {
        File csvFile = FileUtils.getResourceFileFromContext("files/meta-data.csv");
        String importId = launchImport(Blobs.createBlob(csvFile));

        assertTrue(getErrors(importId).isEmpty());
        assertEquals(6, getImportedDocuments().size());
    }

    @Test
    public void shouldImportComplexAndListPropertiesWithFiles() throws IOException {
        String address = """
                {"street": "1 Main Street", "city": "Paris", "map": {"content": "maps/paris.txt"}}""";
        String files = """
                [{"file": {"content": "attachments/notes.txt"}}]""";
        String csv = "name,type,dc:title,csvtest:address,files:files\n" //
                + "doc,File,Doc," + csvValue(address) + "," + csvValue(files) + "\n";
        String importId = launchImport(createZip(Map.of("metadata.csv", csv, //
                "maps/paris.txt", "Map of Paris", //
                "attachments/notes.txt", "Some notes")));

        assertTrue(getErrors(importId).isEmpty());
        DocumentModel doc = getDocument("doc");
        @SuppressWarnings("unchecked")
        var addressValue = (Map<String, Serializable>) doc.getPropertyValue("csvtest:address");
        assertEquals("1 Main Street", addressValue.get("street"));
        assertEquals("Paris", addressValue.get("city"));
        assertBlob("paris.txt", "Map of Paris", (Blob) addressValue.get("map"));
        @SuppressWarnings("unchecked")
        var filesValue = (List<Map<String, Serializable>>) doc.getPropertyValue("files:files");
        assertEquals(1, filesValue.size());
        assertBlob("notes.txt", "Some notes", (Blob) filesValue.get(0).get("file"));
    }

    @Test
    public void shouldImportMetadataCsvWithBom() throws IOException {
        String csv = "\uFEFFname,type,dc:title\ndoc,File,Doc\n";
        String importId = launchImport(createZip(Map.of("metadata.csv", csv)));

        assertTrue(getErrors(importId).isEmpty());
        assertEquals("Doc", getDocument("doc").getTitle());
    }

    @Test
    public void shouldReportMissingFile() throws IOException {
        String csv = """
                name,type,dc:title,file:content
                present,File,Present,present.txt
                missing,File,Missing,missing.txt
                """;
        String importId = launchImport(createZip(Map.of("metadata.csv", csv, "present.txt", "Hello")));

        List<CSVImportLog> errors = getErrors(importId);
        assertEquals(1, errors.size());
        assertEquals(3, errors.get(0).getLine());
        assertEquals("The file 'missing.txt' does not exist", errors.get(0).getMessage());
        assertEquals(1, getImportedDocuments().size());
        assertBlob("present.txt", "Hello", (Blob) getDocument("present").getPropertyValue("file:content"));
    }

    @Test
    public void shouldReportZipWithoutMetadataCsvAtRoot() throws IOException {
        String csv = """
                name,type,dc:title
                doc,File,Doc
                """;
        String importId = launchImport(createZip(Map.of("export/metadata.csv", csv)));

        assertSingleError(importId, "The zip file must contain a 'metadata.csv' file at its root");
        assertTrue(getImportedDocuments().isEmpty());
    }

    @Test
    public void shouldReportInvalidZip() throws IOException {
        Blob blob = Blobs.createBlob("This is not a zip file", ZIP_MIMETYPE);
        blob.setFilename("invalid.zip");
        String importId = launchImport(blob);

        assertSingleError(importId, "'invalid.zip' is not a valid zip file");
        assertTrue(getImportedDocuments().isEmpty());
    }

    @Test
    public void shouldImportZipWithNonUtf8FileNames() throws IOException {
        String csv = """
                name,type,dc:title,file:content
                doc,File,Doc,docs/été.txt
                """;
        // cp850 is the fallback charset of the test configuration
        Blob zip = createZip(Map.of("metadata.csv", csv, "docs/été.txt", "Hello"), Charset.forName("cp850"));
        String importId = launchImport(zip);

        assertTrue(getErrors(importId).isEmpty());
        assertBlob("été.txt", "Hello", (Blob) getDocument("doc").getPropertyValue("file:content"));
    }

    @Test
    @WithFrameworkProperty(name = MAX_FILE_SIZE_PROP_NAME, value = "200")
    public void shouldReportTooLargeFile() throws IOException {
        String importId = launchImport(createZipWithLargeFile());

        assertLargeFileReported(importId);
    }

    @Test
    @WithFrameworkProperty(name = MAX_FILE_SIZE_PROP_NAME, value = "200")
    public void shouldReportTooLargeFileWithWrongDeclaredSize() throws IOException {
        Blob zip = createZipWithLargeFile();
        setDeclaredSize(zip, "large.txt", 10);
        String importId = launchImport(zip);

        assertLargeFileReported(importId);
    }

    @Test
    @WithFrameworkProperty(name = MAX_FILE_SIZE_PROP_NAME, value = "10")
    public void shouldReportTooLargeMetadataCsv() throws IOException {
        String importId = launchImport(createZip(Map.of("metadata.csv", "name,type,dc:title\ndoc,File,Doc\n")));

        assertSingleError(importId, "The file 'metadata.csv' is larger than the maximum size of 10 bytes");
        assertTrue(getImportedDocuments().isEmpty());
    }

    protected String launchImport(Blob blob) {
        String importId = csvImporter.launchImport(coreSession, testFolder.getPathAsString(), blob, OPTIONS);
        txFeature.nextTransaction();
        return importId;
    }

    protected Blob createZip(Map<String, String> entries) throws IOException {
        return createZip(entries, UTF_8);
    }

    protected Blob createZip(Map<String, String> entries, Charset charset) throws IOException {
        File file = Framework.createTempFile("csv-importer-extended-", ".zip");
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file), charset)) {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(UTF_8));
                zip.closeEntry();
            }
        }
        Blob blob = Blobs.createBlob(file, ZIP_MIMETYPE);
        blob.setFilename("import.zip");
        return blob;
    }

    protected Blob createZipWithLargeFile() throws IOException {
        String csv = """
                name,type,dc:title,file:content
                small,File,Small,small.txt
                large,File,Large,large.txt
                """;
        return createZip(Map.of("metadata.csv", csv, "small.txt", "Hello", "large.txt", "a".repeat(1000)));
    }

    // changes the size of an entry in the central directory of the zip file, the size returned by ZipEntry.getSize()
    protected static void setDeclaredSize(Blob zip, String entryName, int size) throws IOException {
        Path path = zip.getFile().toPath();
        byte[] bytes = Files.readAllBytes(path);
        byte[] name = entryName.getBytes(UTF_8);
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        // central directory file header: signature, uncompressed size at offset 24, file name at offset 46
        for (int i = 0; i + 46 + name.length <= bytes.length; i++) {
            if (buffer.getInt(i) == 0x02014b50
                    && Arrays.equals(bytes, i + 46, i + 46 + name.length, name, 0, name.length)) {
                buffer.putInt(i + 24, size);
            }
        }
        Files.write(path, bytes);
    }

    protected static String csvValue(String value) {
        return '"' + value.replace("\"", "\"\"") + '"';
    }

    protected List<CSVImportLog> getErrors(String importId) {
        return csvImporter.getImportLogs(importId, CSVImportLog.Status.ERROR);
    }

    protected void assertSingleError(String importId, String expectedMessage) {
        List<CSVImportLog> errors = getErrors(importId);
        assertEquals(1, errors.size());
        String message = errors.get(0).getMessage();
        assertTrue(message, message.contains(expectedMessage));
    }

    protected void assertLargeFileReported(String importId) throws IOException {
        List<CSVImportLog> errors = getErrors(importId);
        assertEquals(1, errors.size());
        assertEquals(3, errors.get(0).getLine());
        assertEquals("The file 'large.txt' is larger than the maximum size of 200 bytes", errors.get(0).getMessage());
        assertEquals(1, getImportedDocuments().size());
        assertBlob("small.txt", "Hello", (Blob) getDocument("small").getPropertyValue("file:content"));
    }

    protected DocumentModelList getImportedDocuments() {
        return coreSession.query(
                String.format("SELECT * FROM Document WHERE ecm:ancestorId = '%s'", testFolder.getId()));
    }

    protected DocumentModel getDocument(String relativePath) {
        return coreSession.getDocument(new PathRef(testFolder.getPathAsString() + "/" + relativePath));
    }

    protected static void assertBlob(String expectedFilename, String expectedContent, Blob blob) throws IOException {
        assertNotNull(blob);
        assertEquals(expectedFilename, blob.getFilename());
        assertEquals(expectedContent, blob.getString());
    }

}
