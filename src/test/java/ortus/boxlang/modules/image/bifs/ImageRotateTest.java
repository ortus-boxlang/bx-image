package ortus.boxlang.modules.image.bifs;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import ortus.boxlang.modules.image.BaseIntegrationTest;
import ortus.boxlang.runtime.scopes.Key;

public class ImageRotateTest extends BaseIntegrationTest {

	@DisplayName( "It should rotate the image" )
	@Test
	public void testRotate() throws IOException {
		String fileName = "logo-draw-rotate.png";
		runtime.executeSource( """
		                                         result = ImageRead( "src/test/resources/logo.png" );
		                       ImageRotate( result, 37 );
		                       ImageWrite( result, "src/test/resources/generated/%s" );
		                       //ImageWrite( result, "src/test/resources/test-images/%s" );
		                                         """.formatted( fileName, fileName ), context );

		var	actual		= Files.readAllBytes( Paths.get( "src/test/resources/generated/%s".formatted( fileName ) ) );
		var	expected	= Files.readAllBytes( Paths.get( "src/test/resources/test-images/%s".formatted( fileName ) ) );

		assertThat( Arrays.equals( actual, expected ) ).isTrue();
	}

	@DisplayName( "It should be usable as a member function" )
	@Test
	public void testRotateAsMemberFunction() throws IOException {
		String fileName = "logo-draw-rotate.png";
		runtime.executeSource( """
		                                         result = ImageRead( "src/test/resources/logo.png" );
		                       result.rotate( 37 );
		                       ImageWrite( result, "src/test/resources/generated/%s" );
		                       //ImageWrite( result, "src/test/resources/test-images/%s" );
		                                         """.formatted( fileName, fileName ), context );

		var	actual		= Files.readAllBytes( Paths.get( "src/test/resources/generated/%s".formatted( fileName ) ) );
		var	expected	= Files.readAllBytes( Paths.get( "src/test/resources/test-images/%s".formatted( fileName ) ) );

		assertThat( Arrays.equals( actual, expected ) ).isTrue();
	}

	@DisplayName( "BL-2825: function and member signatures rotate clockwise without losing image content" )
	@ParameterizedTest( name = "{0}" )
	@ValueSource( strings = {
	    "ImageRotate( img, 90 )",
	    "img.rotate( 90 )",
	    "ImageRotate( img, 200, 150, 90 )",
	    "ImageRotate( img, 0, 0, 90 )",
	    "img.rotate( 200, 150, 90 )",
	    "ImageRotate( image=img, x=200, y=150, angle=90 )",
	    "ImageRotate( image=img, angle=90 )",
	    "ImageRotate( name=img, angle=90 )",
	    "ImageRotate( name=img, x=200, y=150, angle=90 )"
	} )
	public void testCompatibleRotationSignatures( String invocation ) {
		// Four distinct quadrants expose a no-op, a wrong angle/direction, or lost content.
		runtime.executeSource( """
		                       img = ImageNew( "", 400, 300, "rgb", "white" );
		                       ImageSetDrawingColor( img, "red" );
		                       ImageDrawRect( img, 0, 0, 200, 150, true );
		                       ImageSetDrawingColor( img, "blue" );
		                       ImageDrawRect( img, 200, 0, 200, 150, true );
		                       ImageSetDrawingColor( img, "green" );
		                       ImageDrawRect( img, 0, 150, 200, 150, true );
		                       ImageSetDrawingColor( img, "yellow" );
		                       ImageDrawRect( img, 200, 150, 200, 150, true );
		                       """ + invocation + "; rotated = img.getBufferedImage();", context );

		BufferedImage rotated = ( BufferedImage ) variables.get( Key.of( "rotated" ) );
		assertThat( rotated.getWidth() ).isEqualTo( 300 );
		assertThat( rotated.getHeight() ).isEqualTo( 400 );
		// Clockwise: bottom-left -> top-left, top-left -> top-right, etc.
		assertThat( rotated.getRGB( 75, 100 ) & 0xFFFFFF ).isEqualTo( 0x00FF00 );
		assertThat( rotated.getRGB( 225, 100 ) & 0xFFFFFF ).isEqualTo( 0xFF0000 );
		assertThat( rotated.getRGB( 75, 300 ) & 0xFFFFFF ).isEqualTo( 0xFFFF00 );
		assertThat( rotated.getRGB( 225, 300 ) & 0xFFFFFF ).isEqualTo( 0x0000FF );
	}

	@DisplayName( "BL-2825: interpolation is honored by both signatures and call styles" )
	@ParameterizedTest( name = "{0}" )
	@MethodSource( "rotationInterpolations" )
	public void testRotationInterpolation( String invocation, String interpolation ) {
		// A non-right-angle black/white edge must be blended by bilinear/bicubic,
		// but not by nearest-neighbor. Merely accepting the argument is insufficient.
		runtime.executeSource( """
		                       img = ImageNew( "", 80, 60, "rgb", "white" );
		                       ImageSetDrawingColor( img, "black" );
		                       ImageDrawRect( img, 20, 15, 40, 30, true );
		                       """ + invocation + "; rotated = img.getBufferedImage();", context );

		BufferedImage	rotated			= ( BufferedImage ) variables.get( Key.of( "rotated" ) );
		int				blendedPixels	= 0;
		for ( int y = 0; y < rotated.getHeight(); y++ ) {
			for ( int x = 0; x < rotated.getWidth(); x++ ) {
				int rgb = rotated.getRGB( x, y ) & 0xFFFFFF;
				if ( rgb != 0x000000 && rgb != 0xFFFFFF ) {
					blendedPixels++;
				}
			}
		}
		if ( interpolation.equals( "nearest" ) ) {
			assertWithMessage( "%s must not blend black and white pixels", interpolation ).that( blendedPixels ).isEqualTo( 0 );
		} else {
			assertWithMessage( "%s must blend black and white pixels", interpolation ).that( blendedPixels ).isGreaterThan( 0 );
		}
	}

	private static Stream<Arguments> rotationInterpolations() {
		return Stream.of(
		    "ImageRotate( img, 37, '%s' )",
		    "ImageRotate( img, 40, 30, 37, '%s' )",
		    "img.rotate( 37, '%s' )",
		    "img.rotate( 40, 30, 37, '%s' )"
		).flatMap( invocation -> Stream.of( "nearest", "bilinear", "bicubic" )
		    .map( interpolation -> Arguments.of( invocation.formatted( interpolation ), interpolation ) ) );
	}

}
