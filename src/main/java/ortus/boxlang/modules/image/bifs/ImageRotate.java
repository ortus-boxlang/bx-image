package ortus.boxlang.modules.image.bifs;

import ortus.boxlang.modules.image.BoxImage;
import ortus.boxlang.modules.image.util.KeyDictionary;
import ortus.boxlang.runtime.bifs.BIF;
import ortus.boxlang.runtime.bifs.BoxBIF;
import ortus.boxlang.runtime.bifs.BoxMember;
import ortus.boxlang.runtime.context.IBoxContext;
import ortus.boxlang.runtime.dynamic.casters.DoubleCaster;
import ortus.boxlang.runtime.dynamic.casters.StringCaster;
import ortus.boxlang.runtime.scopes.ArgumentsScope;
import ortus.boxlang.runtime.types.Argument;
import ortus.boxlang.runtime.types.BoxLangType;
import ortus.boxlang.runtime.types.exceptions.BoxRuntimeException;

@BoxBIF
@BoxMember( type = BoxLangType.CUSTOM, customType = BoxImage.class, name = "rotate" )
public class ImageRotate extends BIF {

	public ImageRotate() {
		super();
		// The short positional form binds angle to x and interpolation to y.
		// Normalize it below, after the runtime has bound the long signature.
		declaredArguments = new Argument[] {
		    new Argument( false, "any", KeyDictionary.image ),
		    new Argument( false, "numeric", KeyDictionary.x ),
		    new Argument( false, "any", KeyDictionary.y ),
		    new Argument( false, "numeric", KeyDictionary.angle ),
		    new Argument( false, "string", KeyDictionary.interpolation, "nearest" ),
		    new Argument( false, "any", KeyDictionary.name )
		};
	}

	/**
	 * Rotates an image using (image, angle [, interpolation]) or
	 * (image, x, y, angle [, interpolation]). Named arguments support image and its legacy alias name.
	 *
	 * @param context   The execution context.
	 * @param arguments The bound arguments.
	 *
	 * @argument.image The image or name of a variable that references an image.
	 *
	 * @argument.name Legacy alias for image.
	 *
	 * @argument.x The x coordinate of the rotation pivot.
	 *
	 * @argument.y The y coordinate of the rotation pivot.
	 *
	 * @argument.angle The clockwise rotation angle in degrees.
	 *
	 * @argument.interpolation nearest (default), bilinear, or bicubic.
	 *
	 * @return The same image instance after rotation.
	 */
	public BoxImage _invoke( IBoxContext context, ArgumentsScope arguments ) {
		Object source = arguments.get( KeyDictionary.image );
		if ( source == null ) {
			source = arguments.get( KeyDictionary.name );
		}
		if ( source == null ) {
			throw new BoxRuntimeException( "ImageRotate requires an image (or its legacy alias name)." );
		}
		Object resolved = source instanceof BoxImage ? source : context.getDefaultAssignmentScope().get( StringCaster.cast( source ) );
		if ( ! ( resolved instanceof BoxImage theImage ) ) {
			throw new BoxRuntimeException( "ImageRotate requires a valid image or the name of an image variable." );
		}

		Object	angle			= arguments.get( KeyDictionary.angle );
		Object	x				= arguments.get( KeyDictionary.x );
		Object	y				= arguments.get( KeyDictionary.y );
		String	interpolation	= arguments.getAsString( KeyDictionary.interpolation );
		if ( arguments.isPositional() && angle == null ) {
			if ( x == null ) {
				throw new BoxRuntimeException( "ImageRotate requires an angle." );
			}
			return theImage.rotate( DoubleCaster.cast( x ), y == null ? interpolation : StringCaster.cast( y ) );
		}
		if ( angle == null ) {
			throw new BoxRuntimeException( "ImageRotate requires an angle." );
		}
		if ( x == null && y == null ) {
			return theImage.rotate( DoubleCaster.cast( angle ), interpolation );
		}
		if ( x == null || y == null ) {
			throw new BoxRuntimeException( "ImageRotate requires both x and y when specifying a rotation pivot." );
		}
		return theImage.rotate( DoubleCaster.cast( x ), DoubleCaster.cast( y ), DoubleCaster.cast( angle ), interpolation );
	}

}
