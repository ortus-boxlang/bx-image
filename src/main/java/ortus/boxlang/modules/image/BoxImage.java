/**
 * [BoxLang]
 *
 * Copyright [2024] [Ortus Solutions, Corp]
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package ortus.boxlang.modules.image;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.LinearGradientPaint;
import java.awt.Paint;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.font.TextAttribute;
import java.awt.geom.AffineTransform;
import java.awt.geom.CubicCurve2D;
import java.awt.geom.GeneralPath;
import java.awt.geom.Point2D;
import java.awt.geom.QuadCurve2D;
import java.awt.image.AffineTransformOp;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.ConvolveOp;
import java.awt.image.Kernel;
import java.awt.image.Raster;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import com.drew.imaging.FileType;
import com.drew.imaging.FileTypeDetector;
import com.drew.imaging.ImageProcessingException;
import com.twelvemonkeys.imageio.plugins.webp.WebPImageReaderSpi;

import javaxt.io.Image;
import ortus.boxlang.modules.image.util.EnumConverterUtil;
import ortus.boxlang.modules.image.util.ImageGuard;
import ortus.boxlang.modules.image.util.ImageMetadataUtil;
import ortus.boxlang.modules.image.util.ColorUtil;
import ortus.boxlang.modules.image.util.FontUtil;
import ortus.boxlang.modules.image.util.KeyDictionary;
import ortus.boxlang.modules.image.util.QRCodeUtil;
import ortus.boxlang.modules.image.util.StrokeBuilder;
import ortus.boxlang.modules.image.util.SvgUtil;
import ortus.boxlang.runtime.dynamic.casters.ArrayCaster;
import ortus.boxlang.runtime.dynamic.casters.BooleanCaster;
import ortus.boxlang.runtime.dynamic.casters.CastAttempt;
import ortus.boxlang.runtime.dynamic.casters.FloatCaster;
import ortus.boxlang.runtime.dynamic.casters.IntegerCaster;
import ortus.boxlang.runtime.dynamic.casters.StringCaster;
import ortus.boxlang.runtime.types.Array;
import ortus.boxlang.runtime.types.IStruct;
import ortus.boxlang.runtime.types.Struct;
import ortus.boxlang.runtime.types.exceptions.BoxRuntimeException;
import ortus.boxlang.runtime.util.FileSystemUtil;
import ortus.boxlang.runtime.util.IBoxBinaryRepresentable;

/**
 * BoxImage is the central wrapper class for image manipulation in the BoxLang Image module.
 * It encapsulates a javaxt.io.Image and Java's BufferedImage, providing a fluent API for
 * image operations including drawing, transformations, filters, and metadata access.
 *
 * <p>
 * This class serves as the primary interface for all image BIFs (Built-In Functions) and
 * supports method chaining for convenient image processing workflows.
 * </p>
 *
 * <h2>Features</h2>
 * <ul>
 * <li>Image creation from files, URLs, URIs, Base64 strings, or blank canvases</li>
 * <li>Drawing operations (shapes, text, lines, curves)</li>
 * <li>Image transformations (rotate, scale, crop, flip, shear)</li>
 * <li>Filters and effects (blur, sharpen, grayscale, negative)</li>
 * <li>EXIF and IPTC metadata extraction and access</li>
 * <li>Color and stroke management with Graphics2D context</li>
 * <li>Base64 encoding/decoding support</li>
 * <li>Overlay and composite operations</li>
 * </ul>
 *
 * <h2>Usage Examples</h2>
 *
 * <pre>
 * // Create from file
 * BoxImage img = new BoxImage( "path/to/image.png" );
 *
 * // Create blank canvas
 * BoxImage canvas = new BoxImage( 800, 600, ImageType.ARGB, "white" );
 *
 * // Method chaining
 * img.crop( 50, 50, 200, 200 )
 *     .blur( 5 )
 *     .grayScale()
 *     .write( "output.png" );
 *
 * // Drawing operations
 * canvas.setDrawingColor( "blue" )
 *     .drawRect( 10, 10, 100, 100, true )
 *     .setDrawingColor( "red" )
 *     .drawText( "Hello World", 50, 50 );
 * </pre>
 *
 * <h2>Thread Safety</h2>
 * <p>
 * This class is NOT thread-safe. Each BoxImage instance should be used by a single thread
 * or externally synchronized when shared across threads.
 * </p>
 *
 * @see ortus.boxlang.modules.image.bifs Package containing all image BIF implementations
 * @see javaxt.io.Image The underlying image library
 * @see java.awt.Graphics2D The drawing context used for operations
 */
public class BoxImage implements IBoxBinaryRepresentable {

	/** Map of named colors to java.awt.Color instances */
	public static final Map<String, Color>			COLORS;

	private static final java.util.regex.Pattern	WINDOWS_DRIVE_PATH		= java.util.regex.Pattern.compile( "^[A-Za-z]:[\\\\/]" );
	private static final java.util.regex.Pattern	URI_SOURCE				= java.util.regex.Pattern.compile( "^(https?|file):",
	    java.util.regex.Pattern.CASE_INSENSITIVE );

	/** Default font family for text drawing operations */
	public static final String						DEFAULT_FONT_FAMILY		= Font.SANS_SERIF;

	/** Default font style (plain, not bold or italic) */
	public static final int							DEFAULT_FONT_STYLE		= Font.PLAIN;

	/** Default font size in points */
	public static final int							DEFAULT_FONT_SIZE		= 10;

	/** Default interpolation method for image scaling operations */
	public static final String						DEFAULT_INTERPOLATION	= "bilinear";

	private static final String						DEFAULT_FORMAT			= "jpg";

	static {
		COLORS = new HashMap<String, Color>();
		COLORS.put( "black", Color.black );
		COLORS.put( "blue", Color.blue );
		COLORS.put( "cyan", Color.cyan );
		COLORS.put( "darkgray", Color.darkGray );
		COLORS.put( "gray", Color.gray );
		COLORS.put( "green", Color.green );
		COLORS.put( "lightgray", Color.lightGray );
		COLORS.put( "magenta", Color.magenta );
		COLORS.put( "orange", Color.orange );
		COLORS.put( "pink", Color.pink );
		COLORS.put( "red", Color.red );
		COLORS.put( "white", Color.white );
		COLORS.put( "yellow", Color.yellow );

		// Force ImageIO to rescan for plugins using THIS class's own
		// classloader. BoxLang gives every module its own isolated
		// ClassLoader for its bundled libs/ (see ModuleConfig.bx's own
		// docblock: "Every Module will have it's own ClassLoader..."), but
		// javax.imageio.ImageIO's static IIORegistry is built once, lazily,
		// using whichever thread's context classloader happens to be active
		// the very first time ANYTHING in the whole JVM process touches
		// ImageIO - which may not be this module's own classloader at all,
		// and is never rescanned automatically afterward. Without this, the
		// WebP writer/reader plugins bundled in this module's own libs/
		// (webp-imageio, imageio-webp) are never discovered, and
		// ImageIO.write()/getImageWritersByFormatName("webp") silently
		// report no suitable writer even though it's right there on this
		// module's own classpath.
		ClassLoader previousClassLoader = Thread.currentThread().getContextClassLoader();
		try {
			Thread.currentThread().setContextClassLoader( BoxImage.class.getClassLoader() );
			ImageIO.scanForPlugins();
		} finally {
			Thread.currentThread().setContextClassLoader( previousClassLoader );
		}
	}

	/** Path or URL from which the image was loaded, if applicable */
	private String				sourcePath;

	/** Graphics2D context for drawing operations on the image */
	private Graphics2D			graphics;

	/** The underlying javaxt.io.Image wrapped by this BoxImage */
	private Image				image;

	/** Current drawing color (default: white) */
	private String				drawingColor	= "white";

	/** Active gradient paint, or null when drawing with the solid drawing color */
	private Paint				gradient;

	/** Current background color (default: white) */
	private String				backgroundColor	= "white";

	/** EXIF metadata extracted from the image file */
	private IStruct				exifData		= new Struct();

	/** IPTC metadata extracted from the image file */
	private IStruct				iptcData		= new Struct();

	/** Detected file type from metadata-extractor library */
	private FileType			fileType;

	/** Explicit output format for images generated in memory (e.g. QR codes), which have no source path to infer it from */
	private String				formatOverride;

	/**
	 * Metadata set on this image with the setExifTag() family, applied to the encoded bytes when the
	 * image is written. Null until the first setter is called. Source metadata is not carried over:
	 * a plain write() produces the same file as before.
	 */
	private BoxImageMetadata	metadata;

	/**
	 * Enumeration for specifying image dimensions in scaling operations.
	 */
	public enum Dimension {
		/** Width dimension */
		WIDTH,
		/** Height dimension */
		HEIGHT
	}

	/**
	 * Creates a BoxImage from a Base64-encoded string.
	 *
	 * @param base64String The Base64-encoded image data
	 *
	 * @return A new BoxImage instance
	 *
	 * @throws IOException If the Base64 string cannot be decoded or the image format is invalid
	 */
	public static BoxImage fromBase64( String base64String ) throws IOException {
		// Strip data URI prefix (e.g. "data:image/png;base64,") if present
		if ( base64String.startsWith( "data:" ) ) {
			int commaIndex = base64String.indexOf( ',' );
			if ( commaIndex != -1 ) {
				base64String = base64String.substring( commaIndex + 1 );
			}
		}

		ImageGuard.assertBase64Size( base64String, ImageGuard.getMaxBytes() );
		return fromBytes( Base64.getDecoder().decode( base64String ) );
	}

	/**
	 * Creates a BoxImage from the encoded bytes of an image, such as the content of a file or an upload.
	 *
	 * @param data The encoded image bytes
	 *
	 * @return A new BoxImage instance
	 *
	 * @throws IOException         If the image cannot be read
	 * @throws BoxRuntimeException If the data is not an image or is over the size limits
	 */
	public static BoxImage fromBytes( byte[] data ) throws IOException {
		if ( data.length > ImageGuard.getMaxBytes() ) {
			throw new BoxRuntimeException( "Image data exceeds the maximum allowed size of " + ImageGuard.getMaxBytes() + " bytes (maxBytes)." );
		}
		if ( SvgUtil.hasSvgContent( data ) ) {
			return fromSvg( data, null, null, "binary data" );
		}
		ImageGuard.assertWithinLimit( data, ImageGuard.getMaxPixels() );
		FileType	detectedType	= FileTypeDetector.detectFileType( new ByteArrayInputStream( data ) );

		BoxImage	image;
		try {
			BufferedImage decoded = ImageIO.read( new ByteArrayInputStream( data ) );
			if ( decoded == null ) {
				throw new BoxRuntimeException( "The data is not a readable image." );
			}
			image = new BoxImage( decoded, detectedType );
		} catch ( OutOfMemoryError e ) {
			throw new BoxRuntimeException( "Not enough memory to decode the image.", e );
		}
		// Expose the embedded metadata like images read from a file do
		try {
			image.exifData	= ImageMetadataUtil.readExifMetaData( new ByteArrayInputStream( data ) );
			image.iptcData	= ImageMetadataUtil.readIPTCMetaData( new ByteArrayInputStream( data ) );
		} catch ( Exception e ) {
			// Formats metadata-extractor does not know carry no metadata for us
		}
		return image;
	}

	/**
	 * Creates a new blank BoxImage with specified dimensions and background color.
	 *
	 * @param width     The width of the image in pixels
	 * @param height    The height of the image in pixels
	 * @param imageType The image type (ARGB, RGB, etc.)
	 * @param color     The initial background color
	 */
	public BoxImage( int width, int height, ImageType imageType, String color ) {
		int				bufferedType	= switch ( imageType ) {
											case RGB -> BufferedImage.TYPE_INT_RGB;
											case ARGB -> BufferedImage.TYPE_INT_ARGB;
											case GRAYSCALE -> BufferedImage.TYPE_BYTE_GRAY;
										};

		BufferedImage	bufferedImage	= new BufferedImage( width, height, bufferedType );
		this.image = new Image( bufferedImage );
		this.cacheGraphics();

		this.setDrawingColor( color );
		this.fillRect( 0, 0, width, height );
		this.setDrawingColor( "black" );
	}

