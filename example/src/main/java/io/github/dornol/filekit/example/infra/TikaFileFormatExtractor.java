package io.github.dornol.filekit.example.infra;

import io.github.dornol.filekit.domain.FileFormat;
import io.github.dornol.filekit.spi.FileFormatExtractor;
import io.github.dornol.filekit.storage.FileStorageException;
import org.apache.tika.Tika;
import org.apache.tika.mime.MimeType;
import org.apache.tika.mime.MimeTypeException;
import org.apache.tika.mime.MimeTypes;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;

@Component
public class TikaFileFormatExtractor implements FileFormatExtractor {

    private final Tika tika = new Tika();

    @Override
    public FileFormat extract(InputStream inputStream) {
        try {
            String mimeType = tika.detect(inputStream);
            String primaryType = mimeType.split("/")[0];
            String extension = resolveExtension(mimeType);
            return new FileFormat(mimeType, extension, primaryType);
        } catch (IOException e) {
            throw new FileStorageException(FileStorageException.UPLOAD_FAILED,
                    "Failed to detect file format", e);
        }
    }

    private String resolveExtension(String mimeType) {
        try {
            MimeType type = MimeTypes.getDefaultMimeTypes().forName(mimeType);
            String ext = type.getExtension();
            ext = ext.startsWith(".") ? ext.substring(1) : ext;
            // Some detected types have no registered extension (e.g. OLE2
            // "application/x-tika-msoffice"); FileFormat rejects blank ones.
            return ext.isBlank() ? "bin" : ext;
        } catch (MimeTypeException e) {
            return "bin";
        }
    }

}
