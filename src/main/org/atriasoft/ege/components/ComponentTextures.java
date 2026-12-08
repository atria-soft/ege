package org.atriasoft.ege.components;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.atriasoft.ege.Component;
import org.atriasoft.etk.Uri;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ComponentTextures extends Component {
	static final Logger LOGGER = LoggerFactory.getLogger(ComponentTextures.class);
	private final Map<String, Uri> uris = new HashMap<>();

	public ComponentTextures() {

	}

	@Override
	public String getType() {
		// TODO Auto-generated method stub
		return "textures";
	}

	public void setTexture(final String name, final Uri textureName) {
		this.uris.put(name, textureName);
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

}
