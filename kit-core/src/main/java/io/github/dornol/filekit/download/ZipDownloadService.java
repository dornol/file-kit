package io.github.dornol.filekit.download;

import io.github.dornol.filekit.domain.DownloadResult;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.storage.FileStorageException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Streams several stored files to a client as one ZIP archive.
 *
 * <p>Use it in two steps, so that every check that can fail runs <em>before</em>
 * the response is committed:</p>
 *
 * <ol>
 *   <li>{@link #prepare} looks up every file's metadata, enforces the file count
 *       and total size limits, and assigns each file a unique, safe entry name.
 *       Missing files and exceeded limits throw here, while an ordinary error
 *       response (404, 413, ...) can still be sent.</li>
 *   <li>{@link #write} streams the files into the ZIP. Memory use is one copy
 *       buffer, independent of the file sizes.</li>
 * </ol>
 *
 * <p>Each file is read through {@link FileDownloadService}, so decryption,
 * checksum verification and the {@code onDownloaded}/{@code onDownloadFailed}
 * events work as for single downloads. Authorization stays with the
 * application: pass only keys the caller may read.</p>
 *
 * <p>Entry names are the files' names unless given with
 * {@link ZipEntryRequest}. Duplicates (compared case-insensitively) get a
 * {@code " (n)"} suffix. Names are stored as UTF-8 with the ZIP language
 * encoding flag set; files above 4 GiB and archives above 65,535 entries use
 * ZIP64 automatically.</p>
 *
 * <p>Instances are stateless and thread-safe.</p>
 *
 * @see ZipFailurePolicy
 * @since 0.2.4
 */
public class ZipDownloadService {

    private static final Logger log = LoggerFactory.getLogger(ZipDownloadService.class);

    private final FileDownloadService downloadService;

    /**
     * Creates a service that reads files through the given download service.
     *
     * @param downloadService opens each file's content
     * @throws NullPointerException if {@code downloadService} is null
     */
    public ZipDownloadService(FileDownloadService downloadService) {
        this.downloadService = Objects.requireNonNull(downloadService, "downloadService");
    }

    /**
     * Prepares a ZIP of the given files, each under its own name.
     *
     * @param fileKeys keys of the files, in the order they should appear
     * @param options  limits and settings
     * @return the checked plan
     * @throws IllegalArgumentException if {@code fileKeys} is empty
     * @throws FileStorageException {@link FileStorageException#ZIP_LIMIT_EXCEEDED} if a limit
     *         is exceeded, or the repository's exception (typically
     *         {@link FileStorageException#FILE_NOT_FOUND}) if a file does not exist
     */
    public ZipDownloadPlan prepare(Collection<String> fileKeys, ZipDownloadOptions options) {
        Objects.requireNonNull(fileKeys, "fileKeys");
        List<ZipEntryRequest> requests = new ArrayList<>(fileKeys.size());
        for (String key : fileKeys) {
            requests.add(ZipEntryRequest.of(key));
        }
        return prepareEntries(requests, options);
    }

    /**
     * Prepares a ZIP of the given files under the requested entry names.
     *
     * @param requests the files and their entry names, in the order they should appear
     * @param options  limits and settings
     * @return the checked plan
     * @throws IllegalArgumentException if {@code requests} is empty, or an entry
     *         name needs a directory that is already a file entry
     * @throws FileStorageException {@link FileStorageException#ZIP_LIMIT_EXCEEDED} if a limit
     *         is exceeded, or the repository's exception (typically
     *         {@link FileStorageException#FILE_NOT_FOUND}) if a file does not exist
     */
    public ZipDownloadPlan prepareEntries(Collection<ZipEntryRequest> requests, ZipDownloadOptions options) {
        Objects.requireNonNull(requests, "requests");
        Objects.requireNonNull(options, "options");
        if (requests.isEmpty()) {
            throw new IllegalArgumentException("A ZIP download needs at least one file");
        }
        // Checked before any lookup, so an oversized request costs no repository calls.
        if (requests.size() > options.maxFiles()) {
            throw new FileStorageException(FileStorageException.ZIP_LIMIT_EXCEEDED,
                    "ZIP download of " + requests.size() + " files exceeds the limit of "
                            + options.maxFiles() + " files");
        }

        ZipEntryNames.Registry names = new ZipEntryNames.Registry();
        if (options.failurePolicy() == ZipFailurePolicy.SKIP_UNAVAILABLE) {
            names.reserve(options.errorReportName());
        }
        List<ZipDownloadPlan.Entry> entries = new ArrayList<>(requests.size());
        long totalBytes = 0;
        for (ZipEntryRequest request : requests) {
            Objects.requireNonNull(request, "request");
            FileMetadata metadata = downloadService.lookup(request.fileKey());
            // Compared as "size > remaining" so that huge sizes cannot overflow the sum past the limit.
            if (metadata.size() > options.maxTotalBytes() - totalBytes) {
                throw new FileStorageException(FileStorageException.ZIP_LIMIT_EXCEEDED,
                        "ZIP download exceeds the limit of " + options.maxTotalBytes() + " bytes");
            }
            totalBytes += metadata.size();
            String requested = request.entryName() != null ? request.entryName() : metadata.name();
            entries.add(new ZipDownloadPlan.Entry(metadata, names.claim(requested)));
        }
        return new ZipDownloadPlan(entries, totalBytes, options);
    }

    /**
     * Writes the planned files to {@code out} as a ZIP archive.
     *
     * <p>{@code out} is flushed but not closed. If writing fails, the exception
     * propagates and the archive is left without its central directory (see
     * {@link ZipFailurePolicy}); do not write anything else to {@code out}
     * afterwards.</p>
     *
     * @param plan the plan from {@link #prepare} or {@link #prepareEntries}
     * @param out  where to write the ZIP, typically the response body
     * @return the number of files written and the files skipped
     * @throws IOException if writing to {@code out} or reading a file fails
     * @throws FileStorageException if a file cannot be opened (under
     *         {@link ZipFailurePolicy#ABORT}) or fails checksum verification
     */
    public ZipDownloadResult write(ZipDownloadPlan plan, OutputStream out) throws IOException {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(out, "out");
        ZipDownloadOptions options = plan.options();
        AbortableOutputStream target = new AbortableOutputStream(out);
        List<ZipDownloadResult.Skipped> skipped = new ArrayList<>();
        int written = 0;
        try (ZipOutputStream zip = new ZipOutputStream(target, StandardCharsets.UTF_8)) {
            zip.setLevel(options.compressionLevel());
            try {
                for (ZipDownloadPlan.Entry entry : plan.entries()) {
                    DownloadResult opened;
                    try {
                        opened = downloadService.open(entry.metadata());
                    } catch (FileStorageException e) {
                        if (options.failurePolicy() != ZipFailurePolicy.SKIP_UNAVAILABLE) {
                            throw e;
                        }
                        log.warn("Skipping file in ZIP download: key={}, entry={}, reason={}",
                                entry.metadata().key(), entry.entryName(), e.getMessageKey(), e);
                        skipped.add(new ZipDownloadResult.Skipped(entry.metadata().key(), entry.entryName(), e));
                        continue;
                    }
                    writeEntry(zip, entry, opened);
                    written++;
                }
                if (!skipped.isEmpty()) {
                    writeErrorReport(zip, options.errorReportName(), skipped);
                }
            } catch (IOException | RuntimeException e) {
                log.warn("ZIP download aborted after {} of {} files: {}",
                        written, plan.entries().size(), e.toString());
                // Closing the ZIP stream (end of this try-with-resources) would write the
                // central directory; aborting the target makes that fail instead, so a broken
                // archive never looks complete. The close failure is added as suppressed.
                target.abort();
                throw e;
            }
        }
        return new ZipDownloadResult(written, skipped);
    }

    private void writeEntry(ZipOutputStream zip, ZipDownloadPlan.Entry entry, DownloadResult opened)
            throws IOException {
        try (InputStream content = opened.content()) {
            zip.putNextEntry(new ZipEntry(entry.entryName()));
            content.transferTo(zip);
            zip.closeEntry();
        } catch (IOException | RuntimeException e) {
            downloadService.fireDownloadFailed(entry.metadata(), e);
            throw e;
        }
    }

    private static void writeErrorReport(ZipOutputStream zip, String name,
                                         List<ZipDownloadResult.Skipped> skipped) throws IOException {
        StringBuilder report = new StringBuilder(
                "The following files could not be included in this archive:\n\n");
        for (ZipDownloadResult.Skipped s : skipped) {
            // Only the message key: exception messages can reveal storage internals.
            report.append(s.entryName()).append('\t').append(s.cause().getMessageKey()).append('\n');
        }
        zip.putNextEntry(new ZipEntry(name));
        zip.write(report.toString().getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    /**
     * Passes writes through to the caller's stream until aborted, after which
     * every write fails, so closing the {@link ZipOutputStream} cannot append
     * a central directory to a broken archive. Never closes the caller's stream.
     */
    private static final class AbortableOutputStream extends FilterOutputStream {

        private boolean aborted;

        AbortableOutputStream(OutputStream out) {
            super(out);
        }

        void abort() {
            aborted = true;
        }

        @Override
        public void write(int b) throws IOException {
            checkNotAborted();
            out.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            checkNotAborted();
            out.write(b, off, len);
        }

        @Override
        public void flush() throws IOException {
            if (!aborted) {
                out.flush();
            }
        }

        @Override
        public void close() throws IOException {
            flush();
        }

        private void checkNotAborted() throws IOException {
            if (aborted) {
                throw new IOException("ZIP download aborted");
            }
        }
    }
}
