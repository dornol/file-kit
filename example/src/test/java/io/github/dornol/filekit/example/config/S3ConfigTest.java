package io.github.dornol.filekit.example.config;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

import java.net.URL;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class S3ConfigTest {

    private static S3Properties properties(boolean forcePathStyle) {
        S3Properties p = new S3Properties();
        p.setEndpoint("http://localhost:9000");
        p.setRegion("us-east-1");
        p.setAccessKey("access");
        p.setSecretKey("secret");
        p.setForcePathStyle(forcePathStyle);
        return p;
    }

    private static URL presign(S3Properties properties) {
        try (S3Presigner presigner = new S3Config().s3Presigner(properties)) {
            return presigner.presignGetObject(GetObjectPresignRequest.builder()
                    .signatureDuration(Duration.ofMinutes(5))
                    .getObjectRequest(GetObjectRequest.builder().bucket("uploads").key("a/b.txt").build())
                    .build()).url();
        }
    }

    @Test
    void forcePathStyle_presignedUrlUsesPathStyle_likeTheClient() {
        URL url = presign(properties(true));

        // MinIO-style endpoint: bucket in the path, not in the host
        assertThat(url.getHost()).isEqualTo("localhost");
        assertThat(url.getPath()).isEqualTo("/uploads/a/b.txt");
    }

    @Test
    void virtualHostStyle_whenPathStyleDisabled() {
        URL url = presign(properties(false));

        assertThat(url.getHost()).isEqualTo("uploads.localhost");
        assertThat(url.getPath()).isEqualTo("/a/b.txt");
    }
}