	/**
	 * Creates a BoxImage from a file path or URL string.
	 * Supports local file paths, http://, https://, and file:// URIs.
	 *
	 * @param imageURI The path or URL to the image file
	 *
	 * @throws MalformedURLException    If the URI is malformed
	 * @throws IOException              If the image cannot be read
	 * @throws ImageProcessingException If metadata extraction fails
	 * @throws URISyntaxException       If the URI syntax is invalid
	 */
	public BoxImage( String imageURI ) throws MalformedURLException, IOException, ImageProcessingException, URISyntaxException {
		this( stringToURI( imageURI ) );
	}

	/**
	 * Creates a BoxImage from a file path or URL string, at a target size.
	 * An SVG is rendered straight at that size so it stays sharp; any other format is decoded and then resized.
	 * With only one side given, the other keeps the image's aspect ratio. With neither, the image keeps its own size.
	 *
	 * @param imageURI The path or URL to the image file
	 * @param width    Target width in pixels, or null
	 * @param height   Target height in pixels, or null
	 *
	 * @throws MalformedURLException    If the URI is malformed
	 * @throws IOException              If the image cannot be read
	 * @throws ImageProcessingException If metadata extraction fails
	 * @throws URISyntaxException       If the URI syntax is invalid
	 */
	public BoxImage( String imageURI, Integer width, Integer height )
	    throws MalformedURLException, IOException, ImageProcessingException, URISyntaxException {
		this( stringToURI( imageURI ), width, height );
	}

	/**
	 * Creates a BoxImage from a URI.
	 * Automatically extracts EXIF and IPTC metadata during creation.
	 *
	 * @param imageURI The URI to the image file
	 *
	 * @throws MalformedURLException    If the URI is malformed
	 * @throws IOException              If the image cannot be read
	 * @throws ImageProcessingException If metadata extraction fails
	 * @throws URISyntaxException       If the URI syntax is invalid
	 */
	public BoxImage( URI imageURI ) throws MalformedURLException, IOException, ImageProcessingException, URISyntaxException {
		this( imageURI, null, null );
	}

	/**
	 * Creates a BoxImage from a URI, at a target size.
	 * An SVG is rendered straight at that size so it stays sharp; any other format is decoded and then resized.
	 * With only one side given, the other keeps the image's aspect ratio. With neither, the image keeps its own size.
	 * Automatically extracts EXIF and IPTC metadata from raster images.
	 *
	 * @param imageURI The URI to the image file
	 * @param width    Target width in pixels, or null
	 * @param height   Target height in pixels, or null
	 *
	 * @throws MalformedURLException    If the URI is malformed
	 * @throws IOException              If the image cannot be read
	 * @throws ImageProcessingException If metadata extraction fails
	 * @throws URISyntaxException       If the URI syntax is invalid
	 */
	public BoxImage( URI imageURI, Integer width, Integer height )
	    throws MalformedURLException, IOException, ImageProcessingException, URISyntaxException {
		if ( ( width != null && width <= 0 ) || ( height != null && height <= 0 ) ) {
			throw new BoxRuntimeException( "The image width and height must be greater than zero, got [" + width + "] x [" + height + "]." );
		}
		this.sourcePath = imageURI.toString();
		byte[] data;

		// Use try-with-resources to ensure the InputStream is properly closed
		// This prevents file locking issues on Windows when attempting to delete the file
		try ( InputStream dataStream = getInputStream( imageURI ) ) {
			data = ImageGuard.readBounded( dataStream, ImageGuard.getMaxBytes(), this.sourcePath );
		}

		if ( SvgUtil.isSvg( this.sourcePath, data ) ) {
			try {
				this.image = new Image( SvgUtil.render( data, width, height, this.sourcePath ) );
			} catch ( OutOfMemoryError e ) {
				throw new BoxRuntimeException( "Not enough memory to render the image [" + this.sourcePath + "].", e );
			}
			markAsSvg();
			this.cacheGraphics();
			return;
		}

		ImageGuard.assertWithinLimit( data, ImageGuard.getMaxPixels() );

		ByteArrayInputStream bas = new ByteArrayInputStream( data );
		this.fileType = FileTypeDetector.detectFileType( bas );
		bas.reset();
		exifData = ImageMetadataUtil.readExifMetaData( bas );
		bas.reset();
		iptcData = ImageMetadataUtil.readIPTCMetaData( bas );
		bas.reset();
		try {
			this.image = this.fileType == FileType.WebP
			    ? new Image( readWebP( data ) )
			    : new Image( bas );
		} catch ( OutOfMemoryError e ) {
			throw new BoxRuntimeException( "Not enough memory to decode the image [" + this.sourcePath + "].", e );
		}

		this.cacheGraphics();

		if ( width != null || height != null ) {
			int	targetWidth		= width != null ? width
			    : ( int ) Math.max( 1, Math.round( ( double ) height * getWidth() / getHeight() ) );
			int	targetHeight	= height != null ? height
			    : ( int ) Math.max( 1, Math.round( ( double ) width * getHeight() / getWidth() ) );
			this.resize( targetWidth, targetHeight, DEFAULT_INTERPOLATION, 1 );
		}
	}

	/**
	 * Creates a BoxImage by rendering SVG data.
	 *
	 * @param data   The SVG bytes
	 * @param width  Target width in pixels, or null for the intrinsic size
	 * @param height Target height in pixels, or null for the intrinsic size
	 * @param source A description of the source, for error messages
	 *
	 * @return A new BoxImage instance
	 */
	public static BoxImage fromSvg( byte[] data, Integer width, Integer height, String source ) {
		BufferedImage rendered;
		try {
			rendered = SvgUtil.render( data, width, height, source );
		} catch ( OutOfMemoryError e ) {
			throw new BoxRuntimeException( "Not enough memory to render the image [" + source + "].", e );
		}
		BoxImage boxImage = new BoxImage( rendered );
		boxImage.markAsSvg();
		return boxImage;
	}

	/**
	 * A rendered SVG has no raster file type and cannot be written back as SVG, so it encodes as PNG
	 * (which keeps its transparency) unless a write names another format.
	 */
	private void markAsSvg() {
		this.fileType		= FileType.Unknown;
		this.formatOverride	= "png";
	}

	/**
	 * Creates a BoxImage from an existing BufferedImage.
	 *
	 * @param imageData The BufferedImage to wrap
	 */
	public BoxImage( BufferedImage imageData ) {
		this.image = new Image( imageData );
		this.cacheGraphics();
	}

	/**
	 * Creates a BoxImage from an existing BufferedImage, along with the real file type
	 * detected from the source bytes it was decoded from (e.g. via {@link #fromBase64(String)}).
	 *
	 * @param imageData The BufferedImage to wrap
	 * @param fileType  The file type detected from the original encoded bytes, or {@link FileType#Unknown} if it could not be determined
	 */
	public BoxImage( BufferedImage imageData, FileType fileType ) {
		this.image		= new Image( imageData );
		this.fileType	= fileType;
		this.cacheGraphics();
	}

	/**
	 * Initializes or refreshes the Graphics2D context for drawing operations.
	 * Disposes of any existing graphics context before creating a new one.
	 * Preserves the current drawing and background colors.
	 *
	 * <p>
	 * This method also ensures the BufferedImage is fully loaded by accessing
	 * its width and height, which forces lazy-loaded images to be decoded.
	 * This is critical for ensuring proper rendering when the image is used
	 * immediately after loading without any manipulation operations.
	 * </p>
	 */
	private void cacheGraphics() {
		if ( this.graphics != null ) {
			this.graphics.dispose();
		}

		BufferedImage	bufferedImage	= this.image.getBufferedImage();

		// Force the image to be fully loaded by accessing its dimensions
		// This ensures lazy-loaded images are properly decoded before use
		@SuppressWarnings( "unused" )
		int				width			= bufferedImage.getWidth();
		@SuppressWarnings( "unused" )
		int				height			= bufferedImage.getHeight();

		this.graphics = bufferedImage.createGraphics();

		Paint activeGradient = this.gradient;
		this.setDrawingColor( this.drawingColor );
		this.setBackgroundColor( this.backgroundColor );
		if ( activeGradient != null ) {
			this.gradient = activeGradient;
			this.graphics.setPaint( activeGradient );
		}
	}

	/**
	 * Gets the source path or URL from which this image was loaded.
	 *
	 * @return The source path, or null if the image was created from scratch or BufferedImage
	 */
	public String getSourcePath() {
		return this.sourcePath;
	}

	/**
	 * Retrieves comprehensive information about the image including dimensions,
	 * color model details, and source path.
	 *
	 * @return An IStruct containing image metadata with keys:
	 *         - height: Image height in pixels
	 *         - width: Image width in pixels
	 *         - colormodel: Struct with color model details (alpha support, color space, etc.)
	 *         - source: Original source path if available
	 */
	public IStruct getImageInfo() {
		IStruct info = new Struct();

		info.put( "height", this.image.getHeight() );
		info.put( "width", this.image.getWidth() );

		IStruct		colorModel	= new Struct();
		ColorModel	cm			= this.image.getBufferedImage().getColorModel();

		int			index		= 1;
		for ( int size : cm.getComponentSize() ) {
			colorModel.put( "bits_component_" + index, size );
			index += 1;
		}

		colorModel.put( "alpha_channel_support", cm.hasAlpha() );
		colorModel.put( "alpha_premultiplied", cm.isAlphaPremultiplied() );
		colorModel.put( "colormodel_type", cm.getClass().getSimpleName() );
		// pulled from https://docs.oracle.com/en/java/javase/21/docs/api/java.desktop/java/awt/color/ColorSpace.html
		colorModel.put( "colorspace", EnumConverterUtil.getColorSpaceDescription( cm.getColorSpace().getType() ) );
		colorModel.put( "num_color_components", cm.getNumColorComponents() );
		colorModel.put( "num_components", cm.getNumComponents() );
		colorModel.put( "pixel_size", cm.getPixelSize() );
		colorModel.put( "transparency", EnumConverterUtil.getTransparencyDescription( cm.getTransparency() ) );
		info.put( "colormodel", colorModel );
		info.put( "source", this.getSourcePath() );

		return info;
	}

	public String getFormat() {
		return figureOutFormat();
	}

	/**
	 * Sets the output format used by {@link #getFormat()}, {@link #toByteArray()} and {@link #toBase64String()}
	 * for an image that has no source path to infer it from.
	 *
	 * @param format The image format (e.g., "png", "jpg", "gif"), or null to go back to inferring it
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage setFormat( String format ) {
		this.formatOverride = format == null || format.isBlank() ? null : format.trim().toLowerCase();
		return this;
	}

	/**
	 * Converts the image to a byte array using the format determined from the source path.
	 *
	 * @return A byte array representing the encoded image
	 *
	 * @throws IOException If encoding fails
	 */
	public byte[] toByteArray() {
		return toByteArray( figureOutFormat() );
	}

	/**
	 * Converts the image to a byte array in the specified format.
	 *
	 * @param format The image format (e.g., "png", "jpg", "gif")
	 *
	 * @return A byte array representing the encoded image
	 *
	 * @throws IOException If encoding fails
	 */
	public byte[] toByteArray( String format ) {
		ByteArrayOutputStream output = new ByteArrayOutputStream();

		try {
			ImageIO.write( prepareForFormat( this.image.getBufferedImage(), format ), format, output );
		} catch ( IOException e ) {
			throw new BoxRuntimeException( "Failed to convert image to byte array: " + e.getMessage(), e );
		} catch ( Error e ) {
			throw new BoxRuntimeException( "Native library required to encode format [" + format + "] is not available on this platform", e );
		}

		return applyMetadata( output.toByteArray() );
	}

	/**
	 * Converts the image to a Base64-encoded string using the format determined from the source path.
	 *
	 * @return A Base64-encoded string representing the image
	 *
	 * @throws IOException If encoding fails
	 */
	public String toBase64String() throws IOException {
		return toBase64String( figureOutFormat() );
	}

