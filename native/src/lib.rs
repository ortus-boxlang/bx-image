//! MatchBox backend for bx-image: reads PNG, JPEG, GIF, WebP and SVG into RGBA pixels and
//! implements the portable subset of the bx-image API. The JVM implementation ships in the
//! same bx-image package; this plugin is selected only when the module runs on MatchBox.
//!
//! Every function, public or private, carries a doc comment; `cargo clippy` checks it.
#![warn(missing_docs, clippy::missing_docs_in_private_items)]
use base64::{
    Engine, alphabet,
    engine::{DecodePaddingMode, GeneralPurpose, GeneralPurposeConfig},
};
use matchbox_plugin_sdk::*;
use resvg::{tiny_skia, usvg};
use std::{
    ffi::c_void,
    io::{Read, Write},
    path::Path,
    sync::{Arc, LazyLock, OnceLock},
};

/// Type identifier of the native image object, checked by the host on every `object_data` call.
const IMAGE: &str = "bx-image.image.v1";
/// Member functions of the image object, mapped to the BoxLang functions that implement them.
const METHODS: &str = r#"{"info":"imageInfo","resize":"imageResize","grayScale":"imageGrayScale","greyScale":"imageGrayScale","getPixels":"imageGetPixels","write":"imageWrite"}"#;
/// Largest side accepted for blank images and SVG rendering.
const MAX_SIDE: u32 = 16384;
/// Size of both sides of an SVG that declares neither a viewBox nor a width and height.
const SVG_DEFAULT_SIZE: u32 = 512;
/// Largest pixel count accepted for any image (256 megapixels, 1 GiB of RGBA).
const MAX_PIXELS: u64 = 1 << 28;
/// Formats this backend reads, as reported by `getReadableImageFormats()`.
const READABLE_FORMATS: &[&str] = &["PNG", "JPEG", "JPG", "GIF", "WEBP", "SVG"];

