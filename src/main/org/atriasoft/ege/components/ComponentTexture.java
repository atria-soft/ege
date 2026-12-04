package org.atriasoft.ege.components;

import org.atriasoft.ege.Component;
import org.atriasoft.etk.Uri;
import org.atriasoft.gale.resource.ResourceTexture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ComponentTexture extends Component {
	static final Logger LOGGER = LoggerFactory.getLogger(ComponentTexture.class);

	/** The texture of the facade: made at the first fallback to the facade (the render API has its own, {@code MipTexture}). */
	private ResourceTexture texture;
	private boolean failed;
	private final Uri uri;

	public ComponentTexture(final Uri textureName) {
		this.uri = textureName;
	}

	/**
	 * The file of the image, for the render API ({@code SceneDraw.mipTexture}).
	 * @return the uri
	 */
	public Uri getUri() {
		return this.uri;
	}

	/**
	 * Whether the facade's copy of the image was made (it is only when the facade drew a component with it).
	 * @return true once made
	 */
	boolean hasFacadeTexture() {
		return this.texture != null;
	}

	/** The facade's texture, made and sent at the first call (null when the image cannot be loaded, reported once). */
	private ResourceTexture facadeTexture() {
		if (this.texture == null && !this.failed) {
			this.texture = ResourceTexture.createFromPng(this.uri);
			if (this.texture == null) {
				this.failed = true;
				LOGGER.error("can not instanciate Texture {}", this.uri);
			}
		}
		return this.texture;
	}

	public void bindForRendering() {
		final ResourceTexture facade = facadeTexture();
		if (facade != null) {
			facade.bindForRendering(0);
		}
	}

	@Override
	public String getType() {
		// TODO Auto-generated method stub
		return "texture";
	}

	public void unBindForRendering() {
		if (this.texture != null) {
			this.texture.unBindForRendering();
		}
	}

}
