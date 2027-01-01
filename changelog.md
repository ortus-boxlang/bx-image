# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

* * *

## [Unreleased]

## [1.19.0] - 2027-01-01

### Added

- `isImageData( data )` checks whether binary data, a Base64 string or a data URI decodes to an image. It never reads file paths or URLs.
- `ImageNew()` accepts binary image data as its source.
- `isImageData()` and binary input to `imageNew()` also work on the MatchBox backend.

### Fixed

- `ImageGetBlob()` returns the bytes in the format of the source image, instead of always JPEG. Images without a source format are encoded as PNG.

## [1.18.0] - 2026-11-30

### Changed

- `ImageReadMetadata()` streams local files instead of loading them into memory: pixymeta reads a JPEG only up to the image data (other formats to the end of the file), `getExif()` and `getIPTC()` read the file as a stream (with pending changes through a temporary copy), and `write()` copies the image data from the file. `maxBytes` therefore no longer limits local files here, nor the functions that open a handle on a path (`ImageGetXMP()`, `ImageSetExifTag()`, `ImageSetIPTCTag()`, `ImageSetXMP()`, `ImageRemoveMetadata()`, `ImageStripMetadata()` and the `MetaData` variants). It still applies to URLs and to `toBinary()` / `toBase64()`, which hold the whole image in memory.

### Fixed

- The documentation of `getIPTCTag()` on a metadata handle: several values of a repeatable tag such as `Keywords` come back joined with `;`, the same as `ImageGetIPTCTag()`.
- BL-2825 imageRotate compatibility/enhancements

## [1.17.0] - 2026-11-25

### Added