	/**
	 * Converts the image to a Base64-encoded string in the specified format.
	 *
	 * @param format The image format (e.g., "png", "jpg", "gif")
	 *
	 * @return A Base64-encoded string representing the image
	 *
	 * @throws IOException If encoding fails
	 */
	public String toBase64String( String format ) throws IOException {
		ByteArrayOutputStream output = new ByteArrayOutputStream();

		try {
			ImageIO.write( prepareForFormat( this.image.getBufferedImage(), format ), format, output );
		} catch ( Error e ) {
			throw new BoxRuntimeException( "Native library required to encode format [" + format + "] is not available on this platform", e );
		}

		return Base64.getEncoder().encodeToString( applyMetadata( output.toByteArray() ) );
	}

	/**
	 * Enables or disables anti-aliasing for drawing operations.
	 *
	 * @param useAntiAliasing true to enable anti-aliasing, false to disable
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage setAntiAliasing( boolean useAntiAliasing ) {
		this.graphics.setRenderingHint( RenderingHints.KEY_ANTIALIASING,
		    useAntiAliasing ? RenderingHints.VALUE_ANTIALIAS_ON : RenderingHints.VALUE_ANTIALIAS_OFF );

		return this;
	}

	/**
	 * Scales the image to fit within a square while maintaining aspect ratio.
	 * The image will be scaled so that the longest dimension fits within the specified size.
	 * The default interpolation method is "bicubic".
	 *
	 * @param size The maximum width and height in pixels
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage scaleToFit( int size ) {
		return scaleToFit( size, size, DEFAULT_INTERPOLATION );
	}

	/**
	 * Scales the image to fit within a square while maintaining aspect ratio.
	 * The image will be scaled so that the longest dimension fits within the specified size.
	 *
	 * @param size          The maximum width and height in pixels
	 * @param interpolation The interpolation method ("bicubic", "bilinear", "nearest")
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage scaleToFit( int size, String interpolation ) {
		return scaleToFit( size, size, interpolation );
	}

	/**
	 * Scales the image to fit within specified dimensions while maintaining aspect ratio.
	 * The default interpolation method is "bicubic".
	 *
	 * @param maxWidth  The maximum width in pixels
	 * @param maxHeight The maximum height in pixels
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage scaleToFit( int maxWidth, int maxHeight ) {
		return scaleToFit( maxWidth, maxHeight, DEFAULT_INTERPOLATION );
	}

	/**
	 * Scales the image to fit within specified dimensions while maintaining aspect ratio.
	 *
	 * @param maxWidth      The maximum width in pixels
	 * @param maxHeight     The maximum height in pixels
	 * @param interpolation The interpolation method ("bicubic", "bilinear", "nearest")
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage scaleToFit( int maxWidth, int maxHeight, String interpolation ) {
		double	widthRatio	= ( double ) maxWidth / ( double ) this.getWidth();
		double	heightRatio	= ( double ) maxHeight / ( double ) this.getHeight();
		double	scaleFactor	= Math.min( widthRatio, heightRatio );

		this.resize(
		    Double.valueOf( this.getWidth() * scaleFactor ).intValue(),
		    Double.valueOf( this.getHeight() * scaleFactor ).intValue(),
		    interpolation,
		    0
		);

		return this;
	}

	/**
	 * Scales the image to fit within a specific dimension while maintaining aspect ratio.
	 * The default interpolation method is "bicubic".
	 *
	 * @param size      The target size in pixels
	 * @param dimension The dimension to fit (WIDTH or HEIGHT)
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage scaleToFit( int size, Dimension dimension ) {
		return scaleToFit( size, dimension, DEFAULT_INTERPOLATION );
	}

	/**
	 * Scales the image to fit within a specific dimension while maintaining aspect ratio.
	 *
	 * @param size          The target size in pixels
	 * @param dimension     The dimension to fit (WIDTH or HEIGHT)
	 * @param interpolation The interpolation method ("bicubic", "bilinear", "nearest")
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage scaleToFit( int size, Dimension dimension, String interpolation ) {
		double scaleFactor = dimension == Dimension.WIDTH ? ( double ) size / ( double ) this.getWidth() : ( double ) size / ( double ) this.getHeight();

		this.resize(
		    Double.valueOf( this.getWidth() * scaleFactor ).intValue(),
		    Double.valueOf( this.getHeight() * scaleFactor ).intValue(),
		    interpolation,
		    0
		);

		return this;
	}

	/**
	 * Translates the drawing axis for subsequent drawing operations.
	 *
	 * @param x The x-axis translation offset
	 * @param y The y-axis translation offset
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage translateDrawingAxis( int x, int y ) {
		this.graphics.setTransform( AffineTransform.getTranslateInstance( x, y ) );

		return this;
	}

	/**
	 * Shears the drawing axis for subsequent drawing operations.
	 *
	 * @param x The x-axis shear factor
	 * @param y The y-axis shear factor
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage shearDrawingAxis( double x, double y ) {
		this.graphics.setTransform( AffineTransform.getShearInstance( x, y ) );

		return this;
	}

	/**
	 * Rotates the drawing axis around a specific point for subsequent drawing operations.
	 *
	 * @param angle The rotation angle in degrees
	 * @param x     The x-coordinate of the rotation point
	 * @param y     The y-coordinate of the rotation point
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage rotateDrawingAxis( double angle, int x, int y ) {
		this.graphics.setTransform( AffineTransform.getRotateInstance( Math.toRadians( angle ), x, y ) );

		return this;
	}

	/**
	 * Translates the entire image to a new position on a canvas of the same size.
	 *
	 * @param x The x-axis translation offset
	 * @param y The y-axis translation offset
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage translate( int x, int y ) {
		BufferedImage	resizedImage	= new BufferedImage( this.image.getWidth(), this.image.getHeight(),
		    this.image.getBufferedImage().getType() );
		Graphics2D		resizedGraphics	= resizedImage.createGraphics();

		resizedGraphics.setColor( Color.BLACK );
		resizedGraphics.fillRect( 0, 0, this.getWidth(), this.getHeight() );
		resizedGraphics.drawImage( this.image.getBufferedImage(), x, y, null );
		resizedGraphics.dispose();

		this.image = new Image( resizedImage );
		this.cacheGraphics();

		return this;
	}

	/**
	 * Rotates the image by the specified angle in degrees.
	 * The canvas is automatically expanded to fit the rotated image.
	 *
	 * @param angle The rotation angle in degrees (positive for clockwise)
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage rotate( int angle ) {
		return rotate( ( double ) angle, "nearest" );
	}

	/**
	 * Rotates around the image center with the requested interpolation.
	 * Preserves the canvas and pixel alignment of the original single-angle operation.
	 *
	 * @param angle         The clockwise rotation angle in degrees
	 * @param interpolation nearest, bilinear, or bicubic
	 *
	 * @return This image for method chaining
	 */
	public BoxImage rotate( double angle, String interpolation ) {
		int				oldWidth	= this.image.getWidth();
		int				oldHeight	= this.image.getHeight();
		Rectangle		rect		= new Rectangle( 0, 0, this.image.getWidth(), this.image.getHeight() );
		AffineTransform	rotate		= AffineTransform.getRotateInstance( Math.toRadians( angle ), 0, 0 );
		Shape			rotated		= rotate.createTransformedShape( rect );
		Rectangle		bounds		= rotated.getBounds();
		int				newWidth	= Double.valueOf( bounds.getWidth() ).intValue();
		int				newHeight	= Double.valueOf( bounds.getHeight() ).intValue();

		AffineTransform	transform	= AffineTransform.getRotateInstance( Math.toRadians( angle ), newWidth / 2, newHeight / 2 );
		transform.translate( ( newWidth - oldWidth ) / 2, ( newHeight - oldHeight ) / 2 );
		return rotateImage( transform, newWidth, newHeight, interpolation );
	}

	/**
	 * Rotates around an explicit pivot using nearest-neighbor interpolation.
	 *
	 * @param x     The pivot x coordinate
	 * @param y     The pivot y coordinate
	 * @param angle The clockwise angle in degrees
	 *
	 * @return This image for method chaining
	 */
	public BoxImage rotate( double x, double y, double angle ) {
		return rotate( x, y, angle, "nearest" );
	}

	/**
	 * Rotates around an explicit pivot and expands the canvas to the rotated bounds.
	 * The bounds are translated to the new canvas origin so that no content is clipped.
	 *
	 * @param x             The pivot x coordinate
	 * @param y             The pivot y coordinate
	 * @param angle         The clockwise angle in degrees
	 * @param interpolation nearest, bilinear, or bicubic
	 *
	 * @return This image for method chaining
	 */
	public BoxImage rotate( double x, double y, double angle, String interpolation ) {
		AffineTransform	rotation	= AffineTransform.getRotateInstance( Math.toRadians( angle ), x, y );
		Rectangle		bounds		= rotation.createTransformedShape( new Rectangle( 0, 0, getWidth(), getHeight() ) ).getBounds();
		AffineTransform	transform	= AffineTransform.getTranslateInstance( -bounds.getX(), -bounds.getY() );
		transform.concatenate( rotation );
		return rotateImage( transform, bounds.width, bounds.height, interpolation );
	}

	private BoxImage rotateImage( AffineTransform transform, int width, int height, String interpolation ) {
		if ( interpolation == null || ! ( interpolation.equalsIgnoreCase( "nearest" ) || interpolation.equalsIgnoreCase( "bilinear" )
		    || interpolation.equalsIgnoreCase( "bicubic" ) ) ) {
			throw new BoxRuntimeException( "ImageRotate interpolation must be nearest, bilinear, or bicubic." );
		}
		BufferedImage	rotatedImage	= new BufferedImage( width, height, this.image.getBufferedImage().getType() );
		Graphics2D		rotatedGraphics	= rotatedImage.createGraphics();
		try {
			rotatedGraphics.fillRect( 0, 0, width, height );
			rotatedGraphics.setRenderingHint( RenderingHints.KEY_INTERPOLATION, EnumConverterUtil.getInterpolation( interpolation ) );
			rotatedGraphics.drawImage( this.image.getBufferedImage(), transform, null );
		} finally {
			rotatedGraphics.dispose();
		}
		this.image = new Image( rotatedImage );
		this.cacheGraphics();
		return this;
	}

	/**
	 * Overlays another image on top of this image using the specified composite rule and transparency.
	 *
	 * @param toOverlay    The BoxImage to overlay on this image
	 * @param overlayRule  The composite rule (e.g., "normal", "multiply", "screen")
	 * @param transparency The transparency level (0.0 to 1.0, where 1.0 is fully opaque)
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage overlay( BoxImage toOverlay, String overlayRule, double transparency ) {
		AlphaComposite	overlayComposite	= AlphaComposite.getInstance( EnumConverterUtil.getOveralyRule( overlayRule ), ( float ) transparency );
		Composite		original			= this.graphics.getComposite();

		this.graphics.setComposite( overlayComposite );
		this.graphics.drawImage( toOverlay.getBufferedImage(), 0, 0, null );

		this.graphics.setComposite( original );

		return this;
	}

	/**
	 * Converts the image to grayscale.
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage grayScale() {
		BufferedImage	grayImage	= new BufferedImage( this.image.getWidth(), this.image.getHeight(), BufferedImage.TYPE_BYTE_GRAY );
		Graphics2D		g			= grayImage.createGraphics();
		g.drawImage( this.image.getBufferedImage(), 0, 0, null );

		this.image		= new Image( grayImage );
		this.graphics	= g;
		this.setDrawingColor( this.drawingColor );
		this.setBackgroundColor( this.backgroundColor );

		return this;
	}

	/**
	 * Reads every pixel of the image, as rows from top to bottom.
	 * <ul>
	 * <li><code>luma</code>: each pixel is a number from 0 to 255, computed as
	 * <code>(77r + 150g + 29b + 128) &gt;&gt; 8</code>, the weights Java2D uses for grayscale images.
	 * Alpha is ignored.</li>
	 * <li><code>rgba</code>: each pixel is an array <code>[r, g, b, a]</code> of numbers from 0 to 255.</li>
	 * </ul>
	 * Grayscale images report their stored gray level, so <code>r == g == b</code>.
	 * The MatchBox backend returns the same values.
	 *
	 * @param mode "luma" (default) or "rgba"
	 *
	 * @return An array of rows, each an array of pixels
	 */
	public Array getPixels( String mode ) {
		String normalized = mode == null || mode.isBlank() ? "luma" : mode.trim().toLowerCase();
		if ( !normalized.equals( "luma" ) && !normalized.equals( "rgba" ) ) {
			throw new BoxRuntimeException( "Unsupported pixel mode '" + mode + "': use luma or rgba" );
		}
		boolean			rgba			= normalized.equals( "rgba" );
		BufferedImage	bufferedImage	= this.image.getBufferedImage();
		int				width			= bufferedImage.getWidth();
		int				height			= bufferedImage.getHeight();
		// getRGB() on TYPE_BYTE_GRAY applies a gamma conversion; read the stored gray level instead
		Raster			grayRaster		= bufferedImage.getType() == BufferedImage.TYPE_BYTE_GRAY ? bufferedImage.getRaster() : null;
		Array			rows			= new Array( height );
		int[]			argbRow			= new int[ width ];
		int[]			grayRow			= new int[ width ];
		for ( int y = 0; y < height; y++ ) {
			if ( grayRaster != null ) {
				grayRaster.getSamples( 0, y, width, 1, 0, grayRow );
			} else {
				bufferedImage.getRGB( 0, y, width, 1, argbRow, 0, width );
			}
			Array row = new Array( width );
			for ( int x = 0; x < width; x++ ) {
				int a, r, g, b;
				if ( grayRaster != null ) {
					a	= 255;
					r	= g = b = grayRow[ x ];
				} else {
					int argb = argbRow[ x ];
					a	= ( argb >>> 24 ) & 0xFF;
					r	= ( argb >> 16 ) & 0xFF;
					g	= ( argb >> 8 ) & 0xFF;
					b	= argb & 0xFF;
				}
				if ( rgba ) {
					row.add( Array.of( r, g, b, a ) );
				} else {
					row.add( ( 77 * r + 150 * g + 29 * b + 128 ) >> 8 );
				}
			}
			rows.add( row );
		}
		return rows;
	}

