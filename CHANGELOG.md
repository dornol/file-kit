# Changelog

All notable changes to this project are documented in this file.

## [Unreleased]

## [0.2.4] - 2026-12-03

### Security
- Media type validation could be bypassed by renaming a file. When content
  matched no signature, `DefaultMediaTypeDetector` fell back to the filename,
  so an executable named `evil.png` (or `evil.pdf`, `evil.jpg`) was detected
  as `image/png` and passed `@ValidFile`/`@ValidMultipartFile` allow-lists and
  the extension check. With content supplied, the filename is no longer
  trusted for formats that carry a signature (PNG, JPEG, GIF, BMP, WebP, PDF,
  ZIP, OGG, Zstandard, MP4/HEIC/AVIF family): such content is reported as
  `application/octet-stream`. `TikaMediaTypeDetector` had the same gap for
  unrecognized content (e.g. random bytes named `x.png`) and now applies the
  same rule using Tika's magic registry. Signature-less text formats (txt, csv,
  html, ...) still fall back to the name. Files of signature formats that do
  not start with their signature (e.g. a PDF with leading junk) are now
  rejected by the default detector; use Tika for those.
- The same bypass remained for formats the default detector had no signature
  for: a Windows executable named `report.txt`, `data.csv`, `x.docx` or
  `x.doc` was detected by its name and passed allow-lists of those types.
  `DefaultMediaTypeDetector` now reports executables by content (Windows PE
  `application/x-msdownload`, ELF `application/x-executable`, Mach-O
  `application/x-mach-o-executable`, as Tika does), rejects binary content
  (NUL bytes without a UTF-16/32 byte order mark) named as a text format, and
  requires a ZIP signature for OOXML/OpenDocument/JAR names and an OLE2 header
  for doc/xls/ppt names; otherwise the result is `application/octet-stream`.

### Changed
- Javadoc: every public and protected API member is documented, and
  doclint warnings now fail `./gradlew javadoc` (run in CI). The publishing
  plugin (vanniktech 0.37.0) no longer disables doclint, as 0.34.0 did.
- Tika (optional, `compileOnly`) is compiled and tested against 4.2.0;
  Tika 3.x keeps working and is covered by a CI step
  (`-PtikaTestVersion=3.3.2`).
- `BucketNameValidator` (used by `FileLocation` and `FileUploadCommand`)
  rejects bucket names made only of dots (`.`, `..`, `...`). They matched the
  character pattern but are path segments, so a filesystem-backed storage
  could resolve outside its bucket; `LocalFileStorage` already blocked this,
  custom storages may not have.
- `FilePartSource` streams `FilePart.content()` itself instead of calling
  `FilePart.transferTo(Path)`. Custom `FilePart` implementations or mocks must
  provide `content()`.
- **Checksum deduplication is now opt-in and disabled by default.** Each
  upload gets its own key, metadata and stored object, so deleting one upload
  no longer deletes the file for everyone who uploaded the same content, and
  an upload no longer returns another uploader's filename and bucket. Enable
  the previous behaviour with `FileUploadService.Builder#deduplication(true)`
  or `file-kit.deduplication-enabled: true`. Do not keep a unique constraint on
  the checksum column with deduplication disabled: identical uploads would be
  rejected. The example's `checksum` column is no longer unique (fixing its
  copy/move) and uses `findFirstByChecksum`.
