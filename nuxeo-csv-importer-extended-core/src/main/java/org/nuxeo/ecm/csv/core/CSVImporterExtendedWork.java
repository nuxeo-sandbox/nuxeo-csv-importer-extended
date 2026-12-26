/*
 * (C) Copyright 2021 Nuxeo (http://nuxeo.com/) and others.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Contributors:
 *     Michael Vachette
 */

package org.nuxeo.ecm.csv.core;

import java.io.BufferedReader;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Serializable;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.FilenameUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.nuxeo.ecm.core.api.Blob;
import org.nuxeo.ecm.core.api.Blobs;
import org.nuxeo.ecm.core.api.CloseableFile;
import org.nuxeo.ecm.core.schema.types.ComplexType;
import org.nuxeo.ecm.core.schema.types.CompositeType;
import org.nuxeo.ecm.core.schema.types.Field;
import org.nuxeo.ecm.core.schema.types.Type;
import org.nuxeo.ecm.core.utils.ZipFileReader;
import org.nuxeo.runtime.api.Framework;

/**
 * Imports a zip file holding a {@code metadata.csv} file and the files it references.
 * <p>
 * The import itself is run by {@link CSVImporterWork}, with all its checks and its report. This class only reads
 * {@code metadata.csv} and the files from the zip file, which stays open during the import.
 */
public class CSVImporterExtendedWork extends CSVImporterWork {

    /**
     * Maximum size in bytes of each file read from the zip file, {@code metadata.csv} included, once uncompressed.
     * Defaults to 500 MB, {@code -1} for no limit.
     *
     * @since 2025.0.0
     */
    public static final String MAX_FILE_SIZE_PROP_NAME = "nuxeo.csv.importer.extended.max.file.size";

    private static final long serialVersionUID = 1L;

    private static final Logger log = LogManager.getLogger(CSVImporterExtendedWork.class);

    private static final String METADATA_CSV = "metadata.csv";

    private static final long DEFAULT_MAX_FILE_SIZE = 500 * FileUtils.ONE_MB;

    private static final String FILE_TOO_LARGE = "The file '%s' is larger than the maximum size of %s";

    private static final String LABEL_FILE_TOO_LARGE = "label.csv.importer.extended.fileTooLarge";

    private final long maxFileSize;

    // opened and closed during work(), never serialized with the work
    private transient CloseableFile archiveFile;

    private transient ZipFile archive;

    public CSVImporterExtendedWork(String repositoryName, String parentPath, String username, Blob csvBlob,
            CSVImporterOptions options) {
        super(repositoryName, parentPath, username, csvBlob, options);
        maxFileSize = readMaxFileSize();
    }

    @Override
    public void work() {
        try {
            super.work();
        } finally {
            closeArchive();
        }
    }

    /**
     * Returns a reader on the {@code metadata.csv} file of the zip file. The caller reports any error in the import
     * logs.
     */
    @Override
    protected BufferedReader newReader(Blob blob) throws IOException {
        ZipFile zip = openArchive(blob);
        ZipEntry entry = zip.getEntry(METADATA_CSV);
        if (entry == null) {
            throw new IOException(String.format("The zip file must contain a '%s' file at its root", METADATA_CSV));
        }
        return super.newReader(Blobs.createBlob(openEntry(entry)));
    }

    @Override
    protected Blob createBlobFromFilePath(String fileRelativePath) throws IOException {
        ZipEntry entry = archive.getEntry(fileRelativePath);
        if (entry == null || entry.isDirectory()) {
            return null;
        }
        Blob blob = Blobs.createBlob(openEntry(entry));
        blob.setFilename(FilenameUtils.getName(fileRelativePath));
        return blob;
    }