/// An image held by the VM. Pixels are straight (not premultiplied) RGBA, row-major.
#[derive(Clone)]
struct Image {
    /// Width in pixels.
    width: u32,
    /// Height in pixels.
    height: u32,
    /// `width * height * 4` bytes: red, green, blue, alpha for each pixel, rows top to bottom.
    pixels: Vec<u8>,
    /// Set when the image was read from SVG, so a resize redraws it sharply.
    svg: Option<Arc<usvg::Tree>>,
    /// Grayscale is reapplied after an SVG redraw.
    gray: bool,
    /// The path the image was read from, reported by `imageInfo().source`; `None` for blank images.
    source: Option<String>,
    /// Detected raster format, absent for blank images and SVG.
    format: Option<image::ImageFormat>,
}
impl std::fmt::Debug for Image {
    /// Summarises the image without dumping its pixels, for test failure messages.
    ///
    /// # Arguments
    /// * `self` - the image to describe
    /// * `f` - the formatter to write to
    ///
    /// # Returns
    /// The formatter's result.
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(
            f,
            "Image({}x{}, svg={}, gray={})",
            self.width,
            self.height,
            self.svg.is_some(),
            self.gray
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Pure image operations (unit-tested without a host)
// ---------------------------------------------------------------------------------------------

/// Checks that `width` x `height` is a usable image size.
///
/// # Arguments
/// * `width` - width in pixels
/// * `height` - height in pixels
///
/// # Returns
/// `Ok(())` when the size is usable.
///
/// # Errors
/// When a side is 0 or over [`MAX_SIDE`], or the pixel count is over [`MAX_PIXELS`].
fn check_size(width: u32, height: u32) -> Result<(), String> {
    if width == 0 || height == 0 || width > MAX_SIDE || height > MAX_SIDE {
        return Err(format!(
            "Image dimensions must be between 1 and {MAX_SIDE} pixels"
        ));
    }
    if width as u64 * height as u64 > MAX_PIXELS {
        return Err("Image is too large".into());
    }
    Ok(())
}

/// Allocates a `width` x `height` image filled with one RGBA color.
///
/// # Arguments
/// * `width` - width in pixels
/// * `height` - height in pixels
/// * `rgba` - the fill color as `[r, g, b, a]`
///
/// # Returns
/// `width * height * 4` bytes of RGBA, every pixel set to `rgba`.
///
/// # Errors
/// When the size fails [`check_size`] or the memory cannot be reserved.
fn alloc_pixels(width: u32, height: u32, rgba: [u8; 4]) -> Result<Vec<u8>, String> {
    check_size(width, height)?;
    let len = width as usize * height as usize * 4;
    let mut pixels = Vec::new();
    pixels
        .try_reserve_exact(len)
        .map_err(|_| "Unable to allocate image pixels")?;
    for _ in 0..width as usize * height as usize {
        pixels.extend_from_slice(&rgba);
    }
    Ok(pixels)
}

/// Brightness of a pixel from 0 to 255, ignoring alpha: `(77r + 150g + 29b + 128) >> 8`.
///
/// Same integer weights as Java2D's RGB to `TYPE_BYTE_GRAY` conversion, so both backends agree.
///
/// # Arguments
/// * `r` - red, 0 to 255
/// * `g` - green, 0 to 255
/// * `b` - blue, 0 to 255
///
/// # Returns
/// The gray level, 0 to 255.
fn luma(r: u8, g: u8, b: u8) -> u8 {
    ((77 * r as u32 + 150 * g as u32 + 29 * b as u32 + 128) >> 8) as u8
}

/// Converts RGBA pixels to gray in place, using [`luma`].
///
/// Like the JVM's `TYPE_BYTE_GRAY` result: composited onto black and fully opaque.
///
/// # Arguments
/// * `pixels` - RGBA bytes, changed in place
fn gray_in_place(pixels: &mut [u8]) {
    for px in pixels.chunks_exact_mut(4) {
        let a = px[3] as u32;
        let over_black = |c: u8| ((c as u32 * a + 127) / 255) as u8;
        let v = luma(over_black(px[0]), over_black(px[1]), over_black(px[2]));
        px.copy_from_slice(&[v, v, v, 255]);
    }
}

/// Parses a color for a blank image: `#RRGGBB` (the `#` is optional) or a basic color name.
///
/// # Arguments
/// * `color` - the color: `#RRGGBB`, `RRGGBB` or a name such as `black`; case and surrounding spaces do not matter
///
/// # Returns
/// The color as `[r, g, b, 255]`.
///
/// # Errors
/// When the color is neither a 6-digit hex value nor a supported name.
fn parse_color(color: &str) -> Result<[u8; 4], String> {
    let c = color.trim().to_ascii_lowercase();
    let named = match c.as_str() {
        "black" => Some([0, 0, 0]),
        "white" => Some([255, 255, 255]),
        "red" => Some([255, 0, 0]),
        "green" => Some([0, 255, 0]),
        "blue" => Some([0, 0, 255]),
        "gray" | "grey" => Some([128, 128, 128]),
        "yellow" => Some([255, 255, 0]),
        "cyan" => Some([0, 255, 255]),
        "magenta" => Some([255, 0, 255]),
        _ => None,
    };
    if let Some([r, g, b]) = named {
        return Ok([r, g, b, 255]);
    }
    let hex = c.strip_prefix('#').unwrap_or(&c);
    if hex.len() == 6 && hex.bytes().all(|b| b.is_ascii_hexdigit()) {
        let v = u32::from_str_radix(hex, 16).map_err(|e| e.to_string())?;
        return Ok([(v >> 16) as u8, (v >> 8) as u8, v as u8, 255]);
    }
    Err(format!(
        "Unsupported color '{color}': use a hex value (#RRGGBB) or black, white, red, green, blue, gray, yellow, cyan or magenta"
    ))
}

/// Creates a blank image for `imageNew( "", width, height, imageType, color )`.
///
/// `image_type` is `rgb`, `argb` or `grayscale`; a grayscale image is filled with the gray of `color`.
///
/// # Arguments
/// * `width` - width in pixels
/// * `height` - height in pixels
/// * `image_type` - `rgb`, `argb` or `grayscale`, in any case
/// * `color` - the fill color, as accepted by [`parse_color`]
///
/// # Returns
/// The new image, with no source and no SVG tree.
///
/// # Errors
/// When the type or color is not supported, or the size fails [`check_size`].
fn blank(width: u32, height: u32, image_type: &str, color: &str) -> Result<Image, String> {
    let rgba = parse_color(color)?;
    let image_type = image_type.to_ascii_lowercase();
    if !matches!(image_type.as_str(), "rgb" | "argb" | "grayscale") {
        return Err(format!(
            "Unsupported imageType '{image_type}': use rgb, argb or grayscale"
        ));
    }
    let mut pixels = alloc_pixels(width, height, rgba)?;
    let gray = image_type == "grayscale";
    if gray {
        gray_in_place(&mut pixels);
    }
    Ok(Image {
        width,
        height,
        pixels,
        svg: None,
        gray,
        source: None,
        format: None,
    })
}

/// Whether `data` should be read as SVG: by the `.svg` or `.svgz` extension of `path`, or by an
/// `<svg` element in the first 1024 bytes.
///
/// # Arguments
/// * `path` - the file path, used for its extension
/// * `data` - the file contents
///
/// # Returns
/// `true` when the data should be parsed as SVG.
fn looks_like_svg(path: &str, data: &[u8]) -> bool {
    let ext = Path::new(path)
        .extension()
        .and_then(|e| e.to_str())
        .map(|e| e.to_ascii_lowercase());
    if matches!(ext.as_deref(), Some("svg" | "svgz")) {
        return true;
    }
    if data.starts_with(&[0x1f, 0x8b]) {
        return false; // gzip without an .svgz name: leave to the raster decoders
    }
    let head = &data[..data.len().min(1024)];
    let text = String::from_utf8_lossy(head);
    let text = text.trim_start_matches('\u{feff}').trim_start();
    text.starts_with("<svg") || (text.starts_with('<') && text.contains("<svg"))
}

/// System fonts for SVG text, loaded when text first needs one and shared by every SVG read
/// afterwards.
static FONTS: LazyLock<usvg::FontdbResolver> = LazyLock::new(usvg::FontdbResolver::system);

/// Size an SVG renders at when no size is asked for, the same rule as the JVM backend: its own size
/// when the root declares a viewBox or an absolute width and height, otherwise 512 x 512.
///
/// # Arguments
/// * `data` - the SVG source, read for the root element's `viewBox`, `width` and `height`
/// * `tree` - the parsed SVG, giving its size
///
/// # Returns
/// The size as `(width, height)` in pixels, each at least 1.
fn svg_intrinsic_size(data: &[u8], tree: &usvg::Tree) -> (u32, u32) {
    let declared = std::str::from_utf8(data)
        .ok()
        .and_then(|text| usvg::roxmltree::Document::parse(text.trim_start_matches('\u{feff}')).ok())
        .map(|doc| {
            let root = doc.root_element();
            let absolute = |name| {
                root.attribute(name)
                    .is_some_and(|v: &str| !v.is_empty() && !v.contains('%'))
            };
            root.attribute("viewBox").is_some() || (absolute("width") && absolute("height"))
        })
        // Compressed or unusual documents: trust the parsed size
        .unwrap_or(true);
    if !declared {
        return (SVG_DEFAULT_SIZE, SVG_DEFAULT_SIZE);
    }
    let size = tree.size();
    (
        (size.width().ceil() as u32).max(1),
        (size.height().ceil() as u32).max(1),
    )
}

/// Draws the SVG at `width` x `height` and returns straight RGBA pixels. `fit` keeps its aspect ratio, centred in the box;
/// otherwise it is stretched to fill it.
///
/// # Arguments
/// * `tree` - the parsed SVG
/// * `width` - target width in pixels
/// * `height` - target height in pixels
/// * `fit` - `true` to keep the aspect ratio and centre the drawing, `false` to stretch it
///
/// # Returns
/// `width * height * 4` bytes of straight RGBA; uncovered areas are transparent.
///
/// # Errors
/// When the size fails [`check_size`] or the pixels cannot be allocated.
fn render_svg(tree: &usvg::Tree, width: u32, height: u32, fit: bool) -> Result<Vec<u8>, String> {
    check_size(width, height)?;
    let mut pixmap =
        tiny_skia::Pixmap::new(width, height).ok_or("Unable to allocate image pixels")?;
    let size = tree.size();
    let (sx, sy) = (width as f32 / size.width(), height as f32 / size.height());
    let transform = if fit {
        let scale = sx.min(sy);
        tiny_skia::Transform::from_scale(scale, scale).post_translate(
            (width as f32 - size.width() * scale) / 2.0,
            (height as f32 - size.height() * scale) / 2.0,
        )
    } else {
        tiny_skia::Transform::from_scale(sx, sy)
    };
    resvg::render(tree, transform, &mut pixmap.as_mut());
    let mut pixels = Vec::new();
    pixels
        .try_reserve_exact(width as usize * height as usize * 4)
        .map_err(|_| "Unable to allocate image pixels")?;
    for px in pixmap.pixels() {
        let c = px.demultiply();
        pixels.extend_from_slice(&[c.red(), c.green(), c.blue(), c.alpha()]);
    }
    Ok(pixels)
}

/// Decodes image bytes. SVG (see [`looks_like_svg`]) is parsed with usvg and drawn at its intrinsic
/// size, keeping the tree for later redraws; anything else goes to the `image` crate's PNG, JPEG,
/// GIF and WebP decoders. `path` is only used for format detection and as the image's source.
///
/// # Arguments
/// * `path` - where the bytes came from, for format detection and the image's source
/// * `data` - the encoded image
///
/// # Returns
/// The decoded image, with its SVG tree kept when it was SVG.
///
/// # Errors
/// When the SVG is malformed, the format is not recognised, decoding fails, or the size is too large.
#[cfg(test)]
fn decode(path: &str, data: &[u8]) -> Result<Image, String> {
    decode_limited(path, data, MAX_PIXELS, &[])
}

/// Decodes with a pixel ceiling and optional format allowlist, checking dimensions before decoding.
///
/// # Errors
/// Returns format, size, allocation or decoding errors before publishing any pixels.
fn decode_limited(
    path: &str,
    data: &[u8],
    max_pixels: u64,
    formats: &[String],
) -> Result<Image, String> {
    let allowed = |format: &str| formats.is_empty() || formats.iter().any(|s| s == format);
    if looks_like_svg(path, data) {
        if !allowed("SVG") {
            return Err("SVG is not an allowed input format".into());
        }
        let resolvers = usvg::Resolvers {
            font: &*FONTS,
            ..usvg::Resolvers::default()
        };
        let tree = usvg::Tree::from_data(data, &usvg::Options::default(), &resolvers)
            .map_err(|e| format!("invalid SVG: {e}"))?;
        let (width, height) = svg_intrinsic_size(data, &tree);
        if width as u64 * height as u64 > max_pixels {
            return Err("Image exceeds pixel limit".into());
        }
        let pixels = render_svg(&tree, width, height, false)?;
        return Ok(Image {
            width,
            height,
            pixels,
            svg: Some(Arc::new(tree)),
            gray: false,
            source: Some(path.into()),
            format: None,
        });
    }
    let format = image::guess_format(data)
        .map_err(|_| "unrecognized or unsupported image format".to_string())?;
    if !allowed(format_name(format)) {
        return Err("Image format is not allowed".into());
    }
    let (width, height) = image::ImageReader::with_format(std::io::Cursor::new(data), format)
        .into_dimensions()
        .map_err(|e| e.to_string())?;
    check_size(width, height)?;
    if width as u64 * height as u64 > max_pixels {
        return Err("Image exceeds pixel limit".into());
    }
    let mut reader = image::ImageReader::with_format(std::io::Cursor::new(data), format);
    let mut limits = image::Limits::default();
    limits.max_image_width = Some(MAX_SIDE);
    limits.max_image_height = Some(MAX_SIDE);
    limits.max_alloc = Some(
        max_pixels
            .saturating_mul(8)
            .saturating_add(16 * 1024 * 1024),
    );
    reader.limits(limits);
    let rgba = reader.decode().map_err(|e| e.to_string())?.to_rgba8();
    let (width, height) = rgba.dimensions();
    check_size(width, height)?;
    Ok(Image {
        width,
        height,
        pixels: rgba.into_raw(),
        svg: None,
        gray: false,
        source: Some(path.into()),
        format: Some(format),
    })
}

/// Returns a stable name for a detected raster format.
fn format_name(format: image::ImageFormat) -> &'static str {
    match format {
        image::ImageFormat::Png => "PNG",
        image::ImageFormat::Jpeg => "JPEG",
        image::ImageFormat::Gif => "GIF",
        image::ImageFormat::WebP => "WEBP",
        _ => "OTHER",
    }
}

/// Reads a positive integer environment limit, failing closed for invalid configuration.
///
/// # Errors
/// Returns an error for non-Unicode, zero or non-integer settings.
fn read_limit(name: &str, default: u64) -> Result<u64, String> {
    match std::env::var(name) {
        Ok(text) => text
            .parse::<u64>()
            .ok()
            .filter(|n| *n > 0)
            .ok_or_else(|| format!("{name} must be a positive integer")),
        Err(std::env::VarError::NotPresent) => Ok(default),
        Err(_) => Err(format!("{name} must be a positive integer")),
    }
}

/// Makes Unix file opens nonblocking and optionally refuses final-component symlinks.
///
/// `BX_IMAGE_NO_SYMLINKS=1` is intended for services publishing untrusted artifacts.
/// It does not prevent ancestor-directory replacement or constitute a filesystem sandbox.
///
/// # Errors
/// Returns an error for invalid settings or an unsupported requested no-follow policy.
fn safe_open_options(options: &mut std::fs::OpenOptions) -> Result<(), String> {
    let no_symlinks = match std::env::var("BX_IMAGE_NO_SYMLINKS").as_deref() {
        Ok("1" | "true") => true,
        Ok("0" | "false") | Err(std::env::VarError::NotPresent) => false,
        _ => return Err("BX_IMAGE_NO_SYMLINKS must be 0, 1, false or true".into()),
    };
    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        options.custom_flags(libc::O_NONBLOCK | if no_symlinks { libc::O_NOFOLLOW } else { 0 });
    }
    #[cfg(not(unix))]
    if no_symlinks {
        return Err("BX_IMAGE_NO_SYMLINKS requires Unix".into());
    }
    Ok(())
}

