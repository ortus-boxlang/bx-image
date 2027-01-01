package ortus.boxlang.modules.image.bifs;

import ortus.boxlang.modules.image.BoxImage;
import ortus.boxlang.runtime.bifs.BIF;
import ortus.boxlang.runtime.bifs.BoxBIF;
import ortus.boxlang.runtime.context.IBoxContext;
import ortus.boxlang.runtime.scopes.ArgumentsScope;
import ortus.boxlang.runtime.scopes.Key;
import ortus.boxlang.runtime.types.Argument;

@BoxBIF
public class IsImageData extends BIF {

	/**
	 * Constructor
	 */
	public IsImageData() {
		super();
		declaredArguments = new Argument[] {
		    new Argument( false, "any", Key.data )
		};
	}

	/**
	 * Determines whether binary data, a Base64 string or a data URI holds an image that can be decoded.
	 * File paths and URLs are never read: use IsImageFile() for those.
	 *
	 * @param context   The context in which the BIF is being invoked.
	 * @param arguments Argument scope for the BIF.
	 *
	 * @argument.data The binary data, Base64 string or data URI to check.
	 *
	 * @return True if the data decodes to an image within the size limits, false otherwise.
	 */
	public Boolean _invoke( IBoxContext context, ArgumentsScope arguments ) {
		Object data = arguments.get( Key.data );
		try {
			if ( data instanceof byte[] bytes ) {
				BoxImage.fromBytes( bytes );
				return true;
			}
			if ( data instanceof String base64 && !base64.isBlank() ) {
				BoxImage.fromBase64( base64 );
				return true;
			}
		} catch ( Exception e ) {
			// Anything that cannot be decoded is not an image
		}
		return false;
	}

}