- `FilenameValidator` no longer rejects consecutive dots inside a name
  (`report..final.pdf`, `wait....png`): without a separator they cannot form a
  traversal. Names made only of dots and spaces (`.`, `..`, `...`, `".. "`)
  are still rejected, as are `/`, `\` and control characters. Applies to
  upload, rename, `FileMetadata` and the annotation validators.
- `DefaultMediaTypeDetector` distinguishes ISO base media files by their
  `ftyp` brand instead of reporting all of them as `video/mp4`: HEIC/HEIF →
  `image/heic`/`image/heif` (sequences: `-sequence`), AVIF → `image/avif`,
  M4A/M4B/M4P → `audio/mp4`, M4V → `video/x-m4v`, QuickTime → `video/quicktime`,
  3GPP → `video/3gpp`/`video/3gpp2`. Allow-lists that accepted these files as
  `video/mp4` must list the specific type.
- `FileKitAutoConfiguration` `@Bean` methods that now read `FileKitProperties`
  (`imageResizer`, `imageCropper`, `imageRotator`, `imageWatermarker`,
  `exifStripper`, `imageFormatConverter`, `springDownloadService`,
  `fileTransferService`) take it as an extra parameter. Bean names and types
  are unchanged; only code that calls these factory methods directly needs
  updating.
- `ChecksumVerifyingInputStream.skip(long)` declares `IOException`, like
  `InputStream.skip`. Callers using the concrete type outside an
  `IOException`-handling context must now handle it.

### Added
- `PdfThumbnailGenerator` SPI and `PdfBoxThumbnailGenerator` render a PDF
  page (the first by default) as a thumbnail whose longer side is
  `ThumbnailOption.maxDimension()`, as PNG unless another format is given.
  The page is rendered directly at that size with subsampled images, and the
  size is checked against the image pixel limit first. The Spring starter
  registers it when PDFBox is on the classpath, limited by
  `file-kit.image-max-pixels`.
- `ImagePlaceholderGenerator` SPI and `ImageIOPlaceholderGenerator` compute an
  image's placeholder for loading states: its dominant color (`#rrggbb`) and
  its [BlurHash](https://blurha.sh) (1-9 components per axis, 4x3 by default),
  plus the source dimensions. Both come from a 64 px sample; the encoder
  matches the BlurHash reference output. The Spring starter registers it,
  limited by `file-kit.image-max-pixels`.
- `ZipDownloadService` streams several stored files as one ZIP. `prepare`
  looks up every file, enforces `ZipDownloadOptions` limits (1000 files and
  4 GiB by default; new `ZIP_LIMIT_EXCEEDED` key) and assigns unique, safe
  entry names before the response is committed; `write` streams them through
  `FileDownloadService` (decryption, checksum verification, events). Under the
  default `ZipFailurePolicy.ABORT` any failure leaves the archive without its
  central directory, so it never opens with files silently missing;
  `SKIP_UNAVAILABLE` leaves out files that cannot be opened and lists them in
  an error report entry. `FileResponseBuilder.zip(filename)` builds the
  response headers. The starter registers the service.
- `FileEventListener.onDownloadFailed` fires when a file's content cannot be
  opened for download, and for each failed file in a ZIP download.
  `FileKitMetrics` counts it as `file.kit.download.failures`.
- `file-kit.temp-directory` property, applied to upload, download, copy/move,
  `SpringDownloadService` and WebFlux uploads; startup fails if the directory
  is missing or not writable. `SpringDownloadService.Builder#tempDirectory` and
  a `ReactiveFileUploadService` constructor taking a temp directory.
- `FilePartSource.from(FilePart, long, Path)` to choose the temp directory.
- `FileUploadService.Builder#deduplication(boolean)` and the
  `file-kit.deduplication-enabled` property (both default `false`).
- Decompression-bomb protection for image operations: every `ImageIO*`
  operation (and watermark overlays) reads width × height from the header and
  rejects images above a pixel limit with the new
  `FileStorageException.IMAGE_TOO_LARGE` (`file-kit.image.too-large`) before
  decoding. Default `ImageIOLimits.DEFAULT_MAX_PIXELS` (100 MP); configurable
  per operation via new constructors or `file-kit.image-max-pixels`.
- HTTP conditional requests in `FileResponseBuilder`: `eTag`, `lastModified`,
  `ifNoneMatch`, `ifModifiedSince`, `ifRange`, `requestHeaders(HttpHeaders)`
  (reads `Range` and the conditional headers at once) and `isNotModified()`.
  A matching `If-None-Match`/`If-Modified-Since` gets `304 Not Modified`
  (the passed body is closed); a `Range` whose `If-Range` no longer matches
  gets the full `200` response instead of a part of other content. The
  `download(FileMetadata)`/`inline(FileMetadata)` factories now send a strong
  `ETag` from the checksum on `200`/`206`/`304` responses (`eTag(null)`
  removes it).
- Storage-side copy: optional `FileStorage.copy(FileMetadata, String, String)`
  and `FileStorage.storedSize(FileMetadata)` default methods (return `null` /
  `-1`, so existing implementations are unaffected). `FileTransferService`
  copy/move within the same storage instance lets the backend copy the object
  itself and streams through a temp file only when it declines; with a
  `QuotaChecker`, the quota is checked with `storedSize` first.
  `LocalFileStorage` and `InMemoryFileStorage` implement both; the example's
  `S3FileStorage` uses `CopyObject` (up to 5 GiB) and `HeadObject`.
- Orphan cleanup: `OrphanScanner` (new package `io.github.dornol.filekit.orphan`)
  finds stored objects that no metadata refers to, skipping objects younger
  than a grace period (default 24h), and never deletes on its own:
  `scan` streams orphans with counts (`OrphanScanSummary`), `findOrphans`
  returns up to a limit, and `deleteIfOrphan` re-checks before deleting.
  An object is referenced when metadata with the key read from its object key
  points at exactly its location; `Builder#keyExtractor` handles custom key
  layouts. Registered as a bean by the starter, with
  `file-kit.orphan-grace-period`.
- `FileStorage` default methods `listObjects(String)` (new `StoredObject`
  record; throws `UnsupportedOperationException` by default), and
  `loadObject(FileLocation)` / `deleteObject(FileLocation)` for objects without
  metadata (the defaults call `load`/`delete` with location-only placeholder
  metadata). `LocalFileStorage` (symbolic links not followed; leftover
  `.upload-*.tmp` files listed) and `InMemoryFileStorage` (new constructor
  taking a `Clock`) implement listing; the example's `S3FileStorage` uses the
  `ListObjectsV2` paginator. New error key `FileStorageException.LIST_FAILED`
  (`file-kit.storage.list-failed`).
- Example: the opt-in orphan cleanup job (`ORPHAN_CLEANUP_ENABLED`) now uses
  `OrphanScanner` for every registered storage that can list objects (S3
  included) and the buckets in `ORPHAN_CLEANUP_BUCKETS`; it replaces the
  local-only `LocalOrphanCleanupService`.

### Fixed
- With deduplication enabled, if saving the metadata failed and the follow-up
  lookup for a concurrent duplicate failed too (e.g. the database was down),
  the stored object was left behind, `onUploadFailed` was not fired and the
  lookup error replaced the save error. The save error is now thrown, with the
  lookup error suppressed, after the usual cleanup.
- `docs/guide/standalone.md` called a nonexistent
  `FileValidationHelper.isValidMediaType`; it now shows
  `validateMediaTypeAndExtension`.
- `FileResponseBuilder` no longer streams the whole file in a `416 Range Not
  Satisfiable` response; the body is dropped and an `InputStreamResource` /
  `AutoCloseable` body is closed. The range resource now reports its own
  `contentLength()` and closes the underlying stream if seeking fails.
- Range responses no longer fail with `UnsupportedOperationException` when
  download checksum verification is enabled: `ChecksumVerifyingInputStream.skip`
  now reads (and hashes) the skipped bytes instead of throwing.
- `FileTransferService` deletes the object already written to the target
  storage when saving the copied metadata fails (for example because of a
  unique checksum constraint), instead of leaving an orphan.
- `ImageIOResizer` FIT mode no longer fails with a zero-pixel side for extreme
  aspect ratios; each side is clamped to at least 1px.
- Example `/files/{fileKey}/stream` no longer skips the range start twice.
- `FileKitMetrics` is now auto-registered with the actuator-provided
  `MeterRegistry`: `FileKitAutoConfiguration` is ordered after Spring Boot's
  meter-registry auto-configuration (Boot 3 and Boot 4). Previously it was
  silently skipped unless the application defined its own `MeterRegistry`.
- `SignedUrlSigner.verify` no longer throws `DateTimeException` for `exp`
  values outside `Instant`'s range (e.g. `Long.MAX_VALUE` from a tampered
  query string); such values now end in the usual signed-URL exceptions.