	/**
	 * Retrieves the EXIF metadata for this image as a struct.
	 *
	 * @return A struct containing EXIF metadata tags and values, or an empty struct if no EXIF data exists
	 */
	public IStruct getExifMetaData() {
		if ( metadata == null || !metadata.hasChanges() ) {
			return exifData;
		}
		// Overlay the tags set on this image on top of what the source file had
		IStruct merged = new Struct( Struct.TYPES.LINKED );
		merged.putAll( exifData );
		merged.putAll( metadata.getExif() );
		return merged;
	}

	/**
	 * Sets an EXIF tag to be written with the image. The tag is applied to the encoded bytes in
	 * {@link #write()}, {@link #toByteArray()} and {@link #toBase64String()}; the pixels are not
	 * touched. Tag names accept the display names the getters return ({@code Date/Time Original})
	 * and the specification names ({@code DateTimeOriginal}). A null value removes a tag set earlier.
	 *
	 * @param tagName The EXIF tag
	 * @param value   String, number, date or array
	 *
	 * @return This BoxImage instance for method chaining
	 *
	 * @throws BoxRuntimeException For an unknown tag or a value that cannot be converted
	 */
	public BoxImage setExifTag( String tagName, Object value ) {
		metadata().setExifTag( tagName, value );
		return this;
	}

	/**
	 * Sets several EXIF tags from a struct of tag name to value; see {@link #setExifTag}.
	 *
	 * @param tags The tags
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage setExifMetaData( IStruct tags ) {
		metadata().setExifMetaData( tags );
		return this;
	}

	/**
	 * Sets an IPTC tag to be written with the image; see {@link #setExifTag} for when it is applied.
	 * Repeatable tags such as Keywords take an array.
	 *
	 * @param tagName The IPTC tag
	 * @param value   String, number, date or array
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage setIPTCTag( String tagName, Object value ) {
		metadata().setIPTCTag( tagName, value );
		return this;
	}

	/**
	 * Sets several IPTC tags from a struct of tag name to value; see {@link #setIPTCTag}.
	 *
	 * @param tags The tags
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage setIPTCMetaData( IStruct tags ) {
		metadata().setIPTCMetaData( tags );
		return this;
	}

	/**
	 * Sets the XMP packet to be written with the image; see {@link #setExifTag} for when it is applied.
	 *
	 * @param xmp The XMP as XML, or null to remove a packet set earlier
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage setXMP( String xmp ) {
		metadata().setXMP( xmp );
		return this;
	}

	/**
	 * @return The XMP packet set on this image, or an empty string
	 */
	public String getXMP() {
		return metadata == null ? "" : metadata.getXMP();
	}

	/**
	 * Removes metadata set on this image with the setter methods. Source metadata is not written
	 * by {@link #write()} in the first place, so this only undoes earlier setters.
	 *
	 * @param types Any of exif, iptc, xmp, icc or all
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage removeMetadata( String... types ) {
		if ( metadata != null ) {
			metadata.remove( types );
		}
		return this;
	}

	/**
	 * The metadata set on this image so far, or null if no setter has been called.
	 *
	 * @return The pending metadata
	 */
	public BoxImageMetadata getPendingMetadata() {
		return metadata;
	}

	private BoxImageMetadata metadata() {
		if ( metadata == null ) {
			metadata = BoxImageMetadata.empty();
		}
		return metadata;
	}

	/**
	 * Applies the metadata set on this image to encoded image bytes, if any was set.
	 *
	 * @param encoded The encoded image
	 *
	 * @return The bytes to write
	 */
	private byte[] applyMetadata( byte[] encoded ) {
		if ( metadata == null || !metadata.hasChanges() ) {
			return encoded;
		}
		return metadata.applyTo( encoded );
	}

	/**
	 * Retrieves the IPTC metadata for this image as a struct.
	 *
	 * @return A struct containing IPTC metadata tags and values, or an empty struct if no IPTC data exists
	 *
	 * @throws ImageProcessingException If metadata cannot be processed
	 * @throws FileNotFoundException    If the source image file cannot be found
	 * @throws IOException              If an I/O error occurs reading metadata
	 */
	public IStruct getIPTCMetaData() throws ImageProcessingException, FileNotFoundException, IOException {
		if ( metadata == null || !metadata.hasChanges() ) {
			return iptcData;
		}
		IStruct merged = new Struct( Struct.TYPES.LINKED );
		merged.putAll( iptcData );
		merged.putAll( metadata.getIPTC() );
		return merged;
	}

	/**
	 * Retrieves a specific EXIF metadata tag value by name.
	 *
	 * @param tagName The name of the EXIF tag to retrieve (e.g., "Model", "DateTimeOriginal")
	 *
	 * @return The value of the specified EXIF tag, or null if the tag doesn't exist
	 *
	 * @throws ImageProcessingException If metadata cannot be processed
	 * @throws FileNotFoundException    If the source image file cannot be found
	 * @throws IOException              If an I/O error occurs reading metadata
	 */
	public Object getExifMetaDataTag( String tagName ) throws ImageProcessingException, FileNotFoundException, IOException {
		if ( metadata != null && metadata.hasChanges() ) {
			Object pending = metadata.getExifTag( tagName );
			if ( pending != null ) {
				return pending;
			}
		}
		return exifData.get( tagName );
	}

	/**
	 * Retrieves a specific IPTC metadata tag value by name.
	 *
	 * @param tagName The name of the IPTC tag to retrieve (e.g., "Caption", "Keywords")
	 *
	 * @return The value of the specified IPTC tag, or null if the tag doesn't exist
	 *
	 * @throws ImageProcessingException If metadata cannot be processed
	 * @throws FileNotFoundException    If the source image file cannot be found
	 * @throws IOException              If an I/O error occurs reading metadata
	 */
	public Object getIPTCMetaDataTag( String tagName ) throws ImageProcessingException, FileNotFoundException, IOException {
		if ( metadata != null && metadata.hasChanges() ) {
			Object pending = metadata.getIPTCTag( tagName );
			if ( pending != null ) {
				return pending;
			}
		}
		return iptcData.get( tagName );
	}

	/**
	 * Creates a copy of this image.
	 *
	 * @return A new BoxImage instance containing a copy of this image's data
	 */
	public BoxImage copy() {
		BoxImage newImage = new BoxImage( getWidth(), getHeight(), ImageType.ARGB, "black" );

		newImage.drawImage( this, 0, 0 );

		return newImage;
	}

