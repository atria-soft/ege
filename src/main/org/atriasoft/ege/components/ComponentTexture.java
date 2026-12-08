package org.atriasoft.ege.components;

import org.atriasoft.ege.Component;
import org.atriasoft.etk.Uri;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ComponentTexture extends Component {
	static final Logger LOGGER = LoggerFactory.getLogger(ComponentTexture.class);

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

	@Override
	public String getType() {
		// TODO Auto-generated method stub
		return "texture";
	}

}