- Image decoding failures from readers that throw unchecked exceptions on
  malformed input are now wrapped in `IMAGE_PROCESSING_FAILED`.
- `DefaultMediaTypeDetector` no longer reports text that starts with "BM" as
  `image/bmp`; BMP now also requires zero reserved fields and a known DIB
  header size.
- Resize, rotate and watermark keep the colors and transparency of palette
  (indexed-color) images instead of re-quantizing them to Java's default
  256-color palette.
- `ImageIOCropper` rejects regions whose `x + width` / `y + height` overflow
  `int` with `IllegalArgumentException` instead of an unwrapped
  `RasterFormatException`.
- `ZipArchiveMetadataExtractor` wraps the `IllegalArgumentException` thrown
  for malformed entry names (e.g. invalid UTF-8) in `ARCHIVE_PROCESSING_FAILED`.
- Copy/move quota checks use the stored object size, as upload does, instead
  of the plaintext size from metadata (encrypted objects are larger).
- `LocalFileStorage` reports path-traversal rejections on load, delete and
  `resolveUri` with `DOWNLOAD_FAILED` / `DELETE_FAILED` instead of
  `UPLOAD_FAILED`.
- `InMemoryFileStorage` keeps the cause of upload read failures and reports a
  missing object as `FILE_NOT_FOUND` (was `DOWNLOAD_FAILED`), like
  `LocalFileStorage`.