	/**
	 * Draws an arc on the image.
	 *
	 * @param x          The x-coordinate of the upper-left corner of the bounding rectangle
	 * @param y          The y-coordinate of the upper-left corner of the bounding rectangle
	 * @param width      The width of the bounding rectangle
	 * @param height     The height of the bounding rectangle
	 * @param startAngle The starting angle in degrees (0 = 3 o'clock position)
	 * @param archAngle  The angular extent of the arc in degrees
	 * @param filled     true to fill the arc, false to draw only the outline
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage drawArc( int x, int y, int width, int height, int startAngle, int archAngle, boolean filled ) {

		if ( filled ) {
			this.graphics.fillArc( x, y, width, height, startAngle, archAngle );
		} else {
			this.graphics.drawArc( x, y, width, height, startAngle, archAngle );
		}

		return this;
	}

	/**
	 * Draws a cubic Bézier curve on the image.
	 *
	 * @param x1     The x-coordinate of the starting point
	 * @param y1     The y-coordinate of the starting point
	 * @param ctrlx1 The x-coordinate of the first control point
	 * @param ctrly1 The y-coordinate of the first control point
	 * @param ctrlx2 The x-coordinate of the second control point
	 * @param ctrly2 The y-coordinate of the second control point
	 * @param x2     The x-coordinate of the ending point
	 * @param y2     The y-coordinate of the ending point
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage drawCubicCurve( int x1, int y1, int ctrlx1, int ctrly1, int ctrlx2, int ctrly2, int x2, int y2 ) {
		this.graphics.draw( new CubicCurve2D.Double( x1, y1, ctrlx1, ctrly1, ctrlx2, ctrly2, x2, y2 ) );

		return this;
	}

	/**
	 * Draws a line between two points on the image.
	 *
	 * @param x1 The x-coordinate of the starting point
	 * @param y1 The y-coordinate of the starting point
	 * @param x2 The x-coordinate of the ending point
	 * @param y2 The y-coordinate of the ending point
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage drawLine( int x1, int y1, int x2, int y2 ) {
		this.graphics.drawLine( x1, y1, x2, y2 );

		return this;
	}

	/**
	 * Draws multiple connected lines or a polygon on the image.
	 *
	 * @param xCoords   An array of x-coordinates for the points
	 * @param yCoords   An array of y-coordinates for the points
	 * @param isPolygon true to close the shape as a polygon, false for a polyline
	 * @param filled    true to fill the polygon (only applies if isPolygon is true), false to draw only the outline
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage drawLines( Array xCoords, Array yCoords, boolean isPolygon, boolean filled ) {
		int[]	xPoints	= xCoords.stream().mapToInt( IntegerCaster::cast ).toArray();
		int[]	yPoints	= yCoords.stream().mapToInt( IntegerCaster::cast ).toArray();

		if ( !isPolygon ) {
			this.graphics.drawPolyline( xPoints, yPoints, xCoords.size() );
			return this;
		}

		if ( filled ) {
			this.graphics.fillPolygon( xPoints, yPoints, xCoords.size() );
		} else {
			this.graphics.drawPolygon( xPoints, yPoints, xCoords.size() );
		}

		return this;
	}

	/**
	 * Draws a quadratic Bézier curve on the image.
	 *
	 * @param ctrlx1 The x-coordinate of the control point
	 * @param ctrly1 The y-coordinate of the control point
	 * @param x1     The x-coordinate of the starting point
	 * @param y1     The y-coordinate of the starting point
	 * @param x2     The x-coordinate of the ending point
	 * @param y2     The y-coordinate of the ending point
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage drawQuadraticCurve( int ctrlx1, int ctrly1, int x1, int y1, int x2, int y2 ) {
		this.graphics.draw( new QuadCurve2D.Double( ctrlx1, ctrly1, x1, y1, x2, y2 ) );

		return this;
	}

	/**
	 * Draws text on the image at the specified coordinates.
	 *
	 * @param str The text string to draw
	 * @param x   The x-coordinate of the baseline of the text
	 * @param y   The y-coordinate of the baseline of the text
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage drawText( String str, int x, int y ) {
		this.graphics.drawString( str, x, y );
		return this;
	}

	/**
	 * Sets the drawing stroke properties for subsequent drawing operations.
	 *
	 * @param strokeConfig A struct containing stroke properties:
	 *                     - width: The stroke width (float)
	 *                     - endCaps: The end cap style ("butt", "round", "square")
	 *                     - lineJoins: The line join style ("miter", "round", "bevel")
	 *                     - miterLimit: The miter limit (float)
	 *                     - dashArray: An array of dash pattern lengths (array)
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage setDrawingStroke( IStruct strokeConfig ) {
		StrokeBuilder builder = new StrokeBuilder();

		if ( strokeConfig.containsKey( KeyDictionary.width ) ) {
			builder.width( FloatCaster.cast( strokeConfig.get( KeyDictionary.width ) ) );
		}

		if ( strokeConfig.containsKey( KeyDictionary.endCaps ) ) {
			builder.endCaps( EnumConverterUtil.getEndCapInt( StringCaster.cast( strokeConfig.get( KeyDictionary.endCaps ) ) ) );
		}

		if ( strokeConfig.containsKey( KeyDictionary.lineJoins ) ) {
			builder.lineJoins( EnumConverterUtil.getLineJoinsInt( StringCaster.cast( strokeConfig.get( KeyDictionary.lineJoins ) ) ) );
		}

		if ( strokeConfig.containsKey( KeyDictionary.miterLimit ) ) {
			builder.miterLimit( FloatCaster.cast( strokeConfig.get( KeyDictionary.miterLimit ) ) );
		}

		if ( strokeConfig.containsKey( KeyDictionary.dashArray ) ) {
			Float[]	floats			= ArrayCaster.cast( strokeConfig.get( KeyDictionary.dashArray ) ).toArray( new Float[] {} );
			float[]	actualFloats	= new float[ floats.length ];

			// yuck
			for ( int i = 0; i < floats.length; i++ ) {
				actualFloats[ i ] = floats[ i ].floatValue();
			}

			builder.dashArray( actualFloats );
		}

		if ( strokeConfig.containsKey( KeyDictionary.dashPhase ) ) {
			builder.dashPhase( FloatCaster.cast( strokeConfig.get( KeyDictionary.dashPhase ) ) );
		}

		this.graphics.setStroke( builder.build() );

		return this;
	}

	/**
	 * Sets the drawing transparency for subsequent drawing operations.
	 *
	 * @param transparency The transparency percentage (0.0 to 100.0, where 0.0 is fully transparent and 100.0 is fully opaque)
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage setDrawingTransparency( double transparency ) {
		AlphaComposite composite = AlphaComposite.getInstance( AlphaComposite.SRC_OVER, ( float ) ( transparency / 100.0 ) );
		this.graphics.setComposite( composite );
		return this;
	}

	/**
	 * Shears the image along the specified dimension.
	 *
	 * @param amount The amount of shear to apply
	 * @param dim    The dimension to shear along (HEIGHT or WIDTH)
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage shear( double amount, Dimension dim ) {
		Rectangle		rect	= new Rectangle( 0, 0, this.image.getWidth(), this.image.getHeight() );
		AffineTransform	shear;
		if ( dim == Dimension.HEIGHT ) {
			shear = AffineTransform.getShearInstance( 0, amount );
		} else {
			shear = AffineTransform.getShearInstance( amount, 0 );
		}
		Shape			sheared			= shear.createTransformedShape( rect );
		Rectangle		bounds			= sheared.getBounds();
		int				newWidth		= Double.valueOf( bounds.getWidth() ).intValue();
		int				newHeight		= Double.valueOf( bounds.getHeight() ).intValue();

		BufferedImage	resizedImage	= new BufferedImage( newWidth, newHeight,
		    this.image.getBufferedImage().getType() );
		Graphics2D		resizedGraphics	= resizedImage.createGraphics();

		resizedGraphics.fillRect( 0, 0, newWidth, newHeight );
		resizedGraphics.setTransform( shear );
		resizedGraphics.drawImage( this.image.getBufferedImage(), 0, 0, null );
		resizedGraphics.dispose();

		this.image = new Image( resizedImage );
		this.cacheGraphics();
		if ( dim == Dimension.HEIGHT ) {
			this.graphics.shear( 0, amount );
		} else {
			this.graphics.shear( amount, 0 );
		}

		return this;
	}

	/**
	 * Sharpens the image by applying a convolution kernel.
	 *
	 * @param gain The sharpening intensity (0.0 to 10.0, where higher values produce more sharpening)
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage sharpen( double gain ) {
		float	step	= 0.1f;
		float	num		= step * ( float ) gain;
		float	center	= 1f + ( float ) ( num * 8f );
		Kernel	kernel	= new Kernel( 3, 3,
		    new float[] {
		        -num, -num, -num,
		        -num, center, -num,
		        -num, -num, -num } );

		this.image = new Image( new ConvolveOp( kernel ).filter( this.image.getBufferedImage(), null ) );
		this.cacheGraphics();

		return this;
	}

	/**
	 * Draws text on the image with font styling applied.
	 *
	 * @param str        The text string to draw
	 * @param x          The x-coordinate of the baseline of the text
	 * @param y          The y-coordinate of the baseline of the text
	 * @param fontConfig A struct containing font properties:
	 *                   - font: The font family name (string)
	 *                   - file: Path to a .ttf or .otf font file (string). Used instead of font when present.
	 *                   - style: The font style ("plain", "bold", "italic", "bolditalic")
	 *                   - size: The font size in points (integer)
	 *                   - strikeThrough: Whether to apply strikethrough (boolean)
	 *                   - underline: Whether to underline the text (boolean)
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage drawText( String str, int x, int y, IStruct fontConfig ) {
		this.graphics.setFont( this.buildFont( fontConfig ) );

		this.drawText( str, x, y );

		this.graphics.setFont( null );

		return this;
	}

	/**
	 * Resolves a font attribute struct into a {@link Font}. Shared by drawing and measuring text so both always agree.
	 *
	 * @param fontConfig A struct with the keys font, style, size, strikeThrough and underline (see {@link #drawText(String, int, int, IStruct)})
	 *
	 * @return The resolved font
	 *
	 * @throws BoxRuntimeException If the style is not one of plain, bold, italic or bolditalic
	 */
	private Font buildFont( IStruct fontConfig ) {
		Map<TextAttribute, Object> attr = new HashMap<TextAttribute, Object>();

		attr.put( TextAttribute.FONT, DEFAULT_FONT_FAMILY );
		attr.put( TextAttribute.POSTURE, TextAttribute.POSTURE_REGULAR );
		attr.put( TextAttribute.STRIKETHROUGH, false );
		attr.put( TextAttribute.UNDERLINE, false );

		String family = fontConfig.getAsString( KeyDictionary.font );
		if ( family != null ) {
			attr.put( TextAttribute.FAMILY, family );
		}

		String style = fontConfig.getAsString( KeyDictionary.style );
		if ( style != null && !style.equalsIgnoreCase( "plain" ) ) {
			if ( style.equalsIgnoreCase( "bold" ) ) {
				attr.put( TextAttribute.WEIGHT, TextAttribute.WEIGHT_BOLD );
			} else if ( style.equalsIgnoreCase( "italic" ) ) {
				attr.put( TextAttribute.POSTURE, TextAttribute.POSTURE_OBLIQUE );
			} else if ( style.equalsIgnoreCase( "bolditalic" ) ) {
				attr.put( TextAttribute.WEIGHT, TextAttribute.WEIGHT_BOLD );
				attr.put( TextAttribute.POSTURE, TextAttribute.POSTURE_OBLIQUE );
			} else {
				throw new BoxRuntimeException( "You must supply one of bold, italic, bolditalic, or plain as a font style" );
			}
		}

		CastAttempt<Integer> size = IntegerCaster.attempt( fontConfig.get( KeyDictionary.size ) );
		if ( size.wasSuccessful() ) {
			attr.put( TextAttribute.SIZE, size.get() );
		}

		CastAttempt<Boolean> strikeThrough = BooleanCaster.attempt( fontConfig.get( KeyDictionary.strikeThrough ) );
		if ( strikeThrough.wasSuccessful() ) {
			attr.put( TextAttribute.STRIKETHROUGH, strikeThrough.get() );
		}

		CastAttempt<Boolean> underline = BooleanCaster.attempt( fontConfig.get( KeyDictionary.underline ) );
		if ( underline.wasSuccessful() && underline.get() ) {
			attr.put( TextAttribute.UNDERLINE, TextAttribute.UNDERLINE_ON );
		}

		String file = fontConfig.getAsString( KeyDictionary.file );
		if ( file != null ) {
			if ( file.isBlank() ) {
				throw new BoxRuntimeException( "The font file path is empty." );
			}
			// A font file is used as is; deriving from it avoids depending on a family name lookup
			attr.remove( TextAttribute.FAMILY );
			attr.remove( TextAttribute.FONT );
			attr.putIfAbsent( TextAttribute.SIZE, 12f );
			return FontUtil.load( Path.of( file ) ).deriveFont( attr );
		}

		return new Font( attr );
	}

	/**
	 * Measures a single line of text as {@link #drawText(String, int, int, IStruct)} would render it.
	 *
	 * @param str        The text to measure
	 * @param fontConfig Optional font attribute struct (font, style, size, strikeThrough, underline). Null uses the defaults.
	 *
	 * @return A struct with width (advance in pixels), height (ascent + descent), ascent, descent and leading
	 */
	public IStruct measureText( String str, IStruct fontConfig ) {
		Font	font	= fontConfig == null ? this.graphics.getFont() : this.buildFont( fontConfig );
		var		frc		= this.graphics.getFontRenderContext();
		var		metrics	= font.getLineMetrics( str, frc );
		double	width	= str.isEmpty() ? 0 : font.getStringBounds( str, frc ).getWidth();

		IStruct	result	= new Struct();
		result.put( KeyDictionary.width, width );
		result.put( KeyDictionary.height, ( double ) ( metrics.getAscent() + metrics.getDescent() ) );
		result.put( KeyDictionary.ascent, ( double ) metrics.getAscent() );
		result.put( KeyDictionary.descent, ( double ) metrics.getDescent() );
		result.put( KeyDictionary.leading, ( double ) metrics.getLeading() );
		return result;
	}

	/**
	 * Resizes the image to the specified dimensions.
	 *
	 * @param width          The target width in pixels
	 * @param height         The target height in pixels
	 * @param interpolcation The interpolation method ("bicubic", "bilinear", "nearest")
	 * @param blurFactor     The blur factor (currently unused, reserved for future use)
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage resize( int width, int height, String interpolcation, int blurFactor ) {
		BufferedImage	resizedImage	= new BufferedImage( width, height, this.image.getBufferedImage().getType() );
		Graphics2D		resizedGraphics	= resizedImage.createGraphics();

		resizedGraphics.setRenderingHint( RenderingHints.KEY_INTERPOLATION, EnumConverterUtil.getInterpolation( interpolcation ) );

		resizedGraphics.drawImage( this.image.getBufferedImage(), 0, 0, width, height, null );
		resizedGraphics.dispose();

		this.image = new Image( resizedImage );
		this.cacheGraphics();

		return this;
	}

	/**
	 * Draws an oval on the image.
	 *
	 * @param x      The x-coordinate of the upper-left corner of the bounding rectangle
	 * @param y      The y-coordinate of the upper-left corner of the bounding rectangle
	 * @param width  The width of the bounding rectangle
	 * @param height The height of the bounding rectangle
	 * @param filled true to fill the oval, false to draw only the outline
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage drawOval( int x, int y, int width, int height, boolean filled ) {
		if ( filled ) {
			this.graphics.fillOval( x, y, width, height );
		} else {
			this.graphics.drawOval( x, y, width, height );
		}

		return this;
	}

	/**
	 * Draws a beveled rectangle with 3D effect on the image.
	 *
	 * @param x      The x-coordinate of the upper-left corner
	 * @param y      The y-coordinate of the upper-left corner
	 * @param width  The width of the rectangle
	 * @param height The height of the rectangle
	 * @param raised true for a raised bevel, false for a lowered bevel
	 * @param filled true to fill the rectangle, false to draw only the outline
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage drawBeveledRect( int x, int y, int width, int height, boolean raised, boolean filled ) {

		this.drawRect( x, y, width, height, filled );

		Color	originalColor	= this.graphics.getColor();
		Color	highlight		= originalColor.brighter().brighter();
		Color	shadow			= originalColor.darker().darker();

		this.graphics.setColor( raised ? highlight : shadow );
		// top
		this.graphics.drawLine( x, y, x + width, y );
		// left
		this.graphics.drawLine( x, y, x, y + height );

		this.graphics.setColor( raised ? shadow : highlight );

		// right
		this.graphics.drawLine( x + width, y, x + width, y + height );
		// bottom
		this.graphics.drawLine( x, y + height, x + width, y + height );

		this.graphics.setColor( originalColor );

		return this;
	}

	/**
	 * Creates a copy of a rectangular region of this image.
	 *
	 * @param x      The x-coordinate of the region to copy
	 * @param y      The y-coordinate of the region to copy
	 * @param width  The width of the region to copy
	 * @param height The height of the region to copy
	 * @param dx     The x-offset for optional secondary draw (0 for none)
	 * @param dy     The y-offset for optional secondary draw (0 for none)
	 *
	 * @return A new BoxImage containing the copied region
	 */
	public BoxImage copy( int x, int y, int width, int height, int dx, int dy ) {
		BoxImage newImage = new BoxImage( width, height, ImageType.ARGB, "black" );

		newImage.drawImage( this, -x, -y );

		if ( dx != 0 || dy != 0 ) {
			newImage.drawImage( this, dx, dy );
		}

		return newImage;
	}