    /**
     * Reads the value of any blob property from the zip file, whatever the name of its type. The standard importer
     * converts the other properties, and reads the blobs they contain with {@link #createBlobFromFilePath(String)}.
     */
    @Override
    protected Serializable convertValue(CompositeType compositeType, String fieldName, String headerValue,
            String stringValue, long lineNumber) {
        Field field = compositeType.hasField(fieldName) ? compositeType.getField(fieldName) : null;
        if (field == null || !isBlobType(field.getType())) {
            return super.convertValue(compositeType, fieldName, headerValue, stringValue, lineNumber);
        }
        try {
            Blob blob = createBlobFromFilePath(stringValue);
            if (blob == null) {
                logError(lineNumber, "The file '%s' does not exist", LABEL_CSV_IMPORTER_NOT_EXISTING_FILE,
                        stringValue);
            }
            return (Serializable) blob;
        } catch (FileTooLargeException e) {
            logError(lineNumber, FILE_TOO_LARGE, LABEL_FILE_TOO_LARGE, stringValue,
                    FileUtils.byteCountToDisplaySize(maxFileSize));
            return null;
        } catch (IOException e) {
            logError(lineNumber, "Unable to convert field '%s' with value '%s'",
                    LABEL_CSV_IMPORTER_CANNOT_CONVERT_FIELD_VALUE, headerValue, stringValue);
            log.debug(e, e);
            return null;
        }
    }

    // a blob type has the 6 fields of the "content" type, whatever its name
    private static boolean isBlobType(Type type) {
        return type instanceof ComplexType complexType && complexType.getFieldsCount() == 6
                && complexType.hasField("digest");
    }

    private ZipFile openArchive(Blob blob) throws IOException {
        if (archive == null) {
            archiveFile = blob.getCloseableFile();
            try {
                archive = ZipFileReader.newZipFile(archiveFile.getFile());
            } catch (IOException e) {
                closeArchive();
                throw new IOException(
                        String.format("'%s' is not a valid zip file: %s", blob.getFilename(), e.getMessage()), e);
            }
        }
        return archive;
    }

    private void closeArchive() {
        // closes the zip file, then its local copy (deleted when it is a temporary file)
        try (CloseableFile file = archiveFile; ZipFile zip = archive) {
            archive = null;
            archiveFile = null;
        } catch (IOException e) {
            log.warn("Unable to close the zip file of import: {}", id, e);
        }
    }

    // the size declared by the zip file can be wrong, so the bytes read are also counted
    private InputStream openEntry(ZipEntry entry) throws IOException {
        if (maxFileSize <= 0) {
            return archive.getInputStream(entry);
        }
        if (entry.getSize() > maxFileSize) {
            throw new FileTooLargeException(entry.getName(), maxFileSize);
        }
        return new SizeLimitedInputStream(archive.getInputStream(entry), entry.getName(), maxFileSize);
    }

    private static long readMaxFileSize() {
        String value = Framework.getProperty(MAX_FILE_SIZE_PROP_NAME, String.valueOf(DEFAULT_MAX_FILE_SIZE));
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            log.warn("Invalid value: '{}' for property: '{}', the default value is used: {}", value,
                    MAX_FILE_SIZE_PROP_NAME, DEFAULT_MAX_FILE_SIZE);
            return DEFAULT_MAX_FILE_SIZE;
        }
    }

    private static class FileTooLargeException extends IOException {

        private static final long serialVersionUID = 1L;

        FileTooLargeException(String name, long maxSize) {
            super(String.format(FILE_TOO_LARGE, name, FileUtils.byteCountToDisplaySize(maxSize)));
        }
    }

    // fails as soon as more than the maximum size is read
    private static class SizeLimitedInputStream extends FilterInputStream {

        private final String name;

        private final long maxSize;

        private long size;

        SizeLimitedInputStream(InputStream in, String name, long maxSize) {
            super(in);
            this.name = name;
            this.maxSize = maxSize;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b != -1) {
                addSize(1);
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int count = super.read(b, off, len);
            if (count > 0) {
                addSize(count);
            }
            return count;
        }

        private void addSize(int count) throws FileTooLargeException {
            size += count;
            if (size > maxSize) {
                throw new FileTooLargeException(name, maxSize);
            }
        }
    }

}
