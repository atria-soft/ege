package org.atriasoft.ege.components;

import java.awt.image.BufferedImage;


import org.atriasoft.ege.Component;
import org.atriasoft.etk.Uri;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.resource.ResourceTexture2;
import org.atriasoft.loader3d.resources.ResourcePaletteFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ComponentTexturePalette extends Component {
	static final Logger LOGGER = LoggerFactory.getLogger(ComponentTexturePalette.class);
	
	private final ResourcePaletteFile palette;
	private final ResourceTexture2 texture;
	
	public ComponentTexturePalette(final Uri paletteName) {
		this.palette = ResourcePaletteFile.create(paletteName);
		this.texture = ResourceTexture2.createNamed("TEXTURE_OF_PALETTE:" + paletteName.toString());
		if (this.texture == null) {
			LOGGER.error("can not instanciate Texture ...");
		}
		// element already called
		updateFromPalette();
		// for next update (realTime reload)
		this.palette.onUpdate(() -> {
			updateFromPalette();
		});
	}
	
	public void updateFromPalette() {
		LOGGER.debug("update palet environnement");
		final BufferedImage img = this.palette.getImage();
		this.texture.set(img);
	}
	
	/**
	 * The texture of the palette on the render device, for the render API.
	 * @return the texture, null until it was sent
	 */
	public GpuTexture getGpuTexture() {
		return this.texture == null ? null : this.texture.getTexture();
	}

	/**
	 * How the texture of the palette is sampled (what the facade applies to it).
	 * @return the description
	 */
	public SamplerDesc getSamplerDesc() {
		return this.texture.samplerDesc();
	}

	public void bindForRendering() {
		this.texture.bindForRendering(0);
		
	}
	
	@Override
	public String getType() {
		// TODO Auto-generated method stub
		return "texture";
	}
	
	public void unBindForRendering() {
		this.texture.unBindForRendering();
	}
	
}
