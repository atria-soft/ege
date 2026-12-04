package org.atriasoft.ege.components;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.atriasoft.ege.Component;
import org.atriasoft.etk.Uri;
import org.atriasoft.gale.resource.ResourceTexture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ComponentTextures extends Component {
	static final Logger LOGGER = LoggerFactory.getLogger(ComponentTextures.class);
	/** The textures of the facade, made at the first fallback to the facade (the render API has its own, {@code MipTexture}). */
	private final Map<String, ResourceTexture> textures = new HashMap<>();
	private final Set<String> failed = new HashSet<>();
	private final Map<String, Uri> uris = new HashMap<>();

	public ComponentTextures() {

	}

	/**
	 * Whether the facade's copy of an image was made (it is only when the facade drew a component with it).
	 * @param name the name given to {@link #setTexture}
	 * @return true once made
	 */
	boolean hasFacadeTexture(final String name) {
		return this.textures.containsKey(name);
	}

	/** The facade's texture of a name, made and sent at the first call (null when the image cannot be loaded, reported once). */
	private ResourceTexture facadeTexture(final String name) {
		ResourceTexture texture = this.textures.get(name);
		if (texture == null && !this.failed.contains(name) && this.uris.containsKey(name)) {
			texture = ResourceTexture.createFromPng(this.uris.get(name));
			if (texture == null) {
				this.failed.add(name);
				LOGGER.error("can not instanciate Texture {}", this.uris.get(name));
			} else {
				this.textures.put(name, texture);
			}
		}
		return texture;
	}

	public void bindForRendering(final String name) {
		final ResourceTexture texture = facadeTexture(name);
		if (texture != null) {
			texture.bindForRendering(0);
		}
	}

	@Override
	public String getType() {
		// TODO Auto-generated method stub
		return "textures";
	}

	public void setTexture(final String name, final Uri textureName) {
		this.uris.put(name, textureName);
		this.textures.remove(name);
		this.failed.remove(name);
	}

	/**
	 * The file of a texture, for the render API.
	 * @param name the name given to {@link #setTexture}
	 * @return the uri, null for an unknown name
	 */
	public Uri getUri(final String name) {
		return this.uris.get(name);
	}

	/**
	 * The files of all the textures, for the render API.
	 * @return the uris
	 */
	public Collection<Uri> getUris() {
		return List.copyOf(this.uris.values());
	}

	public void unBindForRendering(final String name) {
		final ResourceTexture texture = this.textures.get(name);
		if (texture != null) {
			texture.unBindForRendering();
		}
	}

}