- `Content-Disposition` `filename*` percent-encodes `*`, which RFC 5987 does
  not allow unencoded.
- `ImageDimensionValidator` returns `IMAGE_NOT_READABLE` for malformed
  headers on which ImageIO readers throw unchecked exceptions (found by
  fuzzing: `NegativeArraySizeException` for BMP, `IndexOutOfBoundsException`
  for GIF) instead of letting them escape validation.
- Array/collection validators (`FileSource[]`, `Collection<FileSource>`,
  `MultipartFile[]`, `Collection<MultipartFile>`) report a `null` element as
  `FILE_EMPTY` instead of throwing `NullPointerException`.
- `TikaMediaTypeDetector` works with Tika 4: Tika 4 no longer resets a
  plain `InputStream` after detection, so the second detection pass saw an
  empty stream and every signature format (PNG, JPEG, PDF, ...) was reported
  as `application/octet-stream`, failing validation. The stream is now
  wrapped in a `TikaInputStream` (without closing the caller's stream).
- `MediaTypeValidator` compares the detected type with the allow-list
  case-insensitively, as it already did for the extension check.
- Example: the S3 presigner now uses path-style access like the client
  (presigned URLs for MinIO pointed at `bucket.localhost`); a missing S3
  object is `FILE_NOT_FOUND` (404) instead of `DOWNLOAD_FAILED` (500); the
  local storage directory is configurable (`app.local-storage.base-dir`,
  required in the prod profile) instead of always under the OS temp dir.
- Example: `TikaFileFormatExtractor` falls back to `bin` for detected types
  without a registered extension; legacy OLE2 files (`.doc`, `.xls`) failed
  upload with an `IllegalArgumentException` (500).
- Example: corrupt image/PDF/archive uploads and detected viruses map to
  422 instead of 500, scanner failures to 503, unsatisfiable ranges to 416.
- `ClamAvVirusScanner` no longer blocks forever when clamd stops reading:
  the read timeout now also bounds each blocked socket write, after which the
  scan returns `ERROR` ("write timed out").
- WebFlux `FilePartSource.from(filePart, maxSize)` counts bytes while
  streaming and stops as soon as the limit is crossed, instead of writing the
  whole part to disk first; a declared part `Content-Length` above the limit
  is rejected without reading. The temp file is now also deleted when the
  subscription is cancelled (client disconnect), including mid-creation.

### Build
- Starter tests now align the Spring Framework runtime to the Spring Boot BOM,
  fixing a mixed spring-web 6.x / spring-core 7.x test classpath. The main
  compile baseline for spring-web/webflux is unchanged.
- CI now runs the starter tests on Spring Boot 3.5 as well
  (`-PbootTestVersion=3.5.16`); auto-configuration tests verify the Boot 4-only
  storage health indicator is skipped on Boot 3.
- `./gradlew japicmp` checks kit-core and the starter for binary and source
  incompatibilities against the last release (0.2.3 on Maven Central), and CI
  runs it. Intended breaks are listed in `build.gradle.kts`
  (`japicmpAccepted`); auto-configuration classes are excluded, as their
  `@Bean` methods are not API.

## [0.2.3] - 2026-08-13

### Added
- Streaming `ClamAvVirusScanner` implementation with bounded I/O, timeouts,
  and fail-closed error handling.
- Production-oriented example profile with environment-driven database,
  object storage, upload limits, encryption, and ClamAV settings.
- Opt-in local orphan cleanup example and production operations guidance.

### Fixed
- Spring Boot auto-configuration no longer loads the reactive upload adapter
  in MVC-only applications.
- Multipart validators now receive the configured global upload-size limit
  when instantiated by Bean Validation.
- Example error responses no longer expose internal exception messages.

## [0.2.2] - 2026-08-12

Patch release focused on storage safety, Spring Boot integration, and
operational visibility. No breaking API changes.

### Added
- Optional `StorageHealthCheck` SPI for active storage availability probes.
- Spring Boot 4 Actuator health integration for registered `FileStorage` beans.

### Fixed
- Hardened filename, archive, URL, domain, and storage input validation.
- Added concurrent duplicate-upload protection.
- Improved Spring upload and byte-range handling.
- Hardened the example S3 storage configuration and health probe.

### Documentation
- Documented storage health checks and the safety boundary for orphan cleanup.

## [0.2.1] - 2026-06-22

Patch release focused on hardening upload, local storage, and range-request
edge cases. No breaking API changes.

### Fixed
- `FileUploadService` now enforces `maxUploadSize` while reading the actual
  upload stream, preventing under-reported `FileSource.getSize()` values from
  bypassing the size limit.
- `LocalFileStorage.upload` now validates the real parent path before writing,
  preventing symlinked bucket/object directories from escaping `baseDir`.
- `ByteRange.parse` now consistently reports malformed ranges such as
  `bytes=500` and `bytes=5-3` as
  `FileStorageException(RANGE_NOT_SATISFIABLE)`.

### Documentation
- Added maintenance review notes for the hardening follow-up.
- Clarified streaming SPI memory expectations for custom
  `ChecksumCalculator`, `VirusScanner`, `PdfMetadataExtractor`, and
  `ArchiveMetadataExtractor` implementations.

## [0.2.0] - 2026-04-19

Fifteen-cycle PDCA sweep that addresses every outstanding item from the
internal library review, introduces async and reactive-friendly APIs,
and extends the image-processing surface. No breaking changes —
everything is either additive or preserves prior call-site semantics
via default-method / null-fallback overloads.

### Added
- Streaming checksum verification on download (`ChecksumVerifyingInputStream`)
- New SPI: `ChecksumComputation` (incremental checksum state)
- `ChecksumCalculator.newComputation()` default method with buffering fallback (backward compatible)
- `Sha256ChecksumCalculator` override uses `MessageDigest` directly (true streaming, no buffering)
- `MagicByteBuffer`: captures the first N bytes of an upload stream for format detection
- `FileUploadService.Builder.formatHeaderBufferSize(int)`: configurable header buffer
  (default 16 KiB, minimum 1 KiB)
- `TempFileBuffer` (Closeable): scratchpad temp-file lifecycle helper. Pair with
  try-with-resources for automatic best-effort cleanup. Used internally by
  `FileUploadService` and `FileTransferService`; available in `io/` for any
  caller that needs the same pattern.
- `FileEventListener.onUploadFailed(metadata, cause)` default method: fires
  when an upload fails after the content was written to storage. By the time
  it fires, file-kit has already attempted to delete the file. Covers both
  callback failure and metadata-save failure paths. Subscribe to this event
  for external bookkeeping (quota counter decrement, audit log, failure metric)
  instead of catching `FileStorageException#CALLBACK_FAILED` manually.
- `FileEventPublisher.fireUploadFailed(metadata, cause)` public method.
- `TempFileBuffer.release()`: transfers ownership of the underlying file to the
  caller, making subsequent `close()` a no-op. Enables try-with-resources for
  patterns where the temp file must outlive the block (e.g. wrapping into a
  `DeleteOnCloseInputStream`). Used internally by `DecryptionHelper`.
- New package `io.github.dornol.filekit.async` with `AsyncFileUploadService`
  and `AsyncFileDownloadService` — `CompletableFuture`-returning wrappers
  around the sync services. Executor is injectable via the builder (default
  `ForkJoinPool.commonPool()`); JDK 21+ users should prefer
  `Executors.newVirtualThreadPerTaskExecutor()` for blocking file I/O. No new
  runtime dependencies. Checked `IOException`s surface as the cause of
  `CompletionException`.
- `AsyncFileTransferService`, `AsyncFileDeleteService`, `AsyncFileRenameService`:
  async wrappers covering the remaining sync services. `deleteAsync` returns
  `CompletableFuture<Void>`; all others mirror their sync signatures. No
  checked exceptions to wrap (all three sync services only throw unchecked
  `FileStorageException`), so exception propagation is direct via
  `CompletionException.getCause()`.
- `MediaTypeValidator`, `ImageDimensionValidator`: public final classes extracted
  from `FileValidationHelper` so callers can depend on just the validator they
  need. `FileValidationHelper` is retained as a facade delegating to these
  two validators — its public API is unchanged. Heavy logic moves out of the
  ~281-line helper into focused ~60–90 line classes with their own unit tests.
- `BatchUploadResult.failureReasons()`, `BatchTransferResult.failureReasons()`,
  `BatchDeleteResult.failureReasons()`: aggregate per-file failure messages
  into an immutable `Map<String, Integer>` of reason → count. Complements the
  existing per-file `failed` map for cases where many files fail for the same
  underlying reason (e.g. storage outage) and the per-file view becomes noise.
- `ChecksumAlgorithm` enum (MD5, SHA-1, SHA-256, SHA-384, SHA-512) and
  `MessageDigestChecksumCalculator(ChecksumAlgorithm)` — generic
  `MessageDigest`-backed calculator. `Sha256ChecksumCalculator` is retained
  as a no-arg convenience subclass that calls `super(ChecksumAlgorithm.SHA_256)`;
  existing call sites are unchanged. Users who need other algorithms can now
  write `new MessageDigestChecksumCalculator(ChecksumAlgorithm.MD5)` instead
  of reimplementing the `ChecksumCalculator` SPI.
- `AsyncFileTransferService.copyAllParallelAsync` /
  `moveAllParallelAsync` and `AsyncFileDeleteService.deleteAllParallelAsync`
  — parallel batch methods that submit each item as an independent task on
  the configured executor. Sibling to the sequential `xxxAllAsync` methods
  which remain unchanged. Individual failures land in the result's `failed`
  map without failing the overall future; failure messages unwrap
  `CompletionException` to match the sync-batch format. Result order is
  not guaranteed to match input order (documented). Upload is intentionally
  excluded because parallel execution amplifies the existing dedup
  TOCTOU (`findByChecksum` → `save`) — addressing it requires
  per-checksum coordination that is out of this cycle's scope.
- `DefaultMediaTypeDetector` now runs a magic-byte sniff as its first
  detection pass, before the JDK `URLConnection` probes. Covers PDF,
  ZIP (incl. JAR / DOCX / XLSX / PPTX / APK), PNG, JPEG, GIF, BMP,
  WebP, MP4, OGG, and Zstandard — formats the JDK detector returned
  `application/octet-stream` for. No new runtime dependencies.
  Observable change: inputs that previously fell through to
  `application/octet-stream` now return their actual MIME type;
  validators with allow-lists may need to include the newly-detected
  types.
- Configurable temp directory via `tempDirectory(Path)` on
  `FileUploadService.Builder`, `FileTransferService.Builder`, and
  `FileDownloadService.Builder`. `null` (default) uses the system temp
  directory — existing behavior unchanged. `TempFileBuffer.create(Path, String)`
  overload exposed for any caller that needs the same capability.
  `DecryptionHelper.decryptToStream(..., Path)` three-arg overload added
  so the decryption temp file honors the download service's configured
  directory. Enables per-test isolation via JUnit `@TempDir` and
  production deployments with dedicated temp partitions (SSD/tmpfs,
  Docker volumes, disk-quota-controlled mounts).
- `ImageRotator` / `ImageCropper` SPIs with `ImageIORotator` / `ImageIOCropper`
  default implementations. Rotation supports 90° / 180° / 270° via
  `RotateAngle` enum; cropping takes a pixel-coordinate region via
  `CropOption` with up-front boundary validation (out-of-range →
  `IllegalArgumentException`). Option/Result records mirror the existing
  resize / watermark shape. Reuses `ImageIOUtils` for read / write /
  output-format resolution so JPEG RGB conversion and quality handling
  stay consistent across image operations.
- `SignedUrlSigner` (new `io.github.dornol.filekit.url` package) — HMAC-SHA256
  helper for generating and verifying time-limited download URLs against
  local-storage file servers. Produces `"exp=...&sig=..."` query fragments;
  verification uses constant-time comparison
  (`MessageDigest.isEqual`). Secret key must be at least 16 bytes.
  Accompanying exceptions: `SignedUrlException` (base),
  `SignedUrlExpiredException`, `SignedUrlInvalidSignatureException`.
  The helper deliberately does not build full URLs or authorize users —
  authorization remains an application concern; a valid signature only
  proves the URL originated from the app.

### Changed (upload pipeline I/O reduction)
- `FileUploadService.doUpload()`: consolidated ingest pass. Source is now teed into
  tempFile + `ChecksumComputation` + `MagicByteBuffer` in a single read, eliminating
  two separate tempFile re-reads (checksum pass, format-detection pass).
  tempFile is now read twice (virus scan + encrypt), down from four times.
- **Pipeline order**: virus scan now runs before dedup check. Duplicate-file detection
  happens after virus scan but before format extraction / encryption / upload, so
  dedup hits still skip format/encrypt/upload as before.
- **Format detection**: `FileFormatExtractor.extract()` is now invoked with an
  `InputStream` backed by the header buffer (up to 16 KiB by default) instead of
  the full tempFile. Detectors relying on bytes beyond the buffer must increase
  `formatHeaderBufferSize` via the builder.
- **Infected files**: checksum is now computed during ingest regardless of virus
  status (consequence of the tee pattern). Previous behavior skipped checksum on
  infected files; the savings from eliminating tempFile re-reads on clean files
  (the common path) outweigh the marginal cost on infected files.
- `FileUploadService.doUpload` / `FileTransferService.doCopy`: temp-file cleanup
  moved from manual `finally` blocks to `try-with-resources` via
  `TempFileBuffer`. Upload's encrypted-temp remains lazy (not created on
  dedup-hit) via a nested try-with-resources block. `IOException` raised by
  `Files.deleteIfExists` is now logged at WARN and swallowed uniformly across
  both services (previously the Upload path could propagate it).
