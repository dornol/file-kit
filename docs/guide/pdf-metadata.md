# PDF Metadata and Thumbnails

Extract metadata from PDF documents and render page thumbnails via Apache PDFBox. Both are auto-configured when PDFBox is on the classpath.

## When to use

- Display page count / author / title in a file preview.
- Filter PDFs by creation date, creator application, etc.
- Show a first-page preview image in a file list.

## Setup

Add PDFBox to your dependencies:

```groovy
implementation 'org.apache.pdfbox:pdfbox:3.0.7'
```

The Spring Boot starter auto-registers `PdfBoxMetadataExtractor` (`PdfMetadataExtractor`) and `PdfBoxThumbnailGenerator` (`PdfThumbnailGenerator`) when PDFBox is present.

## Usage

```java
@Autowired PdfMetadataExtractor pdfExtractor;

byte[] pdfBytes = Files.readAllBytes(Path.of("document.pdf"));
PdfMetadata metadata = pdfExtractor.extract(pdfBytes);

metadata.pageCount();    // int
metadata.title();        // String, nullable
metadata.author();       // String, nullable
metadata.creator();      // String, nullable
metadata.creationDate(); // Instant, nullable

// InputStream variant
try (InputStream is = Files.newInputStream(Path.of("document.pdf"))) {
    PdfMetadata meta = pdfExtractor.extract(is);
}
```

## Page thumbnails

`PdfThumbnailGenerator` renders one page to an image whose longer side is
`ThumbnailOption.maxDimension()`, keeping the aspect ratio. It reuses the image
thumbnail types: the option is `ThumbnailOption` and the result is `ResizeResult`.

```java
@Autowired PdfThumbnailGenerator pdfThumbnails;

// First page, 200px PNG (a null output format means PNG)
ResizeResult first = pdfThumbnails.generate(pdfBytes, ThumbnailOption.defaults());

// Third page (zero-based index), 400px JPEG
ResizeResult third = pdfThumbnails.generate(pdfBytes, 2, new ThumbnailOption(400, "jpeg", 0.8f));

first.data();                // encoded image bytes
first.metadata().width();    // e.g. 141 for an A4 page
first.metadata().height();   // 200
first.metadata().format();   // "png"
```

- The page's crop box is rendered, honoring the page's `/Rotate`, on a white background.
- The page is rendered directly at thumbnail size (no full-resolution render
  then downscale), and embedded images are subsampled, so scanned PDFs stay cheap.
- The thumbnail's pixel count is checked before rendering against
  `file-kit.image-max-pixels` (the same limit as image operations; default
  100 MP), so an oversized `maxDimension` fails fast with `IMAGE_TOO_LARGE`.
- PDFs that need a user password to open cannot be rendered.

## Memory note

The `InputStream` defaults of `PdfMetadataExtractor` and `PdfThumbnailGenerator`
read the full stream into memory and delegate to the `byte[]` variants. The built-in
`PdfBoxMetadataExtractor` implements byte-array extraction, so use it for files
that are already bounded by your upload limits. For very large or untrusted PDFs,
provide a custom extractor that controls buffering and parser limits explicitly.

## Custom implementation

`PdfMetadataExtractor` is an SPI — override with your own `@Bean`:

```java
@Bean
public PdfMetadataExtractor pdfMetadataExtractor() {
    return new MyCustomPdfExtractor();  // e.g., iText-based
}
```

## Errors

Extraction and rendering failures throw `FileStorageException(PDF_PROCESSING_FAILED)`: unreadable or encrypted PDFs, a page index past the last page, or an output format with no ImageIO writer. A thumbnail over the pixel limit throws `IMAGE_TOO_LARGE`; a negative page index throws `IllegalArgumentException`. See [validation-and-errors.md](validation-and-errors.md) for the full message key list.

## Related

- [image-processing.md](image-processing.md) — image metadata, similar shape.
- [standalone.md](standalone.md) — use `PdfBoxMetadataExtractor` and `PdfBoxThumbnailGenerator` without Spring Boot.
