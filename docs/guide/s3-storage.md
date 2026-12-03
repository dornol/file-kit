# S3 Storage (`S3FileStorage`)

Full reference implementation of `FileStorage` for S3 and S3-compatible backends (MinIO, Cloudflare R2, Wasabi, etc.).

## When to use

- Production object storage on AWS S3.
- Any S3-compatible API (MinIO for self-hosted, R2, Wasabi, Backblaze B2).
- Need pre-signed URLs for direct-to-S3 downloads, or [direct-to-S3 uploads](#5-recipe-direct-to-s3-uploads-presigned-put).

The `example` module contains this code as a working reference.

## 1. Add AWS SDK dependency

```groovy
// Gradle
implementation platform('software.amazon.awssdk:bom:2.31.x')
implementation 'software.amazon.awssdk:s3'
```

```xml
<!-- Maven -->
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>software.amazon.awssdk</groupId>
            <artifactId>bom</artifactId>
            <version>2.31.x</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>
<dependency>
    <groupId>software.amazon.awssdk</groupId>
    <artifactId>s3</artifactId>
</dependency>
```

## 2. Define storage type

```java
public enum StorageType { LOCAL, S3 }
```

## 3. Implement `FileStorage`

`FileUploadCommand.content()` exposes an `InputStream` — stream directly to S3, no need to buffer in memory:

```java
public class S3FileStorage implements FileStorage {

    private final S3Client s3Client;
    private final S3Presigner s3Presigner;

    public S3FileStorage(S3Client s3Client, S3Presigner s3Presigner) {
        this.s3Client = s3Client;
        this.s3Presigner = s3Presigner;
    }

    @Override
    public Enum<?> getStorageType() { return StorageType.S3; }

    @Override
    public FileLocation upload(FileUploadCommand command) {
        String objectKey = command.key() + "." + command.extension();
        try {
            s3Client.putObject(
                    PutObjectRequest.builder()
                            .bucket(command.bucket())
                            .key(objectKey)
                            .contentType(command.mimeType())
                            .contentLength(command.contentLength())
                            .build(),
                    RequestBody.fromInputStream(command.content(), command.contentLength()));
            return new FileLocation(command.bucket(), objectKey, StorageType.S3);
        } catch (Exception e) {
            throw new FileStorageException(FileStorageException.UPLOAD_FAILED,
                    "S3 upload failed: " + objectKey, e);
        }
    }

    @Override
    public InputStream load(FileMetadata metadata) {
        try {
            return s3Client.getObject(GetObjectRequest.builder()
                    .bucket(metadata.location().bucket())
                    .key(metadata.location().objectKey())
                    .build());
        } catch (Exception e) {
            throw new FileStorageException(FileStorageException.DOWNLOAD_FAILED,
                    "S3 download failed: " + metadata.location().objectKey(), e);
        }
    }

    @Override
    public void delete(FileMetadata metadata) {
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder()
                    .bucket(metadata.location().bucket())
                    .key(metadata.location().objectKey())
                    .build());
        } catch (Exception e) {
            throw new FileStorageException(FileStorageException.DELETE_FAILED,
                    "S3 delete failed: " + metadata.location().objectKey(), e);
        }
    }

    @Override
    public String resolveUri(FileMetadata metadata) {
        return "/files/" + metadata.key() + "/download";
    }

    @Override
    public String generatePresignedUrl(FileMetadata metadata, Duration expiration) {
        try {
            GetObjectPresignRequest presignRequest = GetObjectPresignRequest.builder()
                    .signatureDuration(expiration)
                    .getObjectRequest(GetObjectRequest.builder()
                            .bucket(metadata.location().bucket())
                            .key(metadata.location().objectKey())
                            .build())
                    .build();
            return s3Presigner.presignGetObject(presignRequest).url().toString();
        } catch (Exception e) {
            throw new FileStorageException(FileStorageException.PRESIGNED_URL_FAILED,
                    "Failed to generate pre-signed URL: " + metadata.location().objectKey(), e);
        }
    }

    // Optional: copy/move within S3 without streaming through the application.
    // CopyObject handles up to 5 GiB; return null above that and file-kit streams.
    @Override
    public FileLocation copy(FileMetadata source, String targetKey, String targetBucket) {
        if (storedSize(source) > 5L * 1024 * 1024 * 1024) {
            return null;
        }
        String objectKey = targetKey + "." + source.format().extension();
        try {
            s3Client.copyObject(CopyObjectRequest.builder()
                    .sourceBucket(source.location().bucket())
                    .sourceKey(source.location().objectKey())
                    .destinationBucket(targetBucket)
                    .destinationKey(objectKey)
                    .build());
            return new FileLocation(targetBucket, objectKey, StorageType.S3);
        } catch (Exception e) {
            throw new FileStorageException(FileStorageException.COPY_FAILED,
                    "S3 copy failed: " + source.location().objectKey(), e);
        }
    }

    // Optional: lists the bucket for OrphanScanner (orphan-cleanup.md). The
    // paginator is lazy; the example module also maps errors on later pages
    // to LIST_FAILED and returns an empty stream for a missing bucket.
    @Override
    public Stream<StoredObject> listObjects(String bucket) {
        return s3Client.listObjectsV2Paginator(ListObjectsV2Request.builder().bucket(bucket).build())
                .contents().stream()
                .filter(o -> !o.key().endsWith("/"))   // skip folder markers
                .map(o -> new StoredObject(new FileLocation(bucket, o.key(), StorageType.S3),
                        o.size(), o.lastModified()));
    }

    // Optional: lets copy/move check quotas before a storage-side copy.
    @Override
    public long storedSize(FileMetadata metadata) {
        try {
            return s3Client.headObject(HeadObjectRequest.builder()
                    .bucket(metadata.location().bucket())
                    .key(metadata.location().objectKey())
                    .build()).contentLength();
        } catch (Exception e) {
            throw new FileStorageException(FileStorageException.DOWNLOAD_FAILED,
                    "S3 head failed: " + metadata.location().objectKey(), e);
        }
    }
}
```

## 4. Configure `S3Client` and register the bean

```java
@Configuration
public class S3Config {

    @Bean
    public S3Client s3Client(
            @Value("${app.s3.endpoint}") String endpoint,
            @Value("${app.s3.region}") String region,
            @Value("${app.s3.access-key}") String accessKey,
            @Value("${app.s3.secret-key}") String secretKey) {
        return S3Client.builder()
                .endpointOverride(URI.create(endpoint))
                .region(Region.of(region))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(accessKey, secretKey)))
                .forcePathStyle(true)
                .build();
    }

    @Bean
    public S3Presigner s3Presigner(
            @Value("${app.s3.endpoint}") String endpoint,
            @Value("${app.s3.region}") String region,
            @Value("${app.s3.access-key}") String accessKey,
            @Value("${app.s3.secret-key}") String secretKey) {
        return S3Presigner.builder()
                .endpointOverride(URI.create(endpoint))
                .region(Region.of(region))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(accessKey, secretKey)))
                .build();
    }

    @Bean
    public FileStorage s3FileStorage(S3Client s3Client, S3Presigner s3Presigner) {
        return new S3FileStorage(s3Client, s3Presigner);
    }
}
```

```yaml
# application.yml
app:
  s3:
    endpoint: http://localhost:9000   # MinIO
    region: us-east-1
    access-key: minioadmin
    secret-key: minioadmin
```

## 5. Recipe: direct-to-S3 uploads (presigned PUT)

The browser uploads straight to S3, so large files never pass through your
application on the way in. file-kit has no API for this, and it does not need
one: you issue the URL with `S3Presigner`, and once the upload is done you run
the object through the normal `FileUploadService` pipeline. Validation, virus
scanning, checksums, deduplication, encryption, quotas and events all apply as
they do for a multipart upload.

```
client                       application                         S3
  | POST /uploads/direct  -->  start(): record slot, presign PUT
  | <-- { stagingId, uploadUrl }
  | PUT uploadUrl (bytes) ---------------------------------------->  staging/<id>
  | POST .../{id}/complete --> complete(): claim slot,
  |                              FileUploadService.upload(staged)  ->  <key>.<ext>
  |                              deleteObject(staged)              ->  (staging removed)
  | <-- FileMetadata
```

Your application still reads the bytes once, from S3, during `complete`. What
you save is the client-to-server leg: request size limits, slow clients holding
threads, and load-balancer timeouts.

```java
@Service
class DirectUploadService {

    private static final Logger log = LoggerFactory.getLogger(DirectUploadService.class);

    private static final String BUCKET = "uploads";
    private static final String STAGING_PREFIX = "staging/";
    private static final Duration URL_TTL = Duration.ofMinutes(15);

    private final S3Client s3Client;
    private final S3Presigner presigner;
    private final FileStorageResolver storageResolver;
    private final FileUploadService uploadService;
    private final StagedUploadRepository stagedUploads;   // your table: id, owner, expiresAt, used

    // constructor omitted

    record DirectUploadTicket(String stagingId, String uploadUrl, Instant expiresAt) {}

    /** Step 1: reserve a one-time slot and sign a PUT for it. */
    DirectUploadTicket start(String ownerId) {
        String stagingId = UUID.randomUUID().toString();    // the server picks the key, never the client
        Instant expiresAt = Instant.now().plus(URL_TTL);
        stagedUploads.save(stagingId, ownerId, expiresAt);
        String url = presigner.presignPutObject(PutObjectPresignRequest.builder()
                        .signatureDuration(URL_TTL)
                        .putObjectRequest(PutObjectRequest.builder()
                                .bucket(BUCKET)
                                .key(STAGING_PREFIX + stagingId)
                                .build())
                        .build())
                .url().toString();
        return new DirectUploadTicket(stagingId, url, expiresAt);
    }

    /** Step 3: after the client's PUT succeeded, ingest the staged object. */
    FileMetadata complete(String ownerId, String stagingId, String originalFilename) throws IOException {
        stagedUploads.claim(stagingId, ownerId);   // throws unless issued to this owner, unexpired and unused
        String objectKey = STAGING_PREFIX + stagingId;
        FileLocation staged = new FileLocation(BUCKET, objectKey, StorageType.S3);
        FileStorage storage = storageResolver.resolve(StorageType.S3);
        try {
            long size = stagedSize(objectKey);
            return uploadService.upload(new StagedObjectSource(storage, staged, originalFilename, size),
                    StorageType.S3, BUCKET);
        } finally {
            try {
                storage.deleteObject(staged);   // success or not, the staged copy is done with
            } catch (RuntimeException e) {
                log.warn("Staged object {} not deleted; the lifecycle rule removes it", objectKey, e);
            }
        }
    }

    private long stagedSize(String objectKey) {
        try {
            return s3Client.headObject(HeadObjectRequest.builder()
                    .bucket(BUCKET).key(objectKey).build()).contentLength();
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                throw new FileStorageException(FileStorageException.FILE_NOT_FOUND,
                        "Nothing was uploaded for " + objectKey, e);
            }
            throw e;
        }
    }

    /** The staged object as a FileSource; the pipeline reads it once into a temp file. */
    record StagedObjectSource(FileStorage storage, FileLocation location, String filename, long size)
            implements FileSource {
        @Override public String getOriginalFilename() { return filename; }
        @Override public InputStream getInputStream() { return storage.loadObject(location); }
        @Override public long getSize() { return size; }
        @Override public boolean isEmpty() { return size == 0; }
    }
}
```

Expose `start` and `complete` from your controller, behind your own
authentication. The client sends the file with a plain `PUT` to `uploadUrl`
(for browsers, allow `PUT` from your origin in the bucket's CORS
configuration), then calls `complete` with the original filename.

### What the recipe relies on

- **The slot is the authorization.** `complete` accepts only a staging id the
  server issued to the same caller, once, before it expires. Never accept a
  bucket or object key from the client, or anyone could ingest any object in
  the bucket. Recording and checking slots is application code; file-kit
  keeps authorization out of the library.
- **Size.** A presigned single `PUT` does not cap the body size; the client
  can upload any amount, up to S3's 5 GB single-`PUT` limit. `complete`
  rejects oversized files before storing them: `getSize()` (from `HeadObject`)
  is checked first, and `maxUploadSize` is enforced again while the bytes are
  read. The staged object is deleted either way. To stop large bodies at S3
  itself, use a presigned POST policy with `content-length-range` instead.
- **Content type.** Whatever `Content-Type` the client sent is ignored: the
  pipeline detects the format from the bytes, as for any upload.
- **Clean-up of abandoned uploads.** A client that gets a URL and never calls
  `complete` leaves `staging/<id>` behind. Add a lifecycle rule that expires
  the `staging/` prefix after a day (S3, MinIO and R2 all support one). If you
  also run [`OrphanScanner`](orphan-cleanup.md) on this bucket, staged objects
  older than the grace period show up as orphans and may be deleted, which is
  what you want as long as the grace period is longer than `URL_TTL` plus the
  time a `complete` takes.
- **Encryption.** With a `FileEncryptor` configured, the staged copy is
  plaintext until `complete` deletes it. Keep the staging prefix private and
  covered by server-side encryption, or put it in a separate bucket.
- **Large files.** Single `PUT` is limited to 5 GB. Beyond that you need S3
  multipart upload (presign each part and complete the upload in the
  application); `complete` stays the same.

## S3-compatible services

This implementation works with any S3-compatible storage:

- [MinIO](https://min.io/) — self-hosted
- [Cloudflare R2](https://developers.cloudflare.com/r2/)
- [Wasabi](https://wasabi.com/)
- [Backblaze B2](https://www.backblaze.com/b2/)

Change `endpoint` and credentials. For **AWS S3**, remove `endpointOverride()` and `forcePathStyle()`, and use the default credential provider chain instead of static credentials.

## Other backends (GCS, Azure Blob, etc.)

Same pattern applies — implement the five `FileStorage` methods and register as a Spring bean.

## Related

- [storage-spi.md](storage-spi.md) — SPI contract and multi-backend setup.
- [download.md](download.md) — pre-signed URL generation via `FileDownloadService`.
- [orphan-cleanup.md](orphan-cleanup.md) — `OrphanScanner`, which also finds abandoned staged uploads.