- **Upload failure cleanup**: `FileUploadService.doUpload()` now deletes the
  uploaded file from storage when `FileMetadataRepository.save` fails (previously
  a save failure left an orphan in storage). The original save exception is
  re-thrown unchanged; any cleanup failure is recorded via `addSuppressed`.
- **Callback failure cleanup**: `executeCallback` similarly records any
  `storage.delete` failure via `addSuppressed` on the wrapped
  `FileStorageException(CALLBACK_FAILED)` (previously the delete failure was
  unobservable).
- **Failure observability**: `onUploadFailed` fires after storage cleanup for
  both callback and save failures — the metadata delivered to the listener is
  the in-memory instance (not persisted). Listeners must not re-delete from
  storage.
- `DecryptionHelper.decryptToStream`: manual null-check + finally-block
  cleanup replaced with `TempFileBuffer` + `release()` in a try-with-resources.
  Behavior is unchanged: on success the temp file is owned by the returned
  `DeleteOnCloseInputStream`; on failure the temp file is deleted best-effort
  and `FileStorageException(DECRYPTION_FAILED)` is thrown.

### Changed
- `FileDownloadService.download()`: when a `ChecksumCalculator` is configured, the returned
  `InputStream` now verifies the checksum on-the-fly as it is read. Memory footprint is
  O(buffer) regardless of file size (previously O(file) via `readAllBytes()`).
