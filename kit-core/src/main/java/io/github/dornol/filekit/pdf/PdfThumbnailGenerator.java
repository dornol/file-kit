package io.github.dornol.filekit.pdf;

import io.github.dornol.filekit.image.ResizeResult;
import io.github.dornol.filekit.image.ThumbnailOption;
import io.github.dornol.filekit.storage.FileStorageException;

import java.io.IOException;
import java.io.InputStream;

/**
 * SPI for rendering a thumbnail image of a PDF page.
 *
 * <p>The page is rasterized so that its longer side equals
 * {@link ThumbnailOption#maxDimension()}, keeping the aspect ratio. When
 * {@link ThumbnailOption#outputFormat()} is {@code null} the thumbnail is
 * written as PNG (a PDF has no "original" image format to keep).</p>
 *
 * @see PdfBoxThumbnailGenerator
 * @since 0.2.4
 */
public interface PdfThumbnailGenerator {

    /**
     * Renders a thumbnail of the given page.
     *
     * @param pdfBytes  the raw PDF content
     * @param pageIndex zero-based page index
     * @param option    thumbnail options
     * @return the thumbnail bytes and their metadata
     * @throws IllegalArgumentException if {@code pageIndex} is negative
     * @throws FileStorageException {@link FileStorageException#PDF_PROCESSING_FAILED}
     *         if the PDF cannot be read or rendered or has no such page,
     *         {@link FileStorageException#IMAGE_TOO_LARGE} if the thumbnail would
     *         exceed the implementation's pixel limit
     */
    ResizeResult generate(byte[] pdfBytes, int pageIndex, ThumbnailOption option);

    /**
     * Renders a thumbnail of the first page.
     *
     * @param pdfBytes the raw PDF content
     * @param option   thumbnail options
     * @return the thumbnail bytes and their metadata
     * @throws FileStorageException as for {@link #generate(byte[], int, ThumbnailOption)}
     */
    default ResizeResult generate(byte[] pdfBytes, ThumbnailOption option) {
        return generate(pdfBytes, 0, option);
    }

    /**
     * Renders a thumbnail of the given page from a stream. The default reads
     * the whole stream into memory and delegates to
     * {@link #generate(byte[], int, ThumbnailOption)}; the stream is not closed.
     *
     * @param pdfStream the PDF input stream
     * @param pageIndex zero-based page index
     * @param option    thumbnail options
     * @return the thumbnail bytes and their metadata
     * @throws IllegalArgumentException if {@code pageIndex} is negative
     * @throws FileStorageException {@link FileStorageException#PDF_PROCESSING_FAILED}
     *         if the stream cannot be read, otherwise as for
     *         {@link #generate(byte[], int, ThumbnailOption)}
     */
    default ResizeResult generate(InputStream pdfStream, int pageIndex, ThumbnailOption option) {
        byte[] pdfBytes;
        try {
            pdfBytes = pdfStream.readAllBytes();
        } catch (IOException e) {
            throw new FileStorageException(
                    FileStorageException.PDF_PROCESSING_FAILED,
                    "Failed to read PDF stream", e);
        }
        return generate(pdfBytes, pageIndex, option);
    }

    /**
     * Renders a thumbnail of the first page from a stream.
     *
     * @param pdfStream the PDF input stream
     * @param option    thumbnail options
     * @return the thumbnail bytes and their metadata
     * @throws FileStorageException as for {@link #generate(InputStream, int, ThumbnailOption)}
     */
    default ResizeResult generate(InputStream pdfStream, ThumbnailOption option) {
        return generate(pdfStream, 0, option);
    }
}
