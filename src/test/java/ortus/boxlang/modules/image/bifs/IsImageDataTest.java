package ortus.boxlang.modules.image.bifs;

import static com.google.common.truth.Truth.assertThat;

import java.io.IOException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import ortus.boxlang.modules.image.BaseIntegrationTest;

public class IsImageDataTest extends BaseIntegrationTest {

	@DisplayName( "It should accept binary, Base64 and data URIs of an image" )
	@Test
	public void testAcceptsImageData() {
		runtime.executeSource(
		    """
		    bytes = fileReadBinary( expandPath( "src/test/resources/logo.png" ) );
		    result = [ isImageData( bytes ), isImageData( toBase64( bytes ) ), isImageData( "data:image/png;base64," & toBase64( bytes ) ) ].toList();
		    """, context );

		assertThat( variables.get( result ).toString() ).isEqualTo( "true,true,true" );
	}

	@DisplayName( "It should return false for anything else, without reading paths or throwing" )
	@Test
	public void testRejectsOtherValues() {
		runtime.executeSource( """
		                       bytes = fileReadBinary( expandPath( "src/test/resources/logo.png" ) );
		                       header = binaryDecode( binaryEncode( bytes, "hex" ).left( 66 ), "hex" );
		                       result = [
		                           isImageData( toBinary( toBase64( "not an image" ) ) ),
		                           isImageData( header ),
		                           isImageData( "not an image" ),
		                           isImageData( "src/test/resources/logo.png" ),
		                           isImageData( "" ),
		                           isImageData( {} ),
		                           isImageData()
		                       ].toList();
		                       """, context );

		assertThat( variables.get( result ).toString() ).isEqualTo( "false,false,false,false,false,false,false" );
	}

}