	/**
	 * Draws another BoxImage onto this image at the specified coordinates.
	 *
	 * @param image The BoxImage to draw
	 * @param x     The x-coordinate where the image should be drawn
	 * @param y     The y-coordinate where the image should be drawn
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage drawImage( BoxImage image, int x, int y ) {
		this.graphics.drawImage( image.getBufferedImage(), new AffineTransform( 1f, 0f, 0f, 1f, x, y ), null );

		return this;
	}

	/**
	 * Gets the underlying Java BufferedImage.
	 *
	 * @return The BufferedImage wrapped by this BoxImage
	 */
	public BufferedImage getBufferedImage() {
		return this.image.getBufferedImage();
	}

	/**
	 * Writes the image back to its original source path.
	 * Uses the path from which the image was loaded. If the image was not loaded from a file
	 * (e.g., created from scratch or from a BufferedImage), this method will throw an exception.
	 *
	 * @return This BoxImage instance for method chaining
	 *
	 * @throws BoxRuntimeException If the image has no source path or cannot be saved
	 */
	public BoxImage write() {
		if ( this.sourcePath == null || this.sourcePath.isEmpty() ) {
			throw new BoxRuntimeException( "Cannot write image: no source path available. Use write(path) to specify a destination." );
		}

		// If sourcePath is a URI, extract the file path
		String path = this.sourcePath;
		if ( path.startsWith( "file:" ) ) {
			try {
				path = new URI( path ).getPath();
			} catch ( URISyntaxException e ) {
				throw new BoxRuntimeException( "Invalid source path URI: " + path, e );
			}
		}

		return write( path );
	}

	/**
	 * Writes the image to a file at the specified path.
	 * Automatically creates parent directories if they don't exist.
	 * Currently saves as PNG format.
	 *
	 * @param path The file path where the image should be saved
	 *
	 * @return This BoxImage instance for method chaining
	 *
	 * @throws BoxRuntimeException If the image cannot be saved
	 */
	public BoxImage write( String path ) {
		try {
			File	targetFile	= new File( path );
			File	parentDir	= targetFile.getParentFile();
			if ( parentDir != null && !parentDir.exists() ) {
				FileSystemUtil.createDirectory( parentDir.getAbsolutePath() );
			}
			String format = getFormatFromPath( path );
			if ( metadata != null && metadata.hasChanges() ) {
				// Encode in memory, stamp the metadata onto the encoded bytes, then write the file
				ByteArrayOutputStream encoded = new ByteArrayOutputStream();
				if ( !ImageIO.write( prepareForFormat( this.image.getBufferedImage(), format ), format, encoded ) ) {
					throw new BoxRuntimeException( "No suitable ImageIO writer found for format: " + format );
				}
				java.nio.file.Files.write( targetFile.toPath(), applyMetadata( encoded.toByteArray() ) );
			} else if ( !ImageIO.write( prepareForFormat( this.image.getBufferedImage(), format ), format, targetFile ) ) {
				throw new BoxRuntimeException( "No suitable ImageIO writer found for format: " + format );
			}
		} catch ( BoxRuntimeException e ) {
			throw e;
		} catch ( Exception e ) {
			throw new BoxRuntimeException( "Unable to save image", e );
		} catch ( Error e ) {
			String format = getFormatFromPath( path );
			throw new BoxRuntimeException( "Native library required to write format [" + format + "] is not available on this platform", e );
		}

		return this;
	}

	/**
	 * Crops the image to the specified rectangular region.
	 *
	 * @param x      The x-coordinate of the upper-left corner of the crop region
	 * @param y      The y-coordinate of the upper-left corner of the crop region
	 * @param width  The width of the crop region
	 * @param height The height of the crop region
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage crop( int x, int y, int width, int height ) {
		this.image.crop( x, y, width, height );

		return this;
	}

	/**
	 * Inverts the colors of the image to create a negative effect.
	 * Each RGB value is subtracted from 255, while preserving alpha transparency.
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage negative() {
		BufferedImage bufferedImage = this.image.getBufferedImage();
		// Convert to negative
		for ( int y = 0; y < this.image.getHeight(); y++ ) {
			for ( int x = 0; x < this.image.getWidth(); x++ ) {
				int	p	= bufferedImage.getRGB( x, y );
				int	a	= ( p >> 24 ) & 0xff;
				int	r	= ( p >> 16 ) & 0xff;
				int	g	= ( p >> 8 ) & 0xff;
				int	b	= p & 0xff;

				// subtract RGB from 255
				r	= 255 - r;
				g	= 255 - g;
				b	= 255 - b;

				// set new RGB value
				p	= ( a << 24 ) | ( r << 16 ) | ( g << 8 ) | b;
				bufferedImage.setRGB( x, y, p );
			}
		}

		return this;
	}

	/**
	 * Adds a solid color border around the image.
	 *
	 * @param thickness The thickness of the border in pixels
	 * @param color     The color name or hex code for the border
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage addBorder( int thickness, String color ) {
		Image			next	= new Image( this.image.getWidth() + ( thickness * 2 ), this.image.getHeight() + ( thickness * 2 ) );
		BufferedImage	bfImage	= next.getBufferedImage();
		Graphics2D		g		= bfImage.createGraphics();

		g.setColor( ColorUtil.parse( color ) );
		g.fillRect( 0, 0, bfImage.getWidth(), bfImage.getHeight() );

		g.drawImage( this.image.getBufferedImage(), thickness, thickness, null );

		this.image		= next;
		this.graphics	= g;

		return this;
	}

	/**
	 * Transposes (flips or rotates) the image according to the specified operation.
	 *
	 * @param transpose The transpose operation ("90", "180", "270", "flipHorizontal", "flipVertical")
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage transpose( String transpose ) {
		// TODO transfer colors and strokes
		if ( transpose.equalsIgnoreCase( "vertical" ) ) {
			AffineTransform tx = AffineTransform.getScaleInstance( 1, -1 );
			tx.translate( 0, -this.image.getHeight() );
			AffineTransformOp op = new AffineTransformOp( tx, AffineTransformOp.TYPE_NEAREST_NEIGHBOR );
			this.image = new Image( op.filter( this.image.getBufferedImage(), null ) );
			this.cacheGraphics();
		} else if ( transpose.equalsIgnoreCase( "horizontal" ) ) {
			AffineTransform tx = AffineTransform.getScaleInstance( -1, 1 );
			tx.translate( -this.image.getWidth(), 0 );
			AffineTransformOp op = new AffineTransformOp( tx, AffineTransformOp.TYPE_NEAREST_NEIGHBOR );
			this.image = new Image( op.filter( this.image.getBufferedImage(), null ) );
			this.cacheGraphics();
		} else if ( transpose.equalsIgnoreCase( "diagonal" ) ) {
			transpose( "90" ).transpose( "horizontal" );
		} else if ( transpose.equalsIgnoreCase( "antidiagonal" ) ) {
			transpose( "270" ).transpose( "horizontal" );
		} else if ( transpose.equalsIgnoreCase( "90" ) ) {
			this.image.rotate( 90 );
		} else if ( transpose.equalsIgnoreCase( "180" ) ) {
			this.image.rotate( 180 );
		} else if ( transpose.equalsIgnoreCase( "270" ) ) {
			this.image.rotate( 270 );
		}

		return this;
	}

	/**
	 * Gets the image data as a byte array, encoded in the format of the source image.
	 * Images without a source format, or whose format cannot be written, are encoded as PNG.
	 *
	 * @return A byte array containing the image data
	 */
	public byte[] getBytes() {
		boolean	hasSource	= this.formatOverride != null
		    || ( this.fileType != null && this.fileType != FileType.Unknown )
		    || ( this.sourcePath != null && !this.sourcePath.isEmpty() );
		String	format		= hasSource ? figureOutFormat() : "png";

		return toByteArray( ImageIO.getImageWritersByFormatName( format ).hasNext() ? format : "png" );
	}

	/**
	 * Clears a rectangular region on the image to transparent.
	 *
	 * @param x      The x-coordinate of the upper-left corner of the region
	 * @param y      The y-coordinate of the upper-left corner of the region
	 * @param width  The width of the region to clear
	 * @param height The height of the region to clear
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage clearRect( int x, int y, int width, int height ) {
		graphics.clearRect( x, y, width, height );

		return this;
	}

	/**
	 * Draws a rounded rectangle on the image.
	 *
	 * @param x         The x-coordinate of the upper-left corner
	 * @param y         The y-coordinate of the upper-left corner
	 * @param width     The width of the rectangle
	 * @param height    The height of the rectangle
	 * @param arcWidth  The horizontal diameter of the arc at the corners
	 * @param arcHeight The vertical diameter of the arc at the corners
	 * @param filled    true to fill the rectangle, false to draw only the outline
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage drawRoundRect( int x, int y, int width, int height, int arcWidth, int arcHeight, boolean filled ) {
		if ( filled ) {
			graphics.fillRoundRect( x, y, width, height, arcWidth, arcHeight );
		} else {
			graphics.drawRoundRect( x, y, width, height, arcWidth, arcHeight );
		}

		return this;
	}

	/**
	 * Draws a rectangle on the image.
	 *
	 * @param x      The x-coordinate of the upper-left corner
	 * @param y      The y-coordinate of the upper-left corner
	 * @param width  The width of the rectangle
	 * @param height The height of the rectangle
	 * @param filled true to fill the rectangle, false to draw only the outline
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage drawRect( int x, int y, int width, int height, boolean filled ) {
		if ( filled ) {
			graphics.fillRect( x, y, width, height );
		} else {
			graphics.drawRect( x, y, width, height );
		}

		return this;
	}

	/**
	 * Fills a rectangle with the current drawing color.
	 *
	 * @param x      The x-coordinate of the upper-left corner
	 * @param y      The y-coordinate of the upper-left corner
	 * @param width  The width of the rectangle
	 * @param height The height of the rectangle
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage fillRect( int x, int y, int width, int height ) {
		graphics.fillRect( x, y, width, height );
		return this;
	}

	/**
	 * Gets the current drawing color.
	 *
	 * @return The current drawing color as a string (name or hex code)
	 */
	public String getDrawingColor() {
		return this.drawingColor;
	}