- **Behavioral**: `CHECKSUM_MISMATCH` is now thrown from the `read()` call that reaches EOF,
  not from `download()` itself. Callers must consume the stream to completion to receive
  the mismatch exception. Closing the stream before EOF skips verification (WARN logged).
- **Event semantics**: `FileEventListener.onDownloaded` now fires when the download stream
  is returned to the caller, not after the checksum has been fully verified. A subsequent
  `CHECKSUM_MISMATCH` during stream consumption will therefore be preceded by a successful
  `onDownloaded` event. Consumers that treat this event as "integrity-verified" must
  either (a) verify via `Sha256ChecksumCalculator#checksum(InputStream)` themselves after
  consumption, or (b) wait for stream close without exception as the integrity signal.

### Migration notes
- Custom `ChecksumCalculator` implementations continue to work via the default buffering
  fallback, but the fallback buffers the entire input in memory — override
  `newComputation()` with a streaming implementation (e.g. wrap `MessageDigest`) to avoid
  OOM on large files. A WARN is logged once per JVM when the fallback is first used.
- Consumers that relied on `download()` throwing `CHECKSUM_MISMATCH` synchronously must
  move their `try/catch` around the stream consumption (`readAllBytes`, `transferTo`, etc).

## [0.1.10] - 2025-07-12