/// Writes straight RGBA pixels as PNG without copying source metadata or SVG data.
///
/// # Errors
/// Returns an error for unsupported paths, non-regular output or encoder/I/O failure.
fn write_png(image: &Image, path: &str) -> Result<(), String> {
    use image::ImageEncoder;
    if !Path::new(path)
        .extension()
        .is_some_and(|e| e.eq_ignore_ascii_case("png"))
    {
        return Err("The MatchBox backend writes PNG only; use a .png destination".into());
    }
    let mut options = std::fs::OpenOptions::new();
    options.write(true).create(true);
    safe_open_options(&mut options)?;
    let mut output = options.open(path).map_err(|e| e.to_string())?;
    if !output.metadata().map_err(|e| e.to_string())?.is_file() {
        return Err("Output must be a regular file".into());
    }
    output.set_len(0).map_err(|e| e.to_string())?;
    image::codecs::png::PngEncoder::new(&mut output)
        .write_image(
            &image.pixels,
            image.width,
            image.height,
            image::ExtendedColorType::Rgba8,
        )
        .map_err(|e| e.to_string())?;
    output.flush().map_err(|e| e.to_string())
}

/// The limits on encoded input, read from the environment.
struct InputPolicy {
    /// Largest encoded size in bytes.
    max_bytes: u64,
    /// Largest pixel count.
    max_pixels: u64,
    /// Allowed input formats, upper case; empty allows all.
    formats: Vec<String>,
}

/// Reads the native input policy from the `BX_IMAGE_*` environment variables.
///
/// # Errors
/// When a limit is not a positive number.
fn input_policy() -> Result<InputPolicy, String> {
    Ok(InputPolicy {
        max_bytes: read_limit("BX_IMAGE_MAX_BYTES", 64 * 1024 * 1024)?,
        max_pixels: read_limit("BX_IMAGE_MAX_PIXELS", MAX_PIXELS)?.min(MAX_PIXELS),
        formats: std::env::var("BX_IMAGE_READ_FORMATS")
            .unwrap_or_default()
            .split(',')
            .filter(|s| !s.trim().is_empty())
            .map(|s| s.trim().to_ascii_uppercase())
            .collect(),
    })
}

/// Decodes encoded image bytes held in memory, under the input policy. The image has no source path.
///
/// # Errors
/// When the data is empty, over a limit or not a readable image.
fn decode_bytes(data: &[u8]) -> Result<Image, String> {
    let policy = input_policy()?;
    if data.is_empty() || data.len() as u64 > policy.max_bytes {
        return Err("Input must be image data within the byte limit".into());
    }
    let mut image = decode_limited("", data, policy.max_pixels, &policy.formats)?;
    image.source = None;
    Ok(image)
}

/// The bytes of a Base64 string or data URI, decoded as leniently about padding as the JVM.
///
/// # Errors
/// When the text is not Base64.
fn base64_bytes(text: &str) -> Result<Vec<u8>, String> {
    let encoded = match text.split_once(',') {
        Some((head, tail)) if head.starts_with("data:") => tail,
        _ => text,
    };
    let engine = GeneralPurpose::new(
        &alphabet::STANDARD,
        GeneralPurposeConfig::new().with_decode_padding_mode(DecodePaddingMode::Indifferent),
    );
    engine.decode(encoded).map_err(|e| e.to_string())
}

