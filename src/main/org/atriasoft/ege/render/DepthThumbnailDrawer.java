package org.atriasoft.ege.render;

import java.lang.foreign.MemorySegment;
import java.util.EnumSet;
import java.util.List;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuObject;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.gale.render.gl.GlDevice;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The thumbnails of the shadow maps through gale's render API (lot R4.3f of gale/doc/RENDER_R4.md): a quad of clip space that
 * shows the depth of a map as grey levels ({@code debugDepthNative}, the arithmetic of the legacy {@code debugDepth}), drawn into
 * a rectangle of the view. The map is read by a sampler that does not compare (see {@link #sampler}), where the facade switched
 * the compare mode of the texture off for the draw and back on after it.
 * <p>
 * No depth test, no write, no blending, no culling: an overlay. One set 1 per map in a {@link SetCache} (the cache holds a set per
 * map of a frame: {@link SetCache#CAPACITY} sets, the maps of the debug view going past it are made again each frame). A program
 * that does not load (a build without the native shaders) makes {@link #usable} false on that device, said once; there is no
 * facade fallback. Rendering thread only.
 */
public final class DepthThumbnailDrawer {
	private static final Logger LOGGER = LoggerFactory.getLogger(DepthThumbnailDrawer.class);
	private static final Uri VERTEX = new Uri("DATA", "postprocess/fullscreenQuadNative.vert", "ege");
	private static final Uri FRAGMENT = new Uri("DATA", "shadow/debugDepthNative.frag", "ege");
	/** The name of the depth map in the shader. */
	private static final String DEPTH_MAP = "in_depthTexture";
	/** Position (3 floats, location 0) and texture coordinate (2 floats, location 1) of a vertex of the quad. */
	private static final VertexLayout LAYOUT = new VertexLayout(List.of(new VertexBinding(0, 5 * Float.BYTES, false)),
			List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0), new VertexAttribute(1, 0, VertexFormat.FLOAT2, 3 * Float.BYTES)));
	/** The quad of the facade: two triangles (0, 1, 2) and (0, 2, 3) of the four corners, as the facade's indices. */
	//@formatter:off
	private static final float[] QUAD = {
		-1f, -1f, 0f, 0f, 0f,
		 1f, -1f, 0f, 1f, 0f,
		 1f,  1f, 0f, 1f, 1f,
		-1f, -1f, 0f, 0f, 0f,
		 1f,  1f, 0f, 1f, 1f,
		-1f,  1f, 0f, 0f, 1f,
	};
	//@formatter:on

	/** The last viewport this drawer set on a pass, for the tests. */
	private PixelRect lastViewport;
	private RenderDevice device;
	private boolean unusable;
	private ShaderProgram program;
	private GpuBuffer quad;
	private Pipeline pipeline;
	private SetLayout mapSet;
	private int mapBinding;
	private final SetCache cache = new SetCache();

	/**
	 * Whether the thumbnails can be drawn into the pass of the view: the objects are made at the first call, and again on another
	 * device. Nothing is recorded.
	 * @param pass the pass of the view being drawn, null for none
	 * @return false without a pass with pixels, or when the program does not load or the pipeline is refused
	 */
	public boolean usable(final ViewPass pass) {
		return pass != null && !pass.isEmpty() && ready(pass.device());
	}

	/**
	 * Draw a map as a thumbnail: the viewport of the pass becomes {@code rect} (the scissor box of the view stays), one draw of
	 * the quad. Call {@link #finish} after the last thumbnail.
	 * @param pass the pass of the view being drawn
	 * @param map the depth texture of a shadow map
	 * @param rect the rectangle in the window, pixels, origin at the bottom left
	 * @return true when the draw was recorded
	 */
	public boolean draw(final ViewPass pass, final GpuTexture map, final PixelRect rect) {
		if (map == null || map.isDestroyed() || !usable(pass)) {
			return false;
		}
		final ResourceSet set = mapSet(map);
		final RenderPassEncoder encoder = pass.encoder();
		encoder.setPipeline(this.pipeline);
		encoder.setViewport(rect);
		this.lastViewport = rect;
		encoder.setVertexBuffer(0, this.quad, 0);
		encoder.bindSet(1, set);
		encoder.draw(6, 0);
		return true;
	}

	/**
	 * Give the viewport back to the view: what the draws that follow (the debug drawing of the other engines) expect.
	 * @param pass the pass of the view
	 */
	public void finish(final ViewPass pass) {
		if (pass != null && !pass.isEmpty() && pass.hasBegun()) {
			pass.encoder().setViewport(pass.viewport());
			this.lastViewport = pass.viewport();
		}
	}

	private ResourceSet mapSet(final GpuTexture map) {
		return this.cache.get(this.device, this.mapSet, List.of(map),
				() -> List.of(new ResourceBinding.Textures(this.mapBinding, List.of(map), this.device.sampler(sampler(map)))));
	}

	/**
	 * The sampler of a map. The facade read the maps linearly (the texture's own filter, only the compare mode switched off for
	 * the draw), so on OpenGL, where it is exact, the thumbnails are linear as well: that is what keeps them at 0 px of the
	 * facade's. Elsewhere a depth format is read linearly only when the device says it can (Vulkan: an optional format feature,
	 * {@code DeviceCapabilities.linearFilterFormats()}); otherwise {@link SamplerDesc#NEAREST_CLAMP}, which every device honours.
	 * @param map the depth texture
	 * @return the sampler description
	 */
	SamplerDesc sampler(final GpuTexture map) {
		if (this.device instanceof GlDevice || this.device.capabilities().linearFilterFormats().contains(map.desc().format())) {
			return SamplerDesc.LINEAR_CLAMP;
		}
		return SamplerDesc.NEAREST_CLAMP;
	}

	/**
	 * The last viewport set on a pass by {@link #draw} or {@link #finish}, for the tests.
	 * @return the rectangle, null before the first
	 */
	PixelRect lastViewport() {
		return this.lastViewport;
	}

	/**
	 * The pipeline, for the tests.
	 * @return the pipeline, null before the first use
	 */
	Pipeline pipeline() {
		return this.pipeline;
	}

	/**
	 * The program, for the tests.
	 * @return the program, null before the first use or when it cannot be drawn
	 */
	ShaderProgram program() {
		return this.program;
	}

	/**
	 * How many times a set 1 was made, for the tests.
	 * @return the count
	 */
	int setBuilds() {
		return this.cache.builds();
	}

	private boolean ready(final RenderDevice current) {
		if (current == null) {
			return false;
		}
		if (this.device == current && (this.unusable || this.program != null && !this.program.isDestroyed())) {
			return !this.unusable;
		}
		release();
		try {
			build(current);
			this.device = current;
			this.unusable = false;
			LOGGER.info("{}: the thumbnails of the shadow maps are drawn through the render API", this.program.label());
			return true;
		} catch (final RuntimeException e) {
			LOGGER.warn("The thumbnails of the shadow maps cannot be drawn through the render API (a build without the native shaders?), they are not drawn: {}",
					e.getMessage());
			release(current);
			this.device = current;
			this.unusable = true;
			return false;
		}
	}

	private void build(final RenderDevice current) {
		this.program = current.loadProgram(DepthThumbnailDrawer.VERTEX, DepthThumbnailDrawer.FRAGMENT);
		this.mapSet = this.program.reflection().set(1);
		BindingLayout mapLayout = null;
		if (this.mapSet != null) {
			for (final BindingLayout binding : this.mapSet.bindings()) {
				if (binding.kind() == BindingKind.TEXTURE && DepthThumbnailDrawer.DEPTH_MAP.equals(binding.name())) {
					mapLayout = binding;
				}
			}
		}
		if (mapLayout == null) {
			throw new RenderException(this.program.label(), "no sampler " + DepthThumbnailDrawer.DEPTH_MAP + " in set 1", "");
		}
		this.mapBinding = mapLayout.binding();
		this.quad = current.createBuffer(new BufferDesc("ege.shadow.thumbnail", (long) DepthThumbnailDrawer.QUAD.length * Float.BYTES,
				EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC), MemorySegment.ofArray(DepthThumbnailDrawer.QUAD));
		this.pipeline = current.pipeline(new PipelineState(this.program, DepthThumbnailDrawer.LAYOUT, Topology.TRIANGLES, RasterState.DEFAULT,
				DepthState.OFF, BlendState.OPAQUE), "ege.shadow.thumbnail");
	}

	/** Give the program, the quad and the sets back to their device (destroyLater), and forget the objects. */
	public void release() {
		release(this.device);
	}

	private void release(final RenderDevice owner) {
		this.cache.release();
		if (owner != null) {
			DepthThumbnailDrawer.giveBack(owner, this.program);
			DepthThumbnailDrawer.giveBack(owner, this.quad);
		}
		this.device = null;
		this.program = null;
		this.quad = null;
		this.pipeline = null;
		this.mapSet = null;
		this.unusable = false;
	}

	private static void giveBack(final RenderDevice owner, final GpuObject object) {
		if (object != null && !object.isDestroyed()) {
			owner.destroyLater(object);
		}
	}
}
