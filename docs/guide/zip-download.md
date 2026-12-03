# Multi-file ZIP download

Stream several stored files to a client as one ZIP archive with
`ZipDownloadService`. Auto-configured by the Spring Boot starter whenever
`FileDownloadService` is (a `FileMetadataRepository` and a `FileStorage` bean).

## When to use

- "Download selected" in a file list.
- Exporting all attachments of a record.

Authorization stays with the application: check that the caller may read
**every** key before passing the keys in.

## Spring MVC

```java
@PostMapping("/files/zip")
public ResponseEntity<StreamingResponseBody> zip(@RequestBody List<String> fileKeys) {
    // 1. Authorize every key (application responsibility)

    // 2. Prepare: may throw FILE_NOT_FOUND / ZIP_LIMIT_EXCEEDED -> ordinary 404 / 413
    ZipDownloadPlan plan = zipDownloadService.prepare(fileKeys, ZipDownloadOptions.defaults());

    // 3. Stream
    StreamingResponseBody body = out -> zipDownloadService.write(plan, out);
    return FileResponseBuilder.zip("files.zip").body(body);
}
```

`FileResponseBuilder.zip(filename)` sets `Content-Disposition: attachment`,
`Content-Type: application/zip` and `Accept-Ranges: none`. A streamed ZIP has
no known length and cannot serve byte ranges, so `range(...)` is ignored.

> `StreamingResponseBody` runs as an async request. Large archives can hit the
> async request timeout (`spring.mvc.async.request-timeout`); raise it for big
> downloads.

## Two steps: prepare, then write

| Step | Does | Fails with |
|---|---|---|
| `prepare(keys, options)` / `prepareEntries(requests, options)` | Looks up every file, enforces the limits, assigns unique, safe entry names | `FILE_NOT_FOUND` (from the repository), `ZIP_LIMIT_EXCEEDED`, `IllegalArgumentException` |
| `write(plan, out)` | Streams the files into the ZIP; memory is one copy buffer | see [Failures while streaming](#failures-while-streaming) |

Everything that can be checked up front runs in `prepare`, while an ordinary
error response can still be sent. Once `write` starts, the response is
committed (status 200).

## Options

```java
ZipDownloadOptions options = ZipDownloadOptions.defaults()
        .withMaxFiles(200)                                  // default 1000
        .withMaxTotalBytes(2L * 1024 * 1024 * 1024)        // default 4 GiB (sum of metadata sizes)
        .withCompressionLevel(0)                            // -1 (JDK default) .. 9
        .withFailurePolicy(ZipFailurePolicy.SKIP_UNAVAILABLE)
        .withErrorReportName("_errors.txt");                // default
```

- The file count is checked before any repository lookup, so an oversized
  request costs nothing.
- Photos, videos and archives are already compressed: level `0` saves CPU
  without making the ZIP noticeably larger.
- ZIP64 is used automatically for files over 4 GiB or more than 65,535 entries.

## Entry names

- By default each file is stored under its own name (`FileMetadata.name()`).
- Choose names, including directories, with `ZipEntryRequest`:

```java
zipDownloadService.prepareEntries(List.of(
        ZipEntryRequest.of(key1, "photos/2024/trip.jpg"),
        ZipEntryRequest.of(key2)), options);
```

- Duplicate names get a ` (n)` suffix before the extension
  (`photo.jpg`, `photo (1).jpg`, ...), compared case-insensitively because
  Windows and macOS file systems are case-insensitive. The same key may be
  requested twice.
- Custom names must be relative paths of safe segments: no leading `/`, no
  `.`/`..` or empty segments, no backslashes or control characters, so that
  extracting the ZIP cannot write outside the target directory (zip-slip).
- A name that needs a directory which is already a file entry (`photos` and
  `photos/a.jpg`) is rejected.
- Names are stored as UTF-8 with the language encoding flag set.

## Failures while streaming

| When | Example | `ABORT` (default) | `SKIP_UNAVAILABLE` |
|---|---|---|---|
| Before a file's first byte | storage object missing, storage unreachable, decryption fails (`FileStorageException`) | abort | file left out, listed in the error report |
| In the middle of a file | read error, checksum mismatch at the end of the file | abort | abort |
| Writing to the client | client disconnected | abort | abort |

**Abort** means the exception propagates out of `write` and the archive is left
**without its central directory**: it never opens as a complete ZIP with files
silently missing. On Tomcat, the server then closes the connection without the
final chunk, so the browser reports a failed download (verified with Spring
Boot 4 / Tomcat). Even if a client kept the partial file, it cannot be opened.

A failure in the middle of a file always aborts, whatever the policy: part of
that file is already in the ZIP and cannot be taken back.

With `SKIP_UNAVAILABLE`, skipped files are listed in a text entry at the end
of the ZIP (`_errors.txt` by default; the name is reserved so no file takes
it). It contains each entry name and the error's message key, never the
exception message, which can reveal storage internals:

```
The following files could not be included in this archive:

b.txt	file-kit.storage.download-failed
```

`write` returns a `ZipDownloadResult` with `writtenCount()` and `skipped()`
(file key, entry name, cause) for logging or auditing.

## Events and metrics

- `onDownloaded` fires for every file written, as for single downloads.
- `onDownloadFailed(metadata, cause)` fires for every file that fails, whether
  it was skipped or aborted the ZIP. `FileDownloadService.download` fires it
  too when it cannot open a file's content.
- `FileKitMetrics` counts failures as `file.kit.download.failures`, tagged with
  `storageType` and `reason` (the message key, `io` or `other`).

## Without Spring

```java
FileDownloadService downloads = FileDownloadService.builder(repository, resolver).build();
ZipDownloadService zips = new ZipDownloadService(downloads);

ZipDownloadPlan plan = zips.prepare(keys, ZipDownloadOptions.defaults());
try (OutputStream out = Files.newOutputStream(Path.of("export.zip"))) {
    zips.write(plan, out);   // flushes, does not close out
}
```

## Related

- [download.md](download.md) — single-file downloads and `FileResponseBuilder`.
- [lifecycle-events.md](lifecycle-events.md) — `onDownloadFailed`.
- [validation-and-errors.md](validation-and-errors.md) — `ZIP_LIMIT_EXCEEDED` message key.