/// Reads and decodes a local image file for `imageRead( path )` and `imageNew( path )`.
/// A `file://` prefix is accepted.
///
/// # Arguments
/// * `path` - a local file path, optionally prefixed with `file://`
///
/// # Returns
/// The decoded image.
///
/// # Errors
/// Every error starts with `Unable to load image: <path>`: an empty path, a URL, a file that cannot
/// be read, or anything [`decode`] rejects.
fn read(path: &str) -> Result<Image, String> {
    let fail = |reason: String| format!("Unable to load image: {path}: {reason}");
    if path.trim().is_empty() {
        return Err("Unable to load image: the path is empty".into());
    }
    let lower = path.to_ascii_lowercase();
    if lower.starts_with("http://") || lower.starts_with("https://") {
        return Err(fail(
            "URLs are not supported by the MatchBox backend; read a local file".into(),
        ));
    }
    let file = path.strip_prefix("file://").unwrap_or(path);
    let InputPolicy {
        max_bytes,
        max_pixels,
        formats,
    } = input_policy()?;
    let mut options = std::fs::OpenOptions::new();
    options.read(true);
    safe_open_options(&mut options)?;
    let input = options.open(file).map_err(|e| fail(e.to_string()))?;
    let metadata = input.metadata().map_err(|e| fail(e.to_string()))?;
    if !metadata.is_file() || metadata.len() == 0 || metadata.len() > max_bytes {
        return Err(fail(
            "Input must be a regular image file within the byte limit".into(),
        ));
    }
    let mut data = Vec::new();
    input
        .take(max_bytes.saturating_add(1))
        .read_to_end(&mut data)
        .map_err(|e| fail(e.to_string()))?;
    if data.len() as u64 > max_bytes {
        return Err(fail("Image exceeds byte limit".into()));
    }
    decode_limited(path, &data, max_pixels, &formats).map_err(fail)
}

/// `imageRead( path, [width], [height] )`: an SVG is drawn straight at the asked size (fitted and
/// centred when both are given), other formats are decoded and then resized.
///
/// # Arguments
/// * `path` - a local file path, optionally prefixed with `file://`
/// * `width` - the width to read at, or `None`
/// * `height` - the height to read at, or `None`
///
/// # Returns
/// The image at the asked size, or at its own size when neither side is given.
///
/// # Errors
/// What [`read`] returns, or a resize error, prefixed with `Unable to load image: <path>`.
fn read_sized(path: &str, width: Option<u32>, height: Option<u32>) -> Result<Image, String> {
    let mut image = read(path)?;
    if width.is_none() && height.is_none() {
        return Ok(image);
    }
    let fail = |reason: String| format!("Unable to load image: {path}: {reason}");
    match (&image.svg, width, height) {
        (Some(tree), Some(w), Some(h)) => {
            let pixels = render_svg(tree, w, h, true).map_err(fail)?;
            image.width = w;
            image.height = h;
            image.pixels = pixels;
        }
        _ => resize(&mut image, width, height, "bilinear").map_err(fail)?,
    }
    Ok(image)
}

/// Resolves the target size; `None` keeps the aspect ratio from the other side.
///
/// # Arguments
/// * `image` - the image, for its current size
/// * `width` - the new width, or `None` to keep the aspect ratio
/// * `height` - the new height, or `None` to keep the aspect ratio
///
/// # Returns
/// The size as `(width, height)` in pixels, each at least 1.
///
/// # Errors
/// When both sides are `None`.
fn target_size(
    image: &Image,
    width: Option<u32>,
    height: Option<u32>,
) -> Result<(u32, u32), String> {
    let scale = |known: u32, from: u32, to: u32| {
        ((known as f64 * to as f64 / from as f64).round() as u32).max(1)
    };
    match (width, height) {
        (Some(w), Some(h)) => Ok((w, h)),
        (Some(w), None) => Ok((w, scale(w, image.width, image.height))),
        (None, Some(h)) => Ok((scale(h, image.height, image.width), h)),
        (None, None) => Err("imageResize needs a width or a height".into()),
    }
}

/// Resizes the image in place for `imageResize()` and `.resize()`.
///
/// An image read from SVG is redrawn at the new size, then grayscale is reapplied if it was set.
/// Other images are resampled: `bilinear` (default), `bicubic`, `nearest` or `lanczos`.
///
/// # Arguments
/// * `image` - the image, changed in place
/// * `width` - the new width, or `None` to keep the aspect ratio from `height`
/// * `height` - the new height, or `None` to keep the aspect ratio from `width`
/// * `interpolation` - `bilinear` (or blank), `bicubic`, `nearest` or `lanczos`, in any case; ignored for SVG
///
/// # Returns
/// `Ok(())` once the image has its new size.
///
/// # Errors
/// When neither side is given, the size fails [`check_size`], or the interpolation is unknown.
fn resize(
    image: &mut Image,
    width: Option<u32>,
    height: Option<u32>,
    interpolation: &str,
) -> Result<(), String> {
    let (width, height) = target_size(image, width, height)?;
    check_size(width, height)?;
    let pixels = if let Some(tree) = &image.svg {
        let mut pixels = render_svg(tree, width, height, false)?;
        if image.gray {
            gray_in_place(&mut pixels);
        }
        pixels
    } else {
        use image::imageops::FilterType;
        let filter = match interpolation.to_ascii_lowercase().as_str() {
            "nearest" | "nearestneighbor" => FilterType::Nearest,
            "bicubic" => FilterType::CatmullRom,
            "bilinear" | "" => FilterType::Triangle,
            "lanczos" | "highestquality" | "highquality" => FilterType::Lanczos3,
            other => {
                return Err(format!(
                    "Unsupported interpolation '{other}': use bilinear, bicubic, nearest or lanczos"
                ));
            }
        };
        let source = image::RgbaImage::from_raw(
            image.width,
            image.height,
            std::mem::take(&mut image.pixels),
        )
        .ok_or("Corrupt image pixels")?;
        image::imageops::resize(&source, width, height, filter).into_raw()
    };
    image.width = width;
    image.height = height;
    image.pixels = pixels;
    Ok(())
}

/// Converts the image to gray in place for `imageGrayScale()` and `.grayScale()`, and remembers it
/// so an SVG redraw stays gray.
///
/// # Arguments
/// * `image` - the image, changed in place
fn grayscale(image: &mut Image) {
    gray_in_place(&mut image.pixels);
    image.gray = true;
}

/// What `imageGetPixels()` returns for each pixel.
#[derive(Clone, Copy, PartialEq, Debug)]
enum PixelMode {
    /// A number from 0 to 255, from [`luma`].
    Luma,
    /// An array `[r, g, b, a]` of numbers from 0 to 255.
    Rgba,
}
/// Parses the `mode` argument of `imageGetPixels()`; blank means `luma`. Case does not matter.
///
/// # Arguments
/// * `mode` - `luma`, `rgba` or blank, in any case
///
/// # Returns
/// The parsed mode.
///
/// # Errors
/// When the mode is neither `luma` nor `rgba`.
fn pixel_mode(mode: &str) -> Result<PixelMode, String> {
    match mode.to_ascii_lowercase().as_str() {
        "" | "luma" => Ok(PixelMode::Luma),
        "rgba" => Ok(PixelMode::Rgba),
        other => Err(format!(
            "Unsupported pixel mode '{other}': use luma or rgba"
        )),
    }
}

