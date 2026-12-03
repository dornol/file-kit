package io.github.dornol.filekit.example.infra;

import io.github.dornol.filekit.domain.FileLocation;
import io.github.dornol.filekit.domain.FileMetadata;
import io.github.dornol.filekit.example.config.StorageType;
import io.github.dornol.filekit.storage.FileStorage;
import io.github.dornol.filekit.storage.FileStorageException;
import io.github.dornol.filekit.storage.FileUploadCommand;
import io.github.dornol.filekit.storage.StorageHealthCheck;
import io.github.dornol.filekit.storage.StoredObject;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

import java.io.InputStream;
import java.time.Duration;
import java.util.Iterator;
import java.util.Objects;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

public class S3FileStorage implements FileStorage, StorageHealthCheck {

    /** Largest object a single CopyObject request can copy (5 GiB). */
    static final long MAX_SINGLE_COPY_BYTES = 5L * 1024 * 1024 * 1024;

    private final S3Client s3Client;
    private final S3Presigner s3Presigner;

    public S3FileStorage(S3Client s3Client, S3Presigner s3Presigner) {
        this.s3Client = Objects.requireNonNull(s3Client, "s3Client");
        this.s3Presigner = Objects.requireNonNull(s3Presigner, "s3Presigner");
    }

    @Override
    public Enum<?> getStorageType() {
        return StorageType.S3;
    }

