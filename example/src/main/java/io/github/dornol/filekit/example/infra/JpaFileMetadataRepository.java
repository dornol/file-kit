package io.github.dornol.filekit.example.infra;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface JpaFileMetadataRepository extends JpaRepository<FileMetadataEntity, String> {

    /** First match only: several rows may share a checksum (copies, non-dedup uploads). */
    Optional<FileMetadataEntity> findFirstByChecksum(String checksum);

}