// ---------------------------------------------------------------------------------------------
// Host bindings
// ---------------------------------------------------------------------------------------------

/// The host's `matchbox.types.v1` table, stored by [`matchbox_plugin_init_v1`].
static TYPES: OnceLock<&'static TypesV1> = OnceLock::new();
/// The host's `matchbox.collections.v1` table, stored by [`matchbox_plugin_init_v1`].
static COLLECTIONS: OnceLock<&'static CollectionsV1> = OnceLock::new();
/// The host's binary value capability, set once at initialisation.
static BYTES: OnceLock<&'static BytesV1> = OnceLock::new();

/// The binary value capability.
fn bytes() -> &'static BytesV1 {
    BYTES.get().expect("bytes capability initialised")
}
/// The types capability, for reading a value's kind.
///
/// # Returns
/// The host's types table.
///
/// # Panics
/// If called before [`matchbox_plugin_init_v1`], which the host never does.
fn types() -> &'static TypesV1 {
    TYPES.get().expect("types capability initialised")
}
/// The collections capability, for building arrays.
///
/// # Returns
/// The host's collections table.
///
/// # Panics
/// If called before [`matchbox_plugin_init_v1`], which the host never does.
fn collections() -> &'static CollectionsV1 {
    COLLECTIONS
        .get()
        .expect("collections capability initialised")
}

/// The image passed as argument `index`, borrowed mutably for this call.
/// The JVM also accepts a variable name; MatchBox needs the image.
///
/// # Arguments
/// * `call` - the current host invocation
/// * `index` - the 0-based argument position
///
/// # Returns
/// A mutable borrow of the image, valid for this call.
///
/// # Errors
/// When the argument is missing, a string, or any value other than a bx-image image.
///
/// # Safety
/// `call` must be the live host invocation, and the returned borrow must not outlive it or overlap
/// another borrow of the same image.
unsafe fn image_arg<'a>(call: &Call<'_>, index: usize) -> Result<&'a mut Image, String> {
    let value = call.argument(index)?;
    // Check the kind first: object_data on a non-object raises a host error.
    match call.kind(types(), value)? {
        Kind::Other => {
            let data = unsafe { call.object_data(value, IMAGE) }?;
            Ok(unsafe { data.cast::<Image>().as_mut() })
        }
        Kind::String => Err(
            "Pass the image itself: the MatchBox backend does not look images up by variable name"
                .into(),
        ),
        _ => Err("Expected an image".into()),
    }
}

/// Reads a width or height argument. Null, blank or 0 returns `None`, meaning "keep the aspect
/// ratio"; numbers and numeric strings are rounded.
///
/// # Arguments
/// * `call` - the current host invocation
/// * `value` - the argument value
///
/// # Returns
/// The size in pixels, or `None` to keep the aspect ratio.
///
/// # Errors
/// When the value is not a number or numeric string, or is negative, infinite or over [`MAX_SIDE`].
fn optional_dimension(call: &Call<'_>, value: Value) -> Result<Option<u32>, String> {
    let number = match call.kind(types(), value)? {
        Kind::Null => return Ok(None),
        Kind::Number => call.number(value)?,
        Kind::String => {
            let text = call.string(value)?;
            let text = text.trim();
            if text.is_empty() {
                return Ok(None);
            }
            text.parse::<f64>()
                .map_err(|_| format!("Invalid dimension '{text}'"))?
        }
        _ => return Err("Image dimensions must be numbers".into()),
    };
    if !number.is_finite() || number < 0.0 || number > MAX_SIDE as f64 {
        return Err(format!("Image dimensions must be between 0 and {MAX_SIDE}"));
    }
    let rounded = number.round() as u32;
    Ok((rounded > 0).then_some(rounded))
}

/// Reads a string argument, or `default` when it is null.
///
/// # Arguments
/// * `call` - the current host invocation
/// * `value` - the argument value
/// * `default` - what to return when the value is null
///
/// # Returns
/// The string, or `default`.
///
/// # Errors
/// When the value is neither null nor a string.
fn string_or_default(call: &Call<'_>, value: Value, default: &str) -> Result<String, String> {
    match call.kind(types(), value)? {
        Kind::Null => Ok(default.into()),
        _ => call.string(value),
    }
}

/// Hands `image` to the host as a new bx-image object with the [`METHODS`] member functions.
/// If the host refuses it, the image is freed here.
///
/// # Arguments
/// * `call` - the current host invocation
/// * `image` - the image to hand over; the host owns it from now on
///
/// # Returns
/// The new BoxLang image value.
///
/// # Errors
/// When the host cannot create the object.
///
/// # Safety
/// `call` must be the live host invocation.
unsafe fn new_object(call: &Call<'_>, image: Image) -> Result<Value, String> {
    let data = Box::into_raw(Box::new(image)).cast();
    match unsafe { call.object_new(IMAGE, data, drop_image, METHODS) } {
        Ok(value) => Ok(value),
        Err(error) => {
            unsafe { drop_image(data) };
            Err(error)
        }
    }
}

/// Frees an image when the host collects its object.
///
/// # Arguments
/// * `data` - the image pointer the host is releasing
///
/// # Safety
/// `data` must be a pointer from [`new_object`], freed exactly once.
unsafe extern "C" fn drop_image(data: *mut c_void) {
    drop(unsafe { Box::from_raw(data.cast::<Image>()) });
}