### Added
- Encryption + checksum verification integration tests (pass + corruption detection)
- `CHANGELOG.md`: version history from 0.0.1 to 0.1.9
- Example endpoints: exists, rename, batch upload (uploadAll), batch copy/move

### Changed
- Example `upload-multiple` now uses `uploadAll` instead of manual loop
- Example stream endpoint: replaced FQN with imports
- `PdfKitAutoConfigurationTest`: replaced FQN with import

## [0.1.9] - 2025-07-12

### Added
- Download integrity verification: optional checksum check on download (`Builder.checksumCalculator()`)
- Pre-signed URL expiration limit (`Builder.maxPresignedExpiration()`)
- Spring Boot properties: `verify-checksum-on-download`, `max-presigned-expiration`
- `CHECKSUM_MISMATCH` error key

### Changed
- `FileMetadataRepository.update()` now verifies key exists before saving (throws `FILE_NOT_FOUND` if missing)
- Strengthened Javadoc: dedup race condition guidance, callback quota recovery pattern, move partial failure cleanup

### Tests
- `BatchUploadResultTest`, `BatchTransferResultTest`: validation, convenience methods, defensive copy
- `FileKitPropertiesTest`: new property fields coverage

## [0.1.8] - 2025-07-12

### Added
- `FileMetadataRepository.existsByKey()` default method
- `FileMetadataRepository.update()` default method
- `FileRenameService`: rename files by metadata update without touching storage
- `FileMetadata.withName()`: immutable name copy
- `FileUploadService.uploadAll()` with `BatchUploadResult`
- `FileTransferService.copyAll()` / `moveAll()` with `BatchTransferResult`
- `FileEventListener.onRenamed()` event
- `FileRenameService` auto-configured bean in Spring Boot
- `RELEASE_CHECKLIST.md`

