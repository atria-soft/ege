package org.atriasoft.ege.render;

import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.util.EnumSet;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.render.BorderColor;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.Filter;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.MipFilter;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureRegion;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.Wrap;
import org.atriasoft.gale.tools.ImageLoader;
import org.atriasoft.gale.tools.ImageRawData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A PNG as a texture of the render API with its whole chain of levels, sampled the way gale's {@code ResourceTexture} (the
 * facade's texture of {@code ComponentTexture}) is: repeated, nearest when magnified, trilinear when minified. The image
 * is decoded as that class decodes it (an image without alpha is widened, alpha 255) and the levels are made by
 * {@code generateMipmaps} of the device (the same call as the facade's {@code glGenerateMipmap} on OpenGL). Making the
 * levels needs the encoder of the frame outside any pass: {@link #prepare} is called by the scene passes before the view
 * opens ({@link SceneDraw#prepare}); until then {@link #texture()} is null and the component draws through the facade.
 * Rendering thread only.
 */
public final class MipTexture {
	private static final Logger LOGGER = LoggerFactory.getLogger(MipTexture.class);
	/** How the facade's texture is sampled ({@code ResourceTexture.updateContext}). */
	public static final SamplerDesc SAMPLER = new SamplerDesc(Filter.LINEAR, Filter.NEAREST, MipFilter.LINEAR, Wrap.REPEAT, Wrap.REPEAT,
			Wrap.REPEAT, BorderColor.TRANSPARENT_BLACK, null, 1f);

	private final Uri uri;
	private RenderDevice device;
	private GpuTexture texture;
	private boolean hasAlpha;
	/** The file cannot be decoded: no other try will do better. */
	private boolean failed;
	/** The last error of a try that may succeed on the next frame was reported (once, not at every frame). */
	private boolean reported;

	/**
	 * A texture of a PNG file.
	 * @param uri the file
	 */
	public MipTexture(final Uri uri) {
		this.uri = uri;
	}

	/**
	 * The file.
	 * @return the uri
	 */
	public Uri uri() {
		return this.uri;
	}

	/**
	 * The texture on the device it was made on.
	 * @return the texture, null until {@link #prepare} made it (or when the file cannot be decoded, or the device was replaced)
	 */
	public GpuTexture texture() {
		return this.texture != null && !this.texture.isDestroyed() ? this.texture : null;
	}

	/**
	 * Whether the image has an alpha channel: the facade culls the back faces of the meshes it textures when it has none.
	 * @return true for an image with alpha
	 */
	public boolean hasAlpha() {
		return this.hasAlpha;
	}

	/**
	 * The faces a mesh textured by this image does not draw: the facade culls the back faces when the image has no alpha
	 * ({@code ResourceTexture.bindForRendering}) and none otherwise.
	 * @return {@link CullMode#NONE} for an image with alpha, {@link CullMode#BACK} without
	 */
	public CullMode cull() {
		return this.hasAlpha ? CullMode.NONE : CullMode.BACK;
	}

	/**
	 * Whether {@link #prepare} gave up on this file for good.
	 * @return true when the image cannot be decoded (a bad file); an error of the device is not final: it is tried again
	 */
	public boolean hasFailed() {
		return this.failed;
	}

	/**
	 * The device the texture was made on.
	 * @return the device, null while there is no texture
	 */
	public RenderDevice device() {
		return this.device;
	}

	/**
	 * Whether {@link #prepare} has something to do: no texture yet (or a destroyed one, or a failed try of a past frame), or one
	 * made on another device than the one of the frame. A file that cannot be decoded never needs it.
	 * @param current the device of the frame, null when it is not known (only the lack of a texture counts then)
	 * @return true when the texture has to be asked of the next {@link #prepare}
	 */
	public boolean needsPrepare(final RenderDevice current) {
		if (this.failed) {
			return false;
		}
		return texture() == null || current != null && this.device != current;
	}

	/**
	 * Make the texture on the device (again on another device, or after it was destroyed): decode, upload the first level, make the
	 * others. Only an image that cannot be decoded is given up for good ({@link #hasFailed}); an error of the device (the levels
	 * asked while a pass is open, a device that is closing) leaves the texture to be asked again on the next frame, reported once.
	 * @param current the device of the frame
	 * @param frame the frame being drawn, outside any pass
	 */
	public void prepare(final RenderDevice current, final Frame frame) {
		if (!needsPrepare(current)) {
			return;
		}
		release();
		final ImageRawData decoded;
		try {
			decoded = ImageLoader.decodePngFile(this.uri);
		} catch (final Exception e) {
			LOGGER.error("Cannot load the texture {}", this.uri, e);
			this.failed = true;
			return;
		}
		final int width = decoded.getWidth();
		final int height = decoded.getHeight();
		final byte[] pixels = MipTexture.rgba(decoded);
		GpuTexture made = null;
		try {
			made = current.createTexture(new TextureDesc(this.uri.toString(), TextureKind.TEXTURE_2D, TextureFormat.RGBA8, width, height, 1, 0,
					1, EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_DST, TextureUsage.TRANSFER_SRC)));
			current.upload(made, new TextureRegion(0, 0, width, height, 0, 0), MemorySegment.ofArray(pixels));
			frame.encoder().generateMipmaps(made);
		} catch (final RuntimeException e) {
			if (this.reported) {
				LOGGER.debug("The device cannot make the texture {} with its levels yet: {}", this.uri, e.getMessage());
			} else {
				this.reported = true;
				LOGGER.warn("The device cannot make the texture {} with its levels, it is tried again on the next frame (drawn through the facade until then)",
						this.uri, e);
			}
			if (made != null && !made.isDestroyed()) {
				current.destroyLater(made);
			}
			return;
		}
		this.hasAlpha = decoded.isHasAlpha();
		this.texture = made;
		this.device = current;
		this.reported = false;
	}

	/** The RGBA bytes of a decoded image: what the facade's texture sends (alpha 255 for an image without). */
	static byte[] rgba(final ImageRawData decoded) {
		final ByteBuffer raw = decoded.getBuffer();
		final byte[] source = new byte[raw.remaining()];
		raw.get(source);
		if (decoded.isHasAlpha()) {
			return source;
		}
		final int count = decoded.getWidth() * decoded.getHeight();
		final byte[] out = new byte[count * 4];
		for (int i = 0; i < count; i++) {
			out[i * 4] = source[i * 3];
			out[i * 4 + 1] = source[i * 3 + 1];
			out[i * 4 + 2] = source[i * 3 + 2];
			out[i * 4 + 3] = (byte) 0xFF;
		}
		return out;
	}

	/** Give the texture back to its device ({@code destroyLater}). */
	public void release() {
		if (this.texture != null && this.device != null && !this.texture.isDestroyed()) {
			this.device.destroyLater(this.texture);
		}
		this.texture = null;
		this.device = null;
	}
}