/// Declares a host callback whose body returns `Result<Value, String>`. Doc comments written before
/// the name are kept on the generated function. Panics and errors become a BoxLang exception.
///
/// # Arguments
/// * `$(#[$meta])*` - doc comments and attributes for the generated function
/// * `$name` - the name of the generated function
/// * `$call` - the name the body uses for its [`Call`], built from the host's arguments
/// * `$body` - the block that implements the function, returning `Result<Value, String>`
///
/// Every generated function takes the host's invocation arguments, documented here once:
/// * `ctx` - the invocation context, passed back to every host call
/// * `api` - the host's `matchbox.values.v1` table
/// * `_data` - per-function data from registration; unused, every function registers none
/// * `args` - the BoxLang argument values, in the order the function declares them
/// * `len` - how many values `args` holds
/// * `out` - where the return value is written on success
///
/// # Returns
/// The generated function returns `0` when it wrote a value to `out`, and `1` when it raised an
/// error on the host.
macro_rules! bif {
    ($(#[$meta:meta])* $name:ident, |$call:ident| $body:block) => {
        $(#[$meta])*
        unsafe extern "C" fn $name(
            ctx: Context,
            api: *const ValuesV1,
            _data: *mut c_void,
            args: *const Value,
            len: usize,
            out: *mut Value,
        ) -> i32 {
            unsafe {
                guarded(ctx, api, out, || {
                    let $call = Call::new(ctx, api, args, len);
                    $body
                })
            }
        }
    };
}

bif!(
    /// `imageRead( path, [width], [height] )`: reads a local PNG, JPEG, GIF, WebP or SVG file,
    /// optionally at a size (see [`read_sized`]).
    ///
    /// # Arguments (BoxLang)
    /// * `path` - a local file path (BoxLang string)
    /// * `width` - optional width; blank, null or 0 keeps the aspect ratio
    /// * `height` - optional height; blank, null or 0 keeps the aspect ratio
    ///
    /// # Returns (BoxLang)
    /// A new image.
    image_read, |call| {
    let path = call.string(call.argument(0)?)?;
    let width = optional_dimension(&call, call.argument(1)?)?;
    let height = optional_dimension(&call, call.argument(2)?)?;
    new_object(&call, read_sized(&path, width, height)?)
});

bif!(
    /// `imageNew( [source], [width], [height], [imageType], [color] )`: copies an image, decodes
    /// binary data, reads a path, or with an empty `source` creates a blank image (see [`blank`]).
    ///
    /// # Arguments (BoxLang)
    /// * `source` - an image to copy, binary image data, a file path, or `""` (the default) for a blank image
    /// * `width` - blank image width, required for a blank image
    /// * `height` - blank image height, required for a blank image
    /// * `imageType` - `rgb` (default), `argb` or `grayscale`
    /// * `color` - fill color, `black` by default
    ///
    /// # Returns (BoxLang)
    /// A new image.
    image_new, |call| {
    let source = call.argument(0)?;
    let kind = call.kind(types(), source)?;
    if kind == Kind::Binary {
        let data = call.bytes(bytes(), source)?;
        let image = decode_bytes(&data)
            .map_err(|e| format!("Unable to load image from binary data: {e}"))?;
        return new_object(&call, image);
    }
    if kind == Kind::Other {
        let copy = image_arg(&call, 0)?.clone();
        return new_object(&call, copy);
    }
    let path = string_or_default(&call, source, "")?;
    if !path.is_empty() {
        return new_object(&call, read(&path)?);
    }
    let width = optional_dimension(&call, call.argument(1)?)?;
    let height = optional_dimension(&call, call.argument(2)?)?;
    let (Some(width), Some(height)) = (width, height) else {
        return Err("A blank image needs a width and a height of at least 1".into());
    };
    let image_type = string_or_default(&call, call.argument(3)?, "rgb")?;
    let color = string_or_default(&call, call.argument(4)?, "black")?;
    new_object(&call, blank(width, height, &image_type, &color)?)
});

bif!(
    /// `isImageData( [data] )`: whether binary data, a Base64 string or a data URI decodes to an
    /// image. Paths and URLs are never read, and bad input is `false`, not an error.
    ///
    /// # Arguments (BoxLang)
    /// * `data` - the binary data, Base64 string or data URI
    ///
    /// # Returns (BoxLang)
    /// A boolean.
    is_image_data, |call| {
    let value = call.argument(0)?;
    let data = match call.kind(types(), value)? {
        Kind::Binary => call.bytes(bytes(), value).ok(),
        Kind::String => base64_bytes(&call.string(value)?).ok(),
        _ => None,
    };
    call.bool_new(data.is_some_and(|data| decode_bytes(&data).is_ok()))
});

bif!(
    /// `imageResize( name, width, height, [interpolation], [blurFactor] )` and `.resize()`: resizes the
    /// image in place and returns it. `blurFactor` is accepted and ignored, as on the JVM.
    ///
    /// # Arguments (BoxLang)
    /// * `name` - the image
    /// * `width` - the new width; blank, null or 0 keeps the aspect ratio
    /// * `height` - the new height; blank, null or 0 keeps the aspect ratio
    /// * `interpolation` - `bilinear` (default), `bicubic`, `nearest` or `lanczos`
    /// * `blurFactor` - accepted and ignored, as on the JVM
    ///
    /// # Returns (BoxLang)
    /// The same image, resized.
    image_resize, |call| {
    let image = image_arg(&call, 0)?;
    let width = optional_dimension(&call, call.argument(1)?)?;
    let height = optional_dimension(&call, call.argument(2)?)?;
    let interpolation = string_or_default(&call, call.argument(3)?, "bilinear")?;
    resize(image, width, height, &interpolation)?;
    call.argument(0)
});

bif!(
    /// `imageGrayScale( name )`, `imageGreyScale( name )`, `.grayScale()` and `.greyScale()`:
    /// converts the image to gray in place and returns it.
    ///
    /// # Arguments (BoxLang)
    /// * `name` - the image
    ///
    /// # Returns (BoxLang)
    /// The same image, now gray.
    image_gray_scale, |call| {
    grayscale(image_arg(&call, 0)?);
    call.argument(0)
});

bif!(
    /// `imageInfo( name )` and `.info()`: a struct with `width`, `height` and `source` (null for
    /// blank images).
    ///
    /// # Arguments (BoxLang)
    /// * `name` - the image
    ///
    /// # Returns (BoxLang)
    /// A struct with `width`, `height` and `source`.
    image_info, |call| {
    let image = image_arg(&call, 0)?;
    let info = call.struct_new()?;
    call.struct_set(info, "width", call.number_new(image.width as f64)?)?;
    call.struct_set(info, "height", call.number_new(image.height as f64)?)?;
    let source = match &image.source {
        Some(source) => call.string_new(source)?,
        None => call.null_new()?,
    };
    call.struct_set(info, "source", source)?;
    let format = if image.svg.is_some() { call.string_new("SVG")? }
        else if let Some(format) = image.format { call.string_new(format_name(format))? }
        else { call.null_new()? };
    call.struct_set(info, "format", format)?;
    Ok(info)
});

bif!(
    /// `imageGetPixels( name, [mode] )` and `.getPixels()`: an array of rows, top to bottom, of
    /// luma numbers or `[r, g, b, a]` arrays (see [`PixelMode`]).
    ///
    /// # Arguments (BoxLang)
    /// * `name` - the image
    /// * `mode` - `luma` (default) or `rgba`
    ///
    /// # Returns (BoxLang)
    /// An array of rows; each row is an array of numbers (`luma`) or of `[r, g, b, a]` arrays (`rgba`).
    image_get_pixels, |call| {
    let image = image_arg(&call, 0)?;
    let mode = pixel_mode(&string_or_default(&call, call.argument(1)?, "luma")?)?;
    let api = collections();
    let rows = call.array_new(api)?;
    for row in image.pixels.chunks_exact(image.width as usize * 4) {
        let values = call.array_new(api)?;
        for px in row.chunks_exact(4) {
            let value = match mode {
                PixelMode::Luma => call.number_new(luma(px[0], px[1], px[2]) as f64)?,
                PixelMode::Rgba => {
                    let channels = call.array_new(api)?;
                    for &channel in px {
                        call.array_push(api, channels, call.number_new(channel as f64)?)?;
                    }
                    channels
                }
            };
            call.array_push(api, values, value)?;
        }
        call.array_push(api, rows, values)?;
    }
    Ok(rows)
});

bif!(
    /// `imageWrite(name, [path])` and `.write()`: writes pixel-only PNG and returns the image.
    /// An omitted path uses the source path; other output formats fail explicitly.
    ///
    /// # Errors
    /// Returns an error for missing paths, unsupported extensions or write failures.
    image_write, |call| {
    let image = image_arg(&call, 0)?;
    let path = string_or_default(&call, call.argument(1)?, "")?;
    let path = if path.is_empty() { image.source.as_deref().ok_or("Cannot write image: no source path available. Use write(path) to specify a destination.")? } else { &path };
    write_png(image, path)?;
    call.argument(0)
});

bif!(
    /// `getReadableImageFormats()`: the formats in [`READABLE_FORMATS`].
    ///
    /// # Returns (BoxLang)
    /// An array of format names, upper case.
    get_readable_image_formats, |call| {
    let api = collections();
    let formats = call.array_new(api)?;
    for format in READABLE_FORMATS {
        call.array_push(api, formats, call.string_new(format)?)?;
    }
    Ok(formats)
});

/// Stable, versioned entry point; artifacts require no MatchBox VM crate or Rust ABI.
/// # Arguments
/// * `host` - the host's registration table, valid only during this call
/// * `ctx` - the registration context, passed back to the host
///
/// # Returns
/// `0` when every function was registered, `1` when a capability is missing or a registration fails.
///
/// # Safety
/// Called only by a compatible host with valid registration pointers.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn matchbox_plugin_init_v1(host: *const HostV1, ctx: Context) -> i32 {
    let capabilities = unsafe {
        require_values(host, ctx)
            .and_then(|_| require_types(host, ctx))
            .and_then(|types| {
                Ok((
                    types,
                    require_collections(host, ctx)?,
                    require_bytes(host, ctx)?,
                ))
            })
    };
    let Ok((types, collections, bytes)) = capabilities else {
        return 1;
    };
    let _ = TYPES.set(types);
    let _ = COLLECTIONS.set(collections);
    let _ = BYTES.set(bytes);
    let host = unsafe { &*host };
    let functions = [
        (
            r#"{"name":"imageWrite","arguments":[{"name":"name","required":true},{"name":"path","default":null}]}"#,
            image_write as Invoke,
        ),
        (
            r#"{"name":"imageRead","arguments":[{"name":"path","required":true},{"name":"width","default":null},{"name":"height","default":null}]}"#,
            image_read as Invoke,
        ),
        (
            r#"{"name":"imageNew","arguments":[{"name":"source","default":""},{"name":"width","default":null},{"name":"height","default":null},{"name":"imageType","default":"rgb"},{"name":"color","default":"black"}]}"#,
            image_new as Invoke,
        ),
        (
            r#"{"name":"isImageData","arguments":[{"name":"data","default":null}]}"#,
            is_image_data as Invoke,
        ),
        (
            r#"{"name":"imageResize","arguments":[{"name":"name","required":true},{"name":"width","default":null},{"name":"height","default":null},{"name":"interpolation","default":"bilinear"},{"name":"blurFactor","default":1}]}"#,
            image_resize as Invoke,
        ),
        (
            r#"{"name":"imageGrayScale","arguments":[{"name":"name","required":true}]}"#,
            image_gray_scale as Invoke,
        ),
        (
            r#"{"name":"imageGreyScale","arguments":[{"name":"name","required":true}]}"#,
            image_gray_scale as Invoke,
        ),
        (
            r#"{"name":"imageInfo","arguments":[{"name":"name","required":true}]}"#,
            image_info as Invoke,
        ),
        (
            r#"{"name":"imageGetPixels","arguments":[{"name":"name","required":true},{"name":"mode","default":"luma"}]}"#,
            image_get_pixels as Invoke,
        ),
        (
            r#"{"name":"getReadableImageFormats","arguments":[]}"#,
            get_readable_image_formats as Invoke,
        ),
    ];
    for (descriptor, function) in functions {
        if unsafe { (host.register)(ctx, Text::new(descriptor), function) } != 0 {
            return 1;
        }
    }
    0
}

/// Unit tests for the pure image operations; they need no MatchBox host.
#[cfg(test)]
mod tests {
    use super::*;

    /// A 4 x 2 SVG: the left half red, the right half blue.
    const SVG: &[u8] = br##"<svg xmlns="http://www.w3.org/2000/svg" width="4" height="2" viewBox="0 0 4 2"><rect width="2" height="2" fill="#ff0000"/><rect x="2" width="2" height="2" fill="#0000ff"/></svg>"##;

    /// Encodes a `width` x `height` PNG whose pixel at (x, y) is `f(x, y)`.
    ///
    /// # Arguments
    /// * `width` - width in pixels
    /// * `height` - height in pixels
    /// * `f` - returns the RGBA color of the pixel at (x, y)
    ///
    /// # Returns
    /// The PNG file bytes.
    fn png(width: u32, height: u32, f: impl Fn(u32, u32) -> [u8; 4]) -> Vec<u8> {
        let img = image::RgbaImage::from_fn(width, height, |x, y| image::Rgba(f(x, y)));
        let mut out = std::io::Cursor::new(Vec::new());
        img.write_to(&mut out, image::ImageFormat::Png).unwrap();
        out.into_inner()
    }
    /// The RGBA pixel of `image` at (x, y).
    ///
    /// # Arguments
    /// * `image` - the image to read
    /// * `x` - column, from 0
    /// * `y` - row, from 0
    ///
    /// # Returns
    /// The pixel as `[r, g, b, a]`.
    fn px(image: &Image, x: u32, y: u32) -> [u8; 4] {
        let i = ((y * image.width + x) * 4) as usize;
        image.pixels[i..i + 4].try_into().unwrap()
    }

    #[test]
    /// Bytes decode without a source, and anything else is refused.
    fn decodes_bytes_in_memory() {
        let data = png(3, 2, |_, _| [255, 0, 0, 255]);
        let image = decode_bytes(&data).unwrap();
        assert_eq!((image.width, image.height), (3, 2));
        assert!(image.source.is_none());
        assert!(decode_bytes(&data[..24]).is_err());
        assert!(decode_bytes(b"not an image").is_err());
        assert!(decode_bytes(&[]).is_err());
    }

    #[test]
    /// Data URIs and unpadded Base64 decode; other text does not.
    fn reads_base64_and_data_uris() {
        assert_eq!(base64_bytes("aGk=").unwrap(), b"hi");
        assert_eq!(base64_bytes("aGk").unwrap(), b"hi");
        assert_eq!(base64_bytes("data:image/png;base64,aGk=").unwrap(), b"hi");
        assert!(base64_bytes("not base64!").is_err());
    }

    #[test]
    /// Sizes from 1 to the limits are accepted; 0 and oversized sides are not.
    fn validates_sizes() {
        assert!(check_size(32, 16).is_ok());
        assert!(check_size(MAX_SIDE, MAX_SIDE).is_ok());
        for (w, h) in [(0, 1), (1, 0), (MAX_SIDE + 1, 1), (1, MAX_SIDE + 1)] {
            assert!(check_size(w, h).is_err(), "{w}x{h}");
        }
    }

    #[test]
    /// Black, white and the primaries give the Java2D gray levels.
    fn luma_matches_java2d_weights() {
        assert_eq!(luma(0, 0, 0), 0);
        assert_eq!(luma(255, 255, 255), 255);
        assert_eq!(luma(255, 0, 0), 77);
        assert_eq!(luma(0, 255, 0), 149);
        assert_eq!(luma(0, 0, 255), 29);
    }

    #[test]
    /// Blank images take the color and type, and reject unknown ones.
    fn blank_images_fill_and_validate() {
        let img = blank(3, 2, "rgb", "#102030").unwrap();
        assert_eq!(px(&img, 2, 1), [0x10, 0x20, 0x30, 255]);
        assert!(blank(3, 2, "cmyk", "black").is_err());
        assert!(blank(3, 2, "rgb", "chartreuse-ish").is_err());
        assert_eq!(
            px(&blank(1, 1, "grayscale", "white").unwrap(), 0, 0),
            [255; 4]
        );
    }

    #[test]
    /// PNG keeps alpha, and SVG is recognised by content without an extension.
    fn decodes_png_and_detects_svg_by_content() {
        let img = decode(
            "a.png",
            &png(2, 1, |x, _| {
                if x == 0 {
                    [255, 0, 0, 255]
                } else {
                    [0, 0, 255, 128]
                }
            }),
        )
        .unwrap();
        assert_eq!((img.width, img.height), (2, 1));
        assert_eq!(px(&img, 1, 0), [0, 0, 255, 128]);
        let svg = decode("no-extension", SVG).unwrap();
        assert!(svg.svg.is_some());
        assert_eq!((svg.width, svg.height), (4, 2));
        assert_eq!(px(&svg, 0, 0), [255, 0, 0, 255]);
        assert_eq!(px(&svg, 3, 1), [0, 0, 255, 255]);
    }

    #[test]
    /// Missing files, malformed SVG, unknown formats and URLs fail with clear messages.
    fn errors_are_clear() {
        let missing = read("/definitely/missing.png").unwrap_err();
        assert!(
            missing.starts_with("Unable to load image: /definitely/missing.png"),
            "{missing}"
        );
        let bad_svg = decode("bad.svg", b"<svg><rect").unwrap_err();
        assert!(bad_svg.contains("invalid SVG"), "{bad_svg}");
        assert!(decode("x.bin", b"not an image").is_err());
        assert!(
            read("https://example.com/x.png")
                .unwrap_err()
                .contains("URLs")
        );
    }

    /// Header dimensions and allowed formats are checked before full raster decoding.
    #[test]
    fn bounded_decode_rejects_size_and_format() {
        let data = png(8, 8, |_, _| [0, 0, 255, 255]);
        assert!(
            decode_limited("a.png", &data, 32, &[])
                .unwrap_err()
                .contains("pixel limit")
        );
        assert!(
            decode_limited("a.png", &data, 64, &["JPEG".into()])
                .unwrap_err()
                .contains("not allowed")
        );
        assert_eq!(
            decode_limited("a.png", &data, 64, &["PNG".into()])
                .unwrap()
                .width,
            8
        );
    }

    /// A missing side keeps the aspect ratio, bad input fails, and SVG is redrawn sharply, staying gray.
    #[test]
    fn resize_keeps_aspect_ratio_and_redraws_svg() {
        let mut img = decode(
            "a.png",
            &png(8, 4, |x, _| {
                if x < 4 {
                    [255, 0, 0, 255]
                } else {
                    [0, 255, 0, 255]
                }
            }),
        )
        .unwrap();
        resize(&mut img, Some(4), None, "bilinear").unwrap();
        assert_eq!((img.width, img.height), (4, 2));
        assert_eq!(px(&img, 0, 0), [255, 0, 0, 255]);
        assert_eq!(px(&img, 3, 1), [0, 255, 0, 255]);
        resize(&mut img, None, Some(8), "nearest").unwrap();
        assert_eq!((img.width, img.height), (16, 8));
        assert!(resize(&mut img, None, None, "bilinear").is_err());
        assert!(resize(&mut img, Some(2), Some(2), "sideways").is_err());

        let mut svg = decode("s.svg", SVG).unwrap();
        grayscale(&mut svg);
        resize(&mut svg, Some(400), None, "bilinear").unwrap();
        assert_eq!((svg.width, svg.height), (400, 200));
        // Redrawn, not upscaled: the edge between the halves stays sharp.
        assert_eq!(px(&svg, 199, 100), [77, 77, 77, 255]);
        assert_eq!(px(&svg, 200, 100), [29, 29, 29, 255]);
    }

    #[test]
    /// SVG without a declared size reads as 512 x 512; viewBox and fractional sizes are honoured.
    fn svg_sizes_follow_the_jvm_rules() {
        let no_size = decode(
            "n.svg",
            br#"<svg xmlns="http://www.w3.org/2000/svg"><rect width="5" height="5"/></svg>"#,
        )
        .unwrap();
        assert_eq!((no_size.width, no_size.height), (512, 512));
        let percent = decode(
            "p.svg",
            br#"<svg xmlns="http://www.w3.org/2000/svg" width="100%" height="50"/>"#,
        )
        .unwrap();
        assert_eq!((percent.width, percent.height), (512, 512));
        let view_box = decode(
            "v.svg",
            br#"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 30 10"/>"#,
        )
        .unwrap();
        assert_eq!((view_box.width, view_box.height), (30, 10));
        let fractional = decode(
            "f.svg",
            br#"<svg xmlns="http://www.w3.org/2000/svg" width="10.2" height="4.5"/>"#,
        )
        .unwrap();
        assert_eq!((fractional.width, fractional.height), (11, 5));
    }

    #[test]
    /// Reading an SVG at a size draws it there: stretched to one side, or fitted and centred in both.
    fn read_sized_draws_svg_at_the_asked_size() {
        let dir = std::env::temp_dir().join(format!("bx-image-native-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("halves.svg");
        std::fs::write(&path, SVG).unwrap();
        let path = path.to_str().unwrap();
        let wide = read_sized(path, Some(400), None).unwrap();
        assert_eq!((wide.width, wide.height), (400, 200));
        assert_eq!(px(&wide, 199, 100), [255, 0, 0, 255]);
        assert_eq!(px(&wide, 200, 100), [0, 0, 255, 255]);
        // Both sides: fitted and centred, transparent around it
        let boxed = read_sized(path, Some(40), Some(40)).unwrap();
        assert_eq!((boxed.width, boxed.height), (40, 40));
        assert_eq!(px(&boxed, 0, 0)[3], 0);
        assert_eq!(px(&boxed, 0, 20), [255, 0, 0, 255]);
        assert_eq!(px(&boxed, 39, 20), [0, 0, 255, 255]);
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    /// SVG text is drawn with the system fonts. It names an installed family, because the generic
    /// ones such as `sans-serif` may point to fonts a machine does not have.
    fn draws_svg_text() {
        let mut fonts = usvg::fontdb::Database::new();
        fonts.load_system_fonts();
        let family = fonts.faces().next().expect("no system fonts").families[0]
            .0
            .clone();
        let svg = format!(
            r#"<svg xmlns="http://www.w3.org/2000/svg" width="80" height="40"><text x="4" y="32" font-family="'{family}'" font-size="32">Hi</text></svg>"#
        );
        let img = decode("text.svg", svg.as_bytes()).unwrap();
        assert!(img.pixels.chunks(4).any(|p| p[3] > 0));
    }

    #[test]
    /// Grayscale puts transparent pixels on black and makes them opaque, like the JVM.
    fn grayscale_composites_on_black() {
        let mut img = decode(
            "a.png",
            &png(2, 1, |x, _| {
                if x == 0 {
                    [255, 255, 255, 255]
                } else {
                    [255, 255, 255, 0]
                }
            }),
        )
        .unwrap();
        grayscale(&mut img);
        assert_eq!(px(&img, 0, 0), [255, 255, 255, 255]);
        assert_eq!(px(&img, 1, 0), [0, 0, 0, 255]);
    }

    #[test]
    /// Pixel modes are case-insensitive, and unknown ones fail.
    fn pixel_modes() {
        assert_eq!(pixel_mode("LUMA").unwrap(), PixelMode::Luma);
        assert_eq!(pixel_mode("rgba").unwrap(), PixelMode::Rgba);
        assert!(pixel_mode("cmyk").is_err());
    }
}
