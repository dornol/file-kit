# Orphan cleanup (`OrphanScanner`)

An **orphan** is a stored object that no file metadata refers to. Orphans
cannot be downloaded, but they take space. They are expected:

| Cause | Where |
|---|---|
| Delete removes metadata first; if the storage delete then fails, the object stays | `FileDeleteService` |
| The process dies between storing the object and saving its metadata | upload, copy/move |
| Cleanup after a failed metadata save fails too | upload, copy/move |
| Move deleted the source metadata but not the source object | `FileTransferService.move` |
| **An application transaction rolls back the metadata of a completed upload** | your `@Transactional` code |
| `LocalFileStorage` was killed mid-write and left `.upload-*.tmp` | local storage |

`OrphanScanner` (since 0.2.4) finds them. **It never deletes on its own:**
whether and when to delete is your decision.

## How it decides

1. Lists the bucket with `FileStorage.listObjects(bucket)`.
2. Skips objects younger than the **grace period** (default 24h): an upload
   or copy in progress stores its object before saving metadata.
3. Reads the file key from the object key (`[prefix/]<fileKey>.<ext>`) and
   looks it up with `FileMetadataRepository.findByKey`. The object is
   referenced when that metadata exists **and** points at exactly this
   location (storage type, bucket, object key).
4. Everything else is an orphan.

## Usage

With the Spring Boot starter an `OrphanScanner` bean is registered when a
`FileMetadataRepository` and a `FileStorage` exist.

```yaml
file-kit:
  orphan-grace-period: 24h   # keep well above your longest upload/copy/transaction
```

```java
@Component
class OrphanCleanupJob {

    private final OrphanScanner scanner;

    @Scheduled(cron = "0 30 3 * * *")
    void cleanup() {
        OrphanScanSummary summary = scanner.scan(StorageType.S3, "uploads", orphan -> {
            log.info("Orphan {} ({} bytes, {})", orphan.location().objectKey(),
                    orphan.size(), orphan.lastModified());
            scanner.deleteIfOrphan(orphan);   // or only report, and delete after review
        });
        log.info("Orphan scan: {}", summary);
    }
}
```

- `scan(storageType, bucket, consumer)` streams orphans to the consumer, so
  buckets of any size work. It returns counts: scanned, referenced, recent,
  orphans.
- `findOrphans(storageType, bucket, limit)` returns up to `limit` orphans,
  for a report or an admin screen.
- `deleteIfOrphan(object)` checks the object again (metadata may have been
  saved since the scan) and deletes it with `FileStorage.deleteObject`. It
  returns `false` if the object is no longer an orphan.
- Without Spring: `OrphanScanner.builder(repository, storageResolver).gracePeriod(...).build()`.

## Operating it safely

- **Grace period**: longer than any upload, copy/move or transaction that
  stores an object before its metadata is committed. 24h is a safe default.
- **One runner**: with several instances, run scans on one (a dedicated
  instance, or a lock such as ShedLock).
- **Report first**: run without deleting for a while and check what is
  reported before turning deletion on.
- **Outages**: if the metadata store is unreachable, lookups fail and the
  scan throws; nothing is deleted. Alert on failures rather than retrying
  deletes in a tight loop.
- **Custom key layout**: the default key extractor expects the keys
  file-kit's storages write. If your storage lays keys out differently, set
  `Builder.keyExtractor(...)`, or every object is reported as an orphan. Test
  with `findOrphans` before deleting.
- Objects with metadata but no stored bytes (the reverse case) are not
  detected; that needs a full metadata listing, which the repository SPI
  does not have.

## Storage support

| Storage | `listObjects` | `deleteObject` / `loadObject` |
|---|---|---|
| `LocalFileStorage` | Walks the bucket directory; symbolic links are not followed; `.upload-*.tmp` leftovers are listed | Yes |
| `InMemoryFileStorage` | Yes (a `Clock` constructor sets last-modified times for tests) | Yes |
| [S3 example](s3-storage.md) | `ListObjectsV2` paginator; folder markers skipped | Default (works on the location) |
| Custom storage | Implement `listObjects`; see [storage-spi.md](storage-spi.md) | Defaults call `load`/`delete` with location-only metadata |

## Related

- [storage-spi.md](storage-spi.md) — `listObjects`, `loadObject`, `deleteObject` contract.
- [production-operations.md](production-operations.md) — consistency checklist.
- [s3-storage.md](s3-storage.md#5-recipe-direct-to-s3-uploads-presigned-put) — direct uploads, whose abandoned staged objects this also finds.
