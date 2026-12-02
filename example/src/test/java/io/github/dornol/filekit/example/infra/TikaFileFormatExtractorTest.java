package io.github.dornol.filekit.example.infra;

import io.github.dornol.filekit.domain.FileFormat;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class TikaFileFormatExtractorTest {

    private final TikaFileFormatExtractor extractor = new TikaFileFormatExtractor();

    @Test
    void typeWithoutRegisteredExtension_fallsBackToBin() {
        // OLE2 compound document header (legacy .doc/.xls/.msg)
        byte[] ole2 = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1,
                0, 0, 0, 0, 0, 0, 0, 0};

        FileFormat format = extractor.extract(new ByteArrayInputStream(ole2));

        assertThat(format.mimeType()).isEqualTo("application/x-tika-msoffice");
        assertThat(format.extension()).isEqualTo("bin");
    }

    @Test
    void knownTypes_keepTheirExtension() {
        byte[] zip = {'P', 'K', 3, 4, 20, 0, 0, 0, 8, 0, 0, 0, 0, 0, 0, 0};

        assertThat(extractor.extract(new ByteArrayInputStream(zip)).extension()).isEqualTo("zip");
        assertThat(extractor.extract(new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8))).extension())
                .isEqualTo("txt");
    }
}