    /**
     * Probes the backend with {@code ListBuckets}. Credentials scoped to a
     * single bucket usually lack {@code s3:ListAllMyBuckets}; grant it, or
     * replace this with a {@code HeadBucket} call on your bucket.
     */
    @Override
    public void check() {
        try {
            s3Client.listBuckets();
        } catch (RuntimeException e) {
            throw new IllegalStateException("S3 backend is unavailable", e);
        }
    }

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
        } catch (RuntimeException e) {
            throw new FileStorageException(FileStorageException.UPLOAD_FAILED,
                    "S3 upload failed: bucket=" + command.bucket() + ", key=" + objectKey, e);
        }
    }

    @Override
    public void delete(FileMetadata metadata) {
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder()
                    .bucket(metadata.location().bucket())
                    .key(metadata.location().objectKey())
                    .build());
        } catch (RuntimeException e) {
            throw new FileStorageException(FileStorageException.DELETE_FAILED,
                    "S3 delete failed: bucket=" + metadata.location().bucket()
                            + ", key=" + metadata.location().objectKey(), e);
        }
    }

    @Override
    public InputStream load(FileMetadata metadata) {
        try {
            return s3Client.getObject(GetObjectRequest.builder()
                    .bucket(metadata.location().bucket())
                    .key(metadata.location().objectKey())
                    .build());
        } catch (NoSuchKeyException e) {
            throw new FileStorageException(FileStorageException.FILE_NOT_FOUND,
                    "S3 object not found: bucket=" + metadata.location().bucket()
                            + ", key=" + metadata.location().objectKey(), e);
        } catch (RuntimeException e) {
            throw new FileStorageException(FileStorageException.DOWNLOAD_FAILED,
                    "S3 download failed: bucket=" + metadata.location().bucket()
                            + ", key=" + metadata.location().objectKey(), e);
        }
    }

    /**
     * Copies the object inside S3 with {@code CopyObject}, so the content does
     * not pass through the application. Objects above 5 GiB need a multipart
     * copy; this returns {@code null} for them and file-kit streams instead.
     */
    @Override
    public FileLocation copy(FileMetadata source, String targetKey, String targetBucket) {
        if (storedSize(source) > MAX_SINGLE_COPY_BYTES) {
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
        } catch (NoSuchKeyException e) {
            throw new FileStorageException(FileStorageException.FILE_NOT_FOUND,
                    "S3 object not found: bucket=" + source.location().bucket()
                            + ", key=" + source.location().objectKey(), e);
        } catch (RuntimeException e) {
            throw new FileStorageException(FileStorageException.COPY_FAILED,
                    "S3 copy failed: bucket=" + source.location().bucket()
                            + ", key=" + source.location().objectKey(), e);
        }
    }

    /** Reads the stored object's size with {@code HeadObject}. */
    @Override
    public long storedSize(FileMetadata metadata) {
        try {
            return s3Client.headObject(HeadObjectRequest.builder()
                    .bucket(metadata.location().bucket())
                    .key(metadata.location().objectKey())
                    .build()).contentLength();
        } catch (NoSuchKeyException e) {
            throw new FileStorageException(FileStorageException.FILE_NOT_FOUND,
                    "S3 object not found: bucket=" + metadata.location().bucket()
                            + ", key=" + metadata.location().objectKey(), e);
        } catch (RuntimeException e) {
            throw new FileStorageException(FileStorageException.DOWNLOAD_FAILED,
                    "S3 head failed: bucket=" + metadata.location().bucket()
                            + ", key=" + metadata.location().objectKey(), e);
        }
    }

    /**
     * Lists the bucket with {@code ListObjectsV2}, one page at a time as the
     * stream is consumed. Keys file-kit cannot have written (folder markers
     * ending in {@code /}, empty segments) are skipped.
     *
     * <p>The paginator is lazy: requests run while the stream is consumed. The
     * first page is fetched here so a missing bucket gives an empty stream;
     * failures on later pages surface as {@code LIST_FAILED} while iterating.</p>
     */
    @Override
    public Stream<StoredObject> listObjects(String bucket) {
        Iterator<S3Object> pages;
        try {
            pages = s3Client.listObjectsV2Paginator(ListObjectsV2Request.builder().bucket(bucket).build())
                    .contents().iterator();
            pages.hasNext();
        } catch (NoSuchBucketException e) {
            return Stream.empty();
        } catch (RuntimeException e) {
            throw listFailed(bucket, e);
        }
        Iterator<S3Object> guarded = new Iterator<>() {
            @Override
            public boolean hasNext() {
                try {
                    return pages.hasNext();
                } catch (RuntimeException e) {
                    throw listFailed(bucket, e);
                }
            }

            @Override
            public S3Object next() {
                try {
                    return pages.next();
                } catch (RuntimeException e) {
                    throw listFailed(bucket, e);
                }
            }
        };
        return StreamSupport.stream(Spliterators.spliteratorUnknownSize(guarded, Spliterator.ORDERED), false)
                .map(object -> toStoredObject(bucket, object))
                .filter(Objects::nonNull);
    }

    private static FileStorageException listFailed(String bucket, RuntimeException cause) {
        return new FileStorageException(FileStorageException.LIST_FAILED,
                "S3 list failed: bucket=" + bucket, cause);
    }

    private StoredObject toStoredObject(String bucket, S3Object object) {
        try {
            return new StoredObject(new FileLocation(bucket, object.key(), StorageType.S3),
                    object.size(), object.lastModified());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Override
    public String resolveUri(FileMetadata metadata) {
        return "/files/" + metadata.key() + "/download";
    }

    @Override
    public String generatePresignedUrl(FileMetadata metadata, Duration expiration) {
        try {
            GetObjectRequest getObjectRequest = GetObjectRequest.builder()
                    .bucket(metadata.location().bucket())
                    .key(metadata.location().objectKey())
                    .build();

            GetObjectPresignRequest presignRequest = GetObjectPresignRequest.builder()
                    .signatureDuration(expiration)
                    .getObjectRequest(getObjectRequest)
                    .build();

            PresignedGetObjectRequest presignedRequest = s3Presigner.presignGetObject(presignRequest);
            return presignedRequest.url().toString();
        } catch (RuntimeException e) {
            throw new FileStorageException(FileStorageException.PRESIGNED_URL_FAILED,
                    "Failed to generate pre-signed URL for: bucket=" + metadata.location().bucket()
                            + ", key=" + metadata.location().objectKey(), e);
        }
    }

}
