# Production operations checklist

`file-kit` provides file processing and storage orchestration. The application
using it must supply the security and lifecycle policy around those operations.

## Authorization boundary

Authorize every operation before calling a file service. In particular,
`FileDownloadService`, `FileDeleteService`, rename, copy, move, and presigned
URL endpoints do not determine whether the caller owns or may access a file.
Use the authenticated principal and the metadata owner/tenant fields in the
application repository to enforce that policy.

Do not expose the example controller unchanged: it is intentionally an
unauthenticated demonstration controller.

## Upload requirements

- Set a finite `file-kit.max-upload-size` and matching web multipart limits.
- Register a real `VirusScanner` for untrusted input.
- `ClamAvVirusScanner` provides a bounded streaming adapter for ClamAV's
  `INSTREAM` protocol. The example registers it when
  `app.clamav.enabled=true`; configure its host/port and network timeouts
  through environment variables in the production profile. The read timeout
  also bounds each blocked write, so a wedged daemon that stops reading fails
  the scan (`ERROR`, upload rejected) instead of hanging the upload thread.
- The example S3 health check calls `ListBuckets`, which needs
  `s3:ListAllMyBuckets`. With least-privilege credentials scoped to one
  bucket, grant that permission or switch the check to `HeadBucket`.
- Register a real `FileEncryptor` and keep
  `file-kit.encryption-required=true` in production.
- Enforce allowed media types and image/archive resource limits per endpoint.
- Keep temporary upload storage on a bounded, private filesystem: set
  `file-kit.temp-directory` (used by upload, download decryption, copy/move
  and WebFlux part buffering; startup fails if it is missing or read-only).

## Metadata and object consistency

- Checksum deduplication is disabled by default. Leave it off when uploads
  belong to different users or tenants: with it on, uploaders of the same
  content share one key and see each other's filename and bucket.
- Add a unique database constraint on `checksum` only when deduplication is
  enabled (without it, identical uploads would be rejected). Note that `FileTransferService.copy`/`move` intentionally create
  a second record with the same checksum, so a strict unique constraint makes
  them fail (the copied object is cleaned up). Scope the constraint
  accordingly if you use the transfer service.
- Treat storage upload and metadata persistence as a compensating transaction;
  subscribe to `onUploadFailed` for external bookkeeping.
- Run a scheduled orphan cleanup job with `OrphanScanner`
  ([orphan-cleanup.md](orphan-cleanup.md)): it lists each bucket, compares
  objects with committed metadata and skips objects younger than
  `file-kit.orphan-grace-period`. Report before you delete.
- The example includes an opt-in job controlled by `ORPHAN_CLEANUP_ENABLED`
  (buckets: `ORPHAN_CLEANUP_BUCKETS`, grace period:
  `ORPHAN_CLEANUP_GRACE_PERIOD`); it deletes orphans in every registered
  storage that can list objects.
- Alert on cleanup failures instead of deleting objects immediately after a
  transient database or storage outage.

## Operational verification

Before release, test large uploads, concurrent duplicate uploads, storage
timeouts, database outages, interrupted downloads, invalid Range headers, and
virus-scan failures. Verify that client responses do not expose filesystem
paths, storage credentials, or backend exception messages.