### Changed
- Removed all deprecated constructors from `FileDownloadService` (3) and `SpringDownloadService` (2)
- `FileEventPublisher`: `List.copyOf()` defensive copy for listener list
- Replaced FQN usage with proper imports across 8 files
- Removed unused `ByteArrayInputStream` import from `ArchiveMetadataExtractor`

### Tests
- Comprehensive tests for all new features (rename, batch upload/transfer, exists)
- Strengthened existing tests: concrete assertions, edge cases, event verification

## [0.1.7] - 2025-07-12

### Changed
- Unified Builder pattern across `FileDeleteService` and `FileTransferService` (removed public constructors)
- Migrated all test code from direct constructor calls to Builder pattern

## [0.1.6] - 2025-07-12

### Fixed
- Potential NPE in `ImageIOUtils` when `ImageOutputStream` is null

## [0.1.5] - 2025-07-12

### Added
- Builder pattern for `FileUploadService`, `FileDownloadService`
- `DecryptionHelper`: extracted shared decryption-to-stream logic
- Centralized validation message keys

### Changed
- Extracted duplicated code and removed dead code
- Reduced validator boilerplate with shared base class

## [0.1.4] - 2025-07-11

### Added
- Atomic write in `LocalFileStorage` (temp file + rename)

## [0.1.3] - 2025-07-11

### Fixed
- Security, resource leak, and robustness issues across modules

## [0.1.2] - 2025-07-11

### Changed
- Refactored `FileEventPublisher` and `FileUploadService`

## [0.1.1] - 2025-07-11

### Fixed
- Resource leaks in `loadRange`, decryption, and validation paths

## [0.1.0] - 2025-07-11

### Added
- Storage quota enforcement (`QuotaPolicy`, `QuotaUsageProvider`, `QuotaChecker`)
- File lifecycle events (`FileEventListener`, `FileEventPublisher`)
- Comprehensive integration and unit tests

## [0.0.9] - 2025-07-10

### Added
- Encryption at rest SPI (`FileEncryptor`, `NoOpFileEncryptor`)
- Batch delete (`FileDeleteService.deleteAll()`, `BatchDeleteResult`)

## [0.0.8] - 2025-07-10

### Added
- ZIP archive listing (`ArchiveMetadataExtractor`)
- EXIF stripping (`ExifStripper`)
- Image format conversion (`ImageFormatConverter`)
- File copy/move (`FileTransferService`)

## [0.0.7] - 2025-07-10

### Added
- Image watermark (`ImageWatermarker`)
- Thumbnail generation (`ThumbnailGenerator`)
- Pre-signed URL generation (`FileStorage.generatePresignedUrl()`)
- PDF metadata extraction (`PdfMetadataExtractor`)
- HTTP range request support (`ByteRange`, `FileResponseBuilder`)

## [0.0.6] - 2025-07-09

### Added
- Spring WebFlux `FilePart` support

## [0.0.5] - 2025-07-09

### Added
- Input validation (filename length, path traversal, bucket name)

## [0.0.4] - 2025-07-09

### Added
- Comprehensive null-check tests

## [0.0.3] - 2025-07-09

### Added
- Streaming upload (temp file buffering, no full memory load)
- File delete service
- `@ConfigurationProperties` support
- CI workflow

## [0.0.2] - 2025-07-08

### Added
- Virus scan SPI
- Image processing (metadata extraction, resize)

## [0.0.1] - 2025-07-08

### Added
- Initial release
- Multi-module structure: `kit-core`, `kit-spring-boot-starter`, `example`
- File validation (`@ValidFile`, `@ValidMultipartFile`)
- Pluggable storage abstraction (`FileStorage`, `FileStorageResolver`)
- Upload with checksum deduplication
- Download with `DownloadResult`
- `LocalFileStorage`, `InMemoryFileStorage`
- Spring Boot auto-configuration
- Maven Central publishing