- **Metadata writing.** EXIF, IPTC and XMP can now be written, backed by the [pixymeta](https://github.com/akitogo/pixymeta) library (EPL-1.0, see `licenses/`). Two entry points:
  - `ImageReadMetadata( source )` returns a metadata handle for a file or URL without decoding the image. It has getters (`getExif()`, `getIPTC()`, `getXMP()`, `getExifTag()`, `getIPTCTag()`, `getTypes()`, `getFormat()`), chainable setters (`setExifTag()`, `setExifMetaData()`, `setIPTCTag()`, `setIPTCMetaData()`, `setXMP()`, `setICCProfile()`, `removeExifTag()`, `removeIPTCTag()`, `remove()`, `removeAll()`) and writers (`write()` in place via a temporary file, `write( destination )`, `toBinary()`, `toBase64()`). The image data is copied byte for byte, so editing metadata is lossless and fast, and metadata the handle was not told about stays.
  - `ImageStripMetadata( source [, destination [, types ]] )` removes all or some metadata from a file without re-encoding it.
  - The same setters on images: `ImageSetExifTag()`, `ImageSetExifMetaData()`, `ImageSetIPTCTag()`, `ImageSetIPTCMetaData()`, `ImageSetXMP()`, `ImageGetXMP()` and `ImageRemoveMetadata()`, each also as a member function. On an image object the metadata is stamped onto the encoded bytes in `write()`, `toByteArray()` and `toBase64String()`; on a file path the file is rewritten in place. A plain `write()` without setters produces the same file as before, and source metadata is still not carried through pixel edits.
  - Tag names accept the display names the getters return (`Date/Time Original`, `Copyright Notice`, `By-line`), the specification names (`DateTimeOriginal`, `CopyrightNotice`) and common aliases (`ISO`, `Copyright`, `Caption`, `Creator`). Values may be strings, numbers, dates or arrays (for repeatable IPTC tags such as `Keywords`); a decimal `GPSLatitude` / `GPSLongitude` also sets the N/S or E/W reference. Setting a tag to null removes it.
  - JPEG and TIFF take EXIF, IPTC, XMP and ICC; WebP takes EXIF, XMP and ICC; PNG takes XMP and ICC; GIF takes XMP. An unsupported combination such as EXIF in a PNG throws a clear error instead of silently writing nothing.
  - `ImageGetExifTag()`, `ImageGetExifMetaData()`, `ImageGetIPTCTag()` and `ImageGetIPTCMetadata()` also accept a metadata handle.
- `ImageReadBase64()` now exposes the EXIF and IPTC metadata embedded in the Base64 data, like images read from a file.

### Fixed

- Path-based EXIF and IPTC metadata getters now close their input streams before returning, so files can be replaced or have metadata removed in place on Windows without an `AccessDeniedException`. They also handle Windows absolute paths, paths containing spaces and `file:` URIs correctly.

## [1.16.0] - 2026-11-20

### Fixed

- The MatchBox native plugin in the release zip needed glibc 2.43 (it was built on Ubuntu 26.04), so it would not load on older Linux systems. It is now built with `cargo zigbuild` against glibc 2.28, and CI fails if the library needs anything newer. Set `MATCHBOX_GLIBC` to choose the baseline when packaging.

## [1.15.0] - 2026-11-17

### Added

- MatchBox native backend: the bx-image package now also runs on MatchBox without a JVM. It reads PNG, JPEG, GIF, WebP and SVG (`imageRead` with its optional `width` and `height`, `imageNew`), and supports `imageResize`, `imageGrayScale`, `imageInfo`, `imageGetPixels` and `getReadableImageFormats`, with the `resize()`, `grayScale()`, `info()` and `getPixels()` member functions. SVG images are redrawn when resized. The release zip carries the native plugin for `x86_64-unknown-linux-gnu` alongside the JVM jar.
- `ImageGetPixels( name, [mode] )` and `img.getPixels( [mode] )` on both backends: the pixels as an array of rows, as luma values (`luma`, the default) or `[r, g, b, a]` arrays (`rgba`).
- SVG read support. `imageRead()`, `imageNew()`, `imageReadBase64()` and the `image` component render SVG files to an ARGB raster image, so every other image function (`resize`, `grayScale`, `write`, ...) works on them. SVG is detected by the `.svg` extension or by content (an `<svg` root after an optional XML prolog). The image uses the SVG's intrinsic size from its width and height or viewBox, or 512 x 512 when it declares neither, and encodes as PNG by default.
- `imageRead()` takes optional `width` and `height` arguments. An SVG is rendered straight at that size so it stays sharp; other formats are decoded and then resized. With one side given, the other keeps the aspect ratio.
- `GetReadableImageFormats()` includes `svg`.
- `BoxImage( String, Integer, Integer )`, `BoxImage( URI, Integer, Integer )` and `BoxImage.fromSvg()` on the Java API.
- [JSVG](https://github.com/weisJ/jsvg) (`com.github.weisj:jsvg`, MIT, no dependencies) is now bundled for SVG rendering. External resources are never loaded and the rendered size is checked against `maxPixels`.

### Changed

- `ImageResize()` and `img.resize()` accept a blank or `0` width or height and keep the aspect ratio from the other dimension.
- `imageGetExifMetaData()` and `imageGetExifTag()` report `Exposure Time` as a fraction, such as `1/100 sec` instead of `0.01 sec`, following the metadata-extractor 2.22.0 update.

## [1.14.0] - 2026-10-30

### Fixed

- `imageNew()` with a Windows absolute path such as `D:\a\x\card.png` failed with `Unable to load image: null`, because every non-empty source was parsed as a URI. Only `http:`, `https:` and `file:` sources are treated as URIs now. Any other string is a local path resolved with `expandPath()`, the same as `imageRead()`, so relative paths and mappings keep working.
- `imageRead()` threw a `StringIndexOutOfBoundsException` for paths shorter than 4 characters. It now reports `Unable to load image: <path>`.
- Windows drive paths with forward slashes such as `C:/x/card.png` were parsed as a URI with scheme `C`. `BoxImage.stringToURI()` now converts any drive path to a `file:` URI, and `BoxImage.isWindowsDrivePath()` and `BoxImage.isURISource()` are available on the Java API.
- The `imageNew()` load error message printed `null` instead of the source that failed.

### Security

- BL-2767: Images are no longer decoded blindly. `imageNew()`, `imageReadBase64()`, the `image` component and the image cache check the declared width x height from the image header before allocating any pixels, and reject images over the new `maxPixels` module setting (default 50,000,000). The source size is also capped by the new `maxBytes` setting (default 50 MB) for files, URLs and Base64 data. `isImageFile()` now answers from the header alone, so it is much faster and returns `false` for images over the limits instead of decoding them. An `OutOfMemoryError` during decoding is rethrown as a `BoxRuntimeException`. Set either setting to `0` to disable that limit.

## [1.13.0] - 2026-10-19

### Added

- `drawText()` accepts a `file` key in its font attribute struct pointing at a `.ttf` or `.otf` font file, used instead of `font`. `ImageRegisterFont( path )` loads and registers a font file and returns its family name so it can be used as `font`. A missing, empty or invalid font file throws a clear error. Font resolution is a single code path shared with drawing, so any measurement built on it uses the same font.
- `ImageMeasureText( name, str [, attributeCollection] )` and the member function `measureText()` return the rendered `width`, `height`, `ascent`, `descent` and `leading` of a line of text, using the same font attribute struct and font resolution as `drawText()`. Use it to word wrap or shrink text to fit. A `wrapText` helper is intentionally not included; see the docs for a short wrapping recipe built on `measureText()`.
- `ImageSetDrawingGradient( name, x1, y1, x2, y2, colors [, fractions] )` and the member function `setDrawingGradient()` set a linear gradient as the paint for subsequent fills, strokes, lines and text. `setDrawingColor()` returns to a solid color. Invalid input (fewer than two colors, bad color, identical points, bad fractions) throws.

### Fixed

- Hex color strings were silently ignored: `setDrawingColor( "#FF00FF" )` kept the previous color (black on a fresh image) and `imageNew( "", 10, 10, "rgb", "#0b161b" )` gave a white background. Colors now accept `#RGB`, `#RRGGBB` and `#RRGGBBAA` (alpha last, `#` optional) in `setDrawingColor`, `setBackgroundColor`, `ImageNew`, `ImageAddBorder` and `<bx:image action="border">`. An unparseable color now throws instead of being ignored, and leaves the current color unchanged. Remember that a literal `#` must be written `##` in a BoxLang string.

## [1.12.0] - 2026-10-14

### Added

- `ImageQRCodeGenerate()` creates a QR code image from text. It takes `size`, `format`, `errorCorrection`, `quietZone`, `foreground`, `background`, `logo` and `logoScale`, returns a regular image so every other image function works on it, and is also available as the string member function `toQRCode()`. A logo forces error correction level `H`, and a logo that would make the code unreadable throws instead of returning a code that will not scan.
- `ImageQRCodeRead()` returns the text of a QR code in an image, or an empty string when there is none. It is also available as the image member function `readQRCode()`.
- `<bx:image action="qrcode">` and `<bx:image action="qrread">`, matching the existing `captcha` action for output and `name`, `destination` and `overwrite` handling.
- `BoxImage.generateQRCode()`, `BoxImage.readQRCode()` and `BoxImage.setFormat()` on the Java API.
- ZXing (`com.google.zxing:core` and `javase`) is now bundled for QR encoding and decoding.

## [1.11.0] - 2026-09-26

### Fixed

- `ImageReadBase64()` and `BoxImage.fromBase64()` always reported the image's format as the hardcoded default (`"jpg"`) regardless of what was actually decoded, because format detection only ever inspected `sourcePath`'s file extension - and a base64-decoded image never has a source path. `figureOutFormat()` now also consults the real file type detected from the decoded bytes themselves (via the same `com.drew.imaging.FileTypeDetector` magic-byte detection already used for file/URI-loaded images), so `getFormat()` correctly reports `"png"`, `"gif"`, `"webp"`, etc. for the actual decoded format instead of always falling back to `"jpg"`. This also makes format detection for `ImageRead()`/file-path loading robust against a source file whose extension doesn't match its real contents.

## [1.10.0] - 2026-09-02

### Fixed

- `ImageRead()` now uses the bundled pure-Java WebP reader, and the native WebP writer now includes an Apple Silicon binary. WebP reading and writing are both supported on Apple Silicon.

## [1.9.0] - 2026-08-22

### Fixed

- `ImageIO`'s WebP writer/reader (`webp-imageio`, `imageio-webp`, bundled in this module's own `libs/`) was never discovered when this module ran inside a host that gives it its own isolated `ClassLoader` (e.g. BoxLang's own per-module `ClassLoader` - see `ModuleConfig.bx`'s own docblock). `javax.imageio.ImageIO`'s static plugin registry is built once, lazily, using whichever thread's context classloader is active the very first time _anything_ in the whole JVM process touches `ImageIO` - which may not be this module's own classloader at all, and is never rescanned automatically afterward. `BoxImage`'s own static initializer now explicitly forces a rescan (`ImageIO.scanForPlugins()`) using its own classloader, so the bundled WebP plugins are always found regardless of load order or which classloader first touched `ImageIO`. Previously, `.write("*.webp")` could fail with `"No suitable ImageIO writer found for format: webp"` even though the writer was right there on this module's own classpath.

## [1.8.0] - 2026-07-25

### Fixed

- `ImageReadBase64()` and `BoxImage.fromBase64()` now accept data URIs with a `data:image/<format>;base64,` prefix, matching the output format produced by `ImageWriteBase64()` and `ImageService.writeImageToBrowser()`.

## [1.7.0] - 2026-06-01

### Added

- WebP image format support for reading and writing via the `org.sejda.imageio:webp-imageio` ImageIO plugin. All BIFs that read or write images (`ImageRead`, `ImageWrite`, `ImageWriteBase64`, `ImageReadBase64`, `IsImageFile`) now handle WebP natively.
- GIF image format support for reading and writing. Java's built-in ImageIO GIF codec is now fully exposed through `ImageRead`, `ImageWrite`, and `ImageWriteBase64`.
- BMP image format support for reading and writing, with automatic ARGB→RGB conversion on write (BMP does not support alpha channels).
- TIFF image format support for reading and writing via Java 9+ built-in ImageIO plugin.
- `GetReadableImageFormats()` and `GetWriteableImageFormats()` now include `webp`, `gif`, `bmp`, and `tiff` in their results.

### Fixed

- `ImageWrite` and `img.write(path)` were hardcoded to always produce PNG data regardless of the destination file extension. Writing to `.jpg`, `.webp`, or any non-PNG path now correctly encodes in the target format.
- Writing an image with an alpha channel to JPEG or BMP no longer fails — the image is automatically composited onto a white background before encoding, since these formats do not support transparency.

### Updated

- Replaced `org.apache.commons.imaging.Imaging.writeImage()` with `javax.imageio.ImageIO.write()` as the underlying write mechanism, enabling format detection from the file extension and support for any registered ImageIO plugin (JPG, PNG, WebP, GIF, BMP, TIFF).
- Added `com.twelvemonkeys.imageio:imageio-webp` as a pure-Java WebP reader, ensuring WebP reading works cross-platform including macOS ARM64 (Apple Silicon). WebP writing still requires the native `webp-imageio` library which supports Linux and Intel macOS; on unsupported platforms a clear `BoxRuntimeException` is thrown instead of a raw `UnsatisfiedLinkError`.

## [1.6.0] - 2026-05-25

### Added

- `ImageGenerateCaptcha( height, width, text [, difficulty [, fonts [, fontSize]]] )` BIF for generating CAPTCHA images with configurable dimensions, font size, difficulty level (`low`/`medium`/`high`), and font list. Argument order is ColdFusion-compatible.
- `<bx:image action="captcha">` component support with `text`, `width`, `height`, `fontSize`, `difficulty`, `fonts`, `destination`, `overwrite`, and `name` attributes. When neither `name` nor `destination` is specified, the image is automatically streamed to the browser.

### Fixed

- javaxt.com has been down for weeks, moving to single compiled jar and looking for alternatives.
- `ModuleConfig.bx` version was not dynamic.

## [1.5.0] - 2026-02-18

- BLMODULES-139 Update writeToBrowser to accept format attribute
- BLMODULES-138 Improve base64 generation and auto detect format

## [1.4.0] - 2025-11-12

### Added

- Updated all GitHub actions to latest according to templates
- Updated templates to latest module template
- Bump javaxt:javaxt-core from 2.1.9 to 2.1.11
- Generate AI Instructions
- Dependabot updates
- Updated Gradle wrapper to 8.14.1
- Updated gradle build to latest module template
- Added documentation to classes

### Changed

- All tests to inherit from BaseIntegrationTest for consistency
- Refactored internal classes into functional packaging
- Rewrote the ImageDrawTextTest to use more reliable image size assertions and work on all Operating Systems

### Fixed

- Resource leak when reading images into the input stream and not closing it.
- Added jaxt library to gradle dependencies
- Fixed writing of images to directories that don't exist. Now creates parent directories as needed.
- image.scaleToFit() now works with a single value and more.
- write() now works with no provided path, uses internally read source path.

## [1.3.2] - 2025-07-25

### Changed

- Removed logging from ImageService startup/shutdown

## [1.3.1] - 2025-07-24

### Changed

- Version bump maintenance release

## [1.3.0] - 2025-07-23

### Fixed

- BL-1216 Fix ImageScaleToFit BIF
- BL-1217 Fix invoking resize as a member function

## [1.1.0] - 2025-02-13

## [1.0.1] - 2024-06-27

## [1.0.0] => 2024-APR-05

- First iteration of this module

[unreleased]: https://github.com/ortus-boxlang/bx-image/compare/v1.19.0...HEAD
[1.19.0]: https://github.com/ortus-boxlang/bx-image/compare/v1.18.0...v1.19.0
[1.18.0]: https://github.com/ortus-boxlang/bx-image/compare/v1.17.0...v1.18.0
[1.17.0]: https://github.com/ortus-boxlang/bx-image/compare/v1.16.0...v1.17.0
[1.16.0]: https://github.com/ortus-boxlang/bx-image/compare/v1.15.0...v1.16.0
[1.15.0]: https://github.com/ortus-boxlang/bx-image/compare/v1.14.0...v1.15.0
[1.14.0]: https://github.com/ortus-boxlang/bx-image/compare/v1.13.0...v1.14.0
[1.13.0]: https://github.com/ortus-boxlang/bx-image/compare/v1.12.0...v1.13.0
[1.12.0]: https://github.com/ortus-boxlang/bx-image/compare/v1.11.0...v1.12.0
[1.11.0]: https://github.com/ortus-boxlang/bx-image/compare/v1.10.0...v1.11.0
[1.10.0]: https://github.com/ortus-boxlang/bx-image/compare/v1.9.0...v1.10.0
[1.9.0]: https://github.com/ortus-boxlang/bx-image/compare/v1.8.0...v1.9.0
[1.8.0]: https://github.com/ortus-boxlang/bx-image/compare/v1.7.0...v1.8.0
[1.7.0]: https://github.com/ortus-boxlang/bx-image/compare/v1.6.0...v1.7.0
[1.6.0]: https://github.com/ortus-boxlang/bx-image/compare/v1.5.0...v1.6.0
[1.5.0]: https://github.com/ortus-boxlang/bx-image/compare/v1.4.0...v1.5.0
[1.4.0]: https://github.com/ortus-boxlang/bx-image/compare/v1.3.2...v1.4.0
[1.3.2]: https://github.com/ortus-boxlang/bx-image/compare/v1.3.1...v1.3.2
[1.3.1]: https://github.com/ortus-boxlang/bx-image/compare/v1.3.0...v1.3.1
[1.3.0]: https://github.com/ortus-boxlang/bx-image/compare/v1.1.0...v1.3.0
[1.1.0]: https://github.com/ortus-boxlang/bx-image/compare/v1.0.1...v1.1.0
[1.0.1]: https://github.com/ortus-boxlang/bx-image/compare/v1.0.1...v1.0.1
[1.0.0]: https://github.com/ortus-boxlang/bx-image/compare/c673f34388fa8707a7811ce7789da0686e2f0bd5...v1.0.0