	/**
	 * Sets the color for subsequent drawing operations.
	 *
	 * @param color The color to set (color name like "red", "blue", or hex code like "#FF0000", "#F00" or "#FF000080"; an unparseable value throws)
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage setDrawingColor( String color ) {
		Color parsed = ColorUtil.parse( color );
		this.drawingColor = color;

		// Leaving gradient mode: fall back to the last solid color before applying the new one
		if ( this.gradient != null ) {
			this.gradient = null;
			graphics.setPaint( graphics.getColor() );
		}

		graphics.setColor( parsed );

		return this;
	}

	/**
	 * Sets a linear gradient as the paint for subsequent fill, stroke and text operations
	 * until {@link #setDrawingColor(String)} is called.
	 *
	 * @param x1        The x-coordinate of the gradient start point
	 * @param y1        The y-coordinate of the gradient start point
	 * @param x2        The x-coordinate of the gradient end point
	 * @param y2        The y-coordinate of the gradient end point
	 * @param colors    Two or more color names or hex codes
	 * @param fractions Optional positions (0 to 1, strictly increasing, one per color). Null spreads the colors evenly.
	 *
	 * @return This BoxImage instance for method chaining
	 *
	 * @throws BoxRuntimeException If the points coincide, fewer than two colors are given, a color is invalid or the fractions are invalid
	 */
	public BoxImage setDrawingGradient( float x1, float y1, float x2, float y2, Array colors, Array fractions ) {
		if ( colors == null || colors.size() < 2 ) {
			throw new BoxRuntimeException( "A gradient needs at least two colors." );
		}
		if ( x1 == x2 && y1 == y2 ) {
			throw new BoxRuntimeException( "The gradient start and end points must be different." );
		}

		Color[] parsed = new Color[ colors.size() ];
		for ( int i = 0; i < parsed.length; i++ ) {
			parsed[ i ] = ColorUtil.parse( StringCaster.cast( colors.get( i ) ) );
		}

		float[] stops = new float[ parsed.length ];
		if ( fractions == null || fractions.isEmpty() ) {
			for ( int i = 0; i < stops.length; i++ ) {
				stops[ i ] = ( float ) i / ( stops.length - 1 );
			}
		} else {
			if ( fractions.size() != parsed.length ) {
				throw new BoxRuntimeException( "fractions must have one entry per color (" + parsed.length + ") but had " + fractions.size() + "." );
			}
			for ( int i = 0; i < stops.length; i++ ) {
				stops[ i ] = FloatCaster.cast( fractions.get( i ) );
				if ( stops[ i ] < 0f || stops[ i ] > 1f || ( i > 0 && stops[ i ] <= stops[ i - 1 ] ) ) {
					throw new BoxRuntimeException( "fractions must be between 0 and 1 and strictly increasing." );
				}
			}
		}

		this.gradient = new LinearGradientPaint( new Point2D.Float( x1, y1 ), new Point2D.Float( x2, y2 ), stops, parsed );
		this.graphics.setPaint( this.gradient );

		return this;
	}

	/**
	 * Sets the background color for subsequent drawing operations.
	 *
	 * @param color The color to set (color name like "white", "black", or hex code)
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage setBackgroundColor( String color ) {
		Color parsed = ColorUtil.parse( color );
		this.backgroundColor = color;
		graphics.setBackground( parsed );

		return this;
	}

	/**
	 * Gets the width of the image in pixels.
	 *
	 * @return The image width
	 */
	public int getWidth() {
		return this.image.getWidth();
	}

	/**
	 * Gets the height of the image in pixels.
	 *
	 * @return The image height
	 */
	public int getHeight() {
		return this.image.getHeight();
	}

	/**
	 * Applies a blur filter to the image.
	 *
	 * @param radius The blur radius (higher values produce more blur)
	 *
	 * @return This BoxImage instance for method chaining
	 */
	public BoxImage blur( Integer radius ) {

		this.image.blur( radius.floatValue() );

		return this;
	}

	/**
	 * Reads WebP data with the bundled pure-Java reader. The native WebP reader does not
	 * support Apple Silicon and may be selected first by ImageIO's global registry.
	 *
	 * @param data WebP image bytes
	 *
	 * @return The decoded image
	 *
	 * @throws IOException If the image cannot be decoded
	 */
	private static BufferedImage readWebP( byte[] data ) throws IOException {
		ImageReader reader = new WebPImageReaderSpi().createReaderInstance( null );
		try ( ImageInputStream input = ImageIO.createImageInputStream( new ByteArrayInputStream( data ) ) ) {
			if ( input == null ) {
				throw new IOException( "Unable to create an input stream for the WebP image" );
			}
			reader.setInput( input );
			return reader.read( 0 );
		} finally {
			reader.dispose();
		}
	}

	/**
	 * Retrieves an InputStream for the given image input URI, which can be a URL or file path.
	 *
	 * @param imageInput The image input as a URI (URL or file path)
	 *
	 * @return An InputStream for the image data
	 *
	 * @throws MalformedURLException If the URL is malformed
	 * @throws IOException           If an I/O error occurs
	 * @throws URISyntaxException    If the URI syntax is incorrect
	 */
	public static InputStream getInputStream( URI imageInput ) throws MalformedURLException, IOException, URISyntaxException {
		if ( imageInput.toString().toLowerCase().startsWith( "http" ) ) {
			return resolveURLToInputStream( imageInput );
		}
		return new FileInputStream( FileSystemUtil.createFileUri( imageInput.toString() ).getPath() );
	}

	/**
	 * Resolves a URL to an InputStream, handling HTTP redirects.
	 *
	 * @param imageInput The image input as a URI
	 *
	 * @return An InputStream for the image data
	 *
	 * @throws MalformedURLException If the URL is malformed
	 * @throws IOException           If an I/O error occurs
	 * @throws URISyntaxException    If the URI syntax is incorrect
	 */
	private static InputStream resolveURLToInputStream( URI imageInput ) throws MalformedURLException, IOException, URISyntaxException {
		URL					url			= imageInput.toURL();
		HttpURLConnection	connection	= null;
		int					responseCode;
		String				newLocation;
		do {
			connection = ( HttpURLConnection ) url.openConnection();
			connection.setInstanceFollowRedirects( false ); // Disable automatic redirects
			responseCode = connection.getResponseCode();

			if ( responseCode >= 300 && responseCode <= 308 && responseCode != 304 ) { // Check for redirect status codes
				newLocation = connection.getHeaderField( "Location" );
				if ( newLocation != null ) {
					url = url.toURI().resolve( newLocation ).toURL(); // Resolve new URL relative to the current one
					connection.disconnect(); // Disconnect previous connection
				} else {
					throw new BoxRuntimeException(
					    "Error retrieving remote image [" + imageInput + "]. A redirect status was received but no Location header found." );
				}
			} else {
				break; // Not a redirect, or an error
			}
		} while ( true );

		return connection.getInputStream();
	}

	/**
	 * Converts a string input to a URI.
	 * If the input is a valid URL, it is converted to a URI.
	 * If not, it is treated as a local file path and converted to a file URI.
	 *
	 * @param input The input string (URL or file path)
	 *
	 * @return The corresponding URI
	 */
	public static URI stringToURI( String input ) {
		// Windows drive paths ("C:\x", "C:/x") must never be parsed as a URI: "C" would be taken as the scheme
		if ( isWindowsDrivePath( input ) ) {
			return windowsPathToURI( input );
		}
		try {
			// Try to parse as a URL (e.g., http://, file://, etc.)
			URI uri = URI.create( input );
			return uri;  // Also handles encoding
		} catch ( Exception e ) {
			// Not a valid URL? Treat as a local file path
			Path path = Paths.get( input );
			return path.toUri();  // Converts to file:// URI
		}
	}

	/**
	 * Is the string a Windows drive path such as <code>C:\x</code> or <code>C:/x</code>?
	 *
	 * @param input The input string
	 *
	 * @return true if it starts with a drive letter, a colon and a slash or backslash
	 */
	public static boolean isWindowsDrivePath( String input ) {
		return input != null && WINDOWS_DRIVE_PATH.matcher( input ).find();
	}

	/**
	 * Is the string an http, https or file URI, as opposed to a local path?
	 *
	 * @param input The input string
	 *
	 * @return true if it starts with <code>http:</code>, <code>https:</code> or <code>file:</code>, ignoring case
	 */
	public static boolean isURISource( String input ) {
		return input != null && URI_SOURCE.matcher( input ).find();
	}

	/**
	 * Converts a Windows drive path to a file URI. Uses <code>Paths.get()</code> on Windows and an
	 * equivalent conversion elsewhere, so the result is the same on every platform.
	 *
	 * @param input A path such as <code>D:\a\x\card.png</code> or <code>C:/x/card.png</code>
	 *
	 * @return The file URI, such as <code>file:///D:/a/x/card.png</code>
	 */
	public static URI windowsPathToURI( String input ) {
		if ( File.separatorChar == '\\' ) {
			return Paths.get( input ).toUri();
		}
		try {
			return new URI( "file", "", "/" + input.replace( '\\', '/' ), null );
		} catch ( URISyntaxException e ) {
			throw new BoxRuntimeException( "Unable to convert path to a URI: " + input, e );
		}
	}

	/**
	 * Splits the image into a grid of tiles based on the specified number of columns and rows.
	 * Any remainder pixels from uneven division are discarded.
	 *
	 * @param columns The number of horizontal tiles to split the image into.
	 * @param rows    The number of vertical tiles to split the image into.
	 *
	 * @return An array of arrays containing BoxImage tiles. The outer array represents rows,
	 *         and each inner array contains the tiles for that row.
	 */
	public Array splitGrid( int columns, int rows ) {
		int				tileWidth	= this.getWidth() / columns;
		int				tileHeight	= this.getHeight() / rows;
		BufferedImage	sourceImage	= this.getBufferedImage();
		Array			result		= new Array();

		for ( int row = 0; row < rows; row++ ) {
			Array rowArray = new Array();
			for ( int col = 0; col < columns; col++ ) {
				BufferedImage	subImage	= sourceImage.getSubimage( col * tileWidth, row * tileHeight, tileWidth, tileHeight );
				BoxImage		tile		= new BoxImage( subImage );
				rowArray.push( tile );
			}
			result.push( rowArray );
		}

		return result;
	}

	/**
	 * Generates a QR code image.
	 *
	 * <p>
	 * The module grid is scaled to the largest whole-pixel module size that fits {@code size}, then stretched to the exact
	 * size with nearest-neighbour sampling so the code stays sharp and scannable.
	 * </p>
	 *
	 * @param text            The text to encode. Must be non-empty.
	 * @param size            Edge length in pixels. Clamped to 16 to 4096.
	 * @param format          The output format, e.g. {@code png}. Must be a format {@code ImageIO} can write.
	 * @param errorCorrection {@code L}, {@code M}, {@code Q} or {@code H}. Forced to {@code H} when a logo is supplied.
	 * @param quietZone       Light margin around the code in modules. Clamped to 0 to 32. The QR specification calls for 4.
	 * @param foreground      Color of the dark modules, a color name or hex code.
	 * @param background      Color of the light modules, a color name or hex code.
	 * @param logo            Optional image drawn in the center of the code. May be null.
	 * @param logoScale       Fraction of the code's edge length the logo covers. Clamped to 0.3.
	 *
	 * @return A new {@link BoxImage} containing the QR code.
	 */
	public static BoxImage generateQRCode( String text, int size, String format, String errorCorrection, int quietZone, String foreground,
	    String background, BoxImage logo, double logoScale ) {
		String normalizedFormat = format == null || format.isBlank() ? "png" : format.trim().toLowerCase();
		if ( !ImageIO.getImageWritersByFormatName( normalizedFormat ).hasNext() ) {
			throw new BoxRuntimeException(
			    "Unable to generate a QR code in format [" + format + "]. Use GetWriteableImageFormats() to see the supported formats." );
		}

		BufferedImage qr = QRCodeUtil.generate( text, size, errorCorrection, quietZone, foreground, background, logo, logoScale );

		return new BoxImage( qr ).setFormat( normalizedFormat );
	}

	/**
	 * Generates a QR code image with the default size, format, error correction, quiet zone and colors.
	 *
	 * @param text The text to encode. Must be non-empty.
	 *
	 * @return A new {@link BoxImage} containing the QR code.
	 */
	public static BoxImage generateQRCode( String text ) {
		return generateQRCode( text, QRCodeUtil.DEFAULT_SIZE, "png", "M", QRCodeUtil.DEFAULT_QUIET_ZONE, "black", "white", null,
		    QRCodeUtil.DEFAULT_LOGO_SCALE );
	}

	/**
	 * Reads the QR code in this image.
	 *
	 * @return The decoded text, or an empty string if no QR code was found
	 */
	public String readQRCode() {
		return readQRCode( true );
	}

	/**
	 * Reads the QR code in this image.
	 *
	 * @param tryHarder When true, spends more effort finding the code and also tries light-on-dark codes
	 *
	 * @return The decoded text, or an empty string if no QR code was found
	 */
	public String readQRCode( boolean tryHarder ) {
		return QRCodeUtil.decode( this.image.getBufferedImage(), tryHarder );
	}

	/**
	 * Generates a CAPTCHA image with distorted text.
	 *
	 * <p>
	 * The image is created from scratch: a background is filled, optional noise dots are scattered,
	 * each character is drawn individually with a random rotation and position jitter, and then
	 * optional crossing lines are painted on top. The degree of all distortion is governed by the
	 * {@code difficulty} parameter:
	 * </p>
	 *
	 * <ul>
	 * <li><b>low</b> — near-white background, ±5° rotation per character, no noise or lines</li>
	 * <li><b>medium</b> — light-blue background, ±15° rotation, 80 noise dots, 2–3 straight crossing lines</li>
	 * <li><b>high</b> — random pastel background, ±25° rotation, 300 noise dots, 3–5 wavy bezier crossing
	 * lines, random per-character colours</li>
	 * </ul>
	 *
	 * @param text       The text string to render. Uppercase letters and digits are recommended.
	 * @param width      Canvas width in pixels.
	 * @param height     Canvas height in pixels.
	 * @param fontSize   Font size in points.
	 * @param difficulty Distortion level: {@code "low"}, {@code "medium"}, or {@code "high"}.
	 * @param fontNames  Array of font family names to cycle through randomly per character.
	 *                   Pass an empty array or {@code null} to use {@link #DEFAULT_FONT_FAMILY}.
	 *
	 * @return A new {@link BoxImage} containing the rendered CAPTCHA.
	 */
	public static BoxImage generateCaptcha( String text, int width, int height, int fontSize, String difficulty, String[] fontNames ) {
		Random			rng	= new Random();
		BufferedImage	buf	= new BufferedImage( width, height, BufferedImage.TYPE_INT_RGB );
		Graphics2D		g	= buf.createGraphics();

		g.setRenderingHint( RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON );
		g.setRenderingHint( RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON );

		// Fill background
		g.setColor( captchaBackgroundColor( difficulty, rng ) );
		g.fillRect( 0, 0, width, height );

		// Noise dots (medium/high only)
		drawCaptchaNoiseDots( g, width, height, difficulty, rng );

		// Render each character with random per-character rotation
		int	charCount	= text.length();
		int	slotWidth	= width / ( charCount + 1 );
		int	baseY		= height / 2 + fontSize / 3;

		for ( int i = 0; i < charCount; i++ ) {
			String	ch		= String.valueOf( text.charAt( i ) );
			String	family	= captchaPickFont( fontNames, rng );
			Font	font	= new Font( family, Font.BOLD, fontSize );
			g.setFont( font );
			g.setColor( captchaCharColor( difficulty, rng ) );

			double			maxAngle	= switch ( difficulty.toLowerCase() ) {
											case "medium" -> 15.0;
											case "high" -> 25.0;
											default -> 5.0;
										};
			double			angleDeg	= ( rng.nextDouble() * 2 - 1 ) * maxAngle;
			int				jitter		= Math.max( 1, fontSize / 5 );
			int				charX		= slotWidth * ( i + 1 ) + rng.nextInt( jitter ) * ( rng.nextBoolean() ? 1 : -1 );
			int				charY		= baseY + rng.nextInt( jitter ) * ( rng.nextBoolean() ? 1 : -1 );

			AffineTransform	saved		= g.getTransform();
			g.rotate( Math.toRadians( angleDeg ), charX, charY );
			g.drawString( ch, charX, charY );
			g.setTransform( saved );
		}

		// Crossing lines (medium/high only)
		drawCaptchaCrossingLines( g, width, height, difficulty, rng );

		g.dispose();
		return new BoxImage( buf );
	}

	/**
	 * Returns a background {@link Color} appropriate for the requested CAPTCHA difficulty.
	 *
	 * @param difficulty {@code "low"}, {@code "medium"}, or {@code "high"}
	 * @param rng        Shared random-number generator
	 *
	 * @return A light background colour — near-white for low, a fixed light blue for medium,
	 *         or a randomised pastel for high
	 */
	private static Color captchaBackgroundColor( String difficulty, Random rng ) {
		return switch ( difficulty.toLowerCase() ) {
			case "high" -> new Color( 200 + rng.nextInt( 56 ), 200 + rng.nextInt( 56 ), 200 + rng.nextInt( 56 ) );
			case "medium" -> new Color( 230, 240, 255 );
			default -> new Color( 250, 250, 250 );
		};
	}

	/**
	 * Returns the foreground {@link Color} to use for a single CAPTCHA character.
	 * Low and medium difficulties always use black; high difficulty returns a random dark colour
	 * so adjacent characters are visually distinct.
	 *
	 * @param difficulty {@code "low"}, {@code "medium"}, or {@code "high"}
	 * @param rng        Shared random-number generator
	 *
	 * @return A {@link Color} for the character glyph
	 */
	private static Color captchaCharColor( String difficulty, Random rng ) {
		if ( "high".equalsIgnoreCase( difficulty ) ) {
			return new Color( rng.nextInt( 150 ), rng.nextInt( 150 ), rng.nextInt( 150 ) );
		}
		return Color.BLACK;
	}

	/**
	 * Picks a font family name at random from the supplied array.
	 * Falls back to {@link #DEFAULT_FONT_FAMILY} when the array is {@code null} or empty,
	 * which guarantees a valid logical font is always available regardless of the JVM environment.
	 *
	 * @param fontNames Array of font family names provided by the caller
	 * @param rng       Shared random-number generator
	 *
	 * @return A font family name string suitable for passing to {@link Font#Font(String, int, int)}
	 */
	private static String captchaPickFont( String[] fontNames, Random rng ) {
		if ( fontNames == null || fontNames.length == 0 ) {
			return DEFAULT_FONT_FAMILY;
		}
		return fontNames[ rng.nextInt( fontNames.length ) ];
	}

	/**
	 * Scatters small noise dots over the CAPTCHA canvas.
	 * The number of dots scales with difficulty: 0 for low, 80 for medium, 300 for high.
	 * Each dot is a 2×2 semi-transparent oval drawn at a random position and colour.
	 *
	 * @param g          Active {@link Graphics2D} context
	 * @param width      Canvas width in pixels
	 * @param height     Canvas height in pixels
	 * @param difficulty {@code "low"}, {@code "medium"}, or {@code "high"}
	 * @param rng        Shared random-number generator
	 */
	private static void drawCaptchaNoiseDots( Graphics2D g, int width, int height, String difficulty, Random rng ) {
		int dotCount = switch ( difficulty.toLowerCase() ) {
			case "high" -> 300;
			case "medium" -> 80;
			default -> 0;
		};
		for ( int d = 0; d < dotCount; d++ ) {
			g.setColor( new Color( rng.nextInt( 200 ), rng.nextInt( 200 ), rng.nextInt( 200 ), 180 ) );
			g.fillOval( rng.nextInt( width ), rng.nextInt( height ), 2, 2 );
		}
	}

	/**
	 * Draws random lines across the CAPTCHA canvas to interfere with automated character segmentation.
	 *
	 * <ul>
	 * <li><b>low</b> — no lines drawn</li>
	 * <li><b>medium</b> — 2–3 straight diagonal lines</li>
	 * <li><b>high</b> — 3–5 quadratic bezier (wavy) lines spanning the full canvas width</li>
	 * </ul>
	 *
	 * The stroke width is 1.5 px for all lines; the stroke is reset to 1.0 px after drawing.
	 *
	 * @param g          Active {@link Graphics2D} context
	 * @param width      Canvas width in pixels
	 * @param height     Canvas height in pixels
	 * @param difficulty {@code "low"}, {@code "medium"}, or {@code "high"}
	 * @param rng        Shared random-number generator
	 */
	private static void drawCaptchaCrossingLines( Graphics2D g, int width, int height, String difficulty, Random rng ) {
		int lineCount = switch ( difficulty.toLowerCase() ) {
			case "high" -> 3 + rng.nextInt( 3 );
			case "medium" -> 2 + rng.nextInt( 2 );
			default -> 0;
		};
		for ( int l = 0; l < lineCount; l++ ) {
			g.setColor( new Color( rng.nextInt( 180 ), rng.nextInt( 180 ), rng.nextInt( 180 ), 200 ) );
			g.setStroke( new BasicStroke( 1.5f ) );
			if ( "high".equalsIgnoreCase( difficulty ) ) {
				GeneralPath	path	= new GeneralPath();
				int			startY	= rng.nextInt( height );
				path.moveTo( 0, startY );
				int	segments	= 4;
				int	segWidth	= width / segments;
				for ( int s = 0; s < segments; s++ ) {
					int	ctrlX	= segWidth * s + rng.nextInt( segWidth );
					int	ctrlY	= rng.nextInt( height );
					int	endX	= segWidth * ( s + 1 );
					int	endY	= rng.nextInt( height );
					path.quadTo( ctrlX, ctrlY, endX, endY );
				}
				g.draw( path );
			} else {
				g.drawLine( rng.nextInt( width / 2 ), rng.nextInt( height ), width / 2 + rng.nextInt( width / 2 ), rng.nextInt( height ) );
			}
		}
		g.setStroke( new BasicStroke( 1.0f ) );
	}

	private static String getFormatFromPath( String path ) {
		int dotIndex = path.lastIndexOf( '.' );
		if ( dotIndex != -1 && dotIndex < path.length() - 1 ) {
			return path.substring( dotIndex + 1 ).toLowerCase();
		}
		return DEFAULT_FORMAT;
	}

	/**
	 * JPEG (and some other formats) do not support alpha channels.
	 * Convert ARGB images to RGB with a white background when needed.
	 */
	private static java.awt.image.BufferedImage prepareForFormat( java.awt.image.BufferedImage image, String format ) {
		boolean alphaUnsupported = "jpg".equalsIgnoreCase( format ) || "jpeg".equalsIgnoreCase( format ) || "bmp".equalsIgnoreCase( format );
		if ( alphaUnsupported && image.getColorModel().hasAlpha() ) {
			java.awt.image.BufferedImage	rgb	= new java.awt.image.BufferedImage( image.getWidth(), image.getHeight(),
			    java.awt.image.BufferedImage.TYPE_INT_RGB );
			java.awt.Graphics2D				g	= rgb.createGraphics();
			g.setColor( java.awt.Color.WHITE );
			g.fillRect( 0, 0, image.getWidth(), image.getHeight() );
			g.drawImage( image, 0, 0, null );
			g.dispose();
			return rgb;
		}
		return image;
	}

	/**
	 * Determines the image format, preferring the real format detected from the image's
	 * own bytes (via {@link FileTypeDetector}) over the source path's file extension.
	 * If no format could be detected and the source path is not set or does not have a
	 * valid extension, returns a default format.
	 *
	 * @return The determined image format (e.g., "png", "jpg") or a default format if undetermined
	 */
	private String figureOutFormat() {
		if ( this.formatOverride != null ) {
			return this.formatOverride;
		}

		if ( this.fileType != null && this.fileType != FileType.Unknown ) {
			String detectedFormat = this.fileType.getCommonExtension();
			if ( detectedFormat != null && !detectedFormat.isEmpty() ) {
				return detectedFormat.toLowerCase();
			}
		}

		if ( this.sourcePath == null || this.sourcePath.isEmpty() ) {
			return DEFAULT_FORMAT;
		}

		String path = this.sourcePath;
		if ( path.startsWith( "file:" ) ) {
			try {
				path = new URI( path ).getPath();
			} catch ( URISyntaxException e ) {
				throw new BoxRuntimeException( "Invalid source path URI: " + path, e );
			}
		}

		int dotIndex = path.lastIndexOf( '.' );
		if ( dotIndex != -1 && dotIndex < path.length() - 1 ) {
			return path.substring( dotIndex + 1 ).toLowerCase();
		}

		return DEFAULT_FORMAT;
	}
}
