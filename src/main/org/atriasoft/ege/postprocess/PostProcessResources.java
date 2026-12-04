package org.atriasoft.ege.postprocess;

import java.lang.foreign.MemorySegment;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.ege.render.ClipSpace;
import org.atriasoft.ege.render.SetCache;
import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuObject;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.IndexType;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.RenderTarget;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.loader3d.resources.MeshDraw;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The device objects of the post-process through gale's render API (lot R4.3e of gale/doc/RENDER_R4.md): the three native
 * programs ({@code silhouetteNative}, {@code outlineNative}, {@code maskOverlayNative}), the full-screen quad, the pipelines and
 * the sets that sample the silhouettes. One per {@link org.atriasoft.ege.engines.EnginePostProcess}; made at the first use on
 * the device of the frame, made again on another one; given back by {@link #release()} ({@code destroyLater}).
 * <p>
 * Two sides, which never meet in a pass:
 * <ul>
 * <li>{@link #silhouette}, ahead of the view ({@code Phase.AHEAD}): the mesh of an entity white on black into the R8 target of the
 * entity, its own pass with its own depth (self occlusion; the depth is not kept). Depth test {@code LESS} with write, no culling,
 * filled, no blending: what the facade drew into its framebuffer;</li>
 * <li>{@link #outline} and {@link #overlay}, inside the pass of the view ({@code Step.OVERLAY}): a full-screen quad that samples the
 * silhouette (set 1, {@link SamplerDesc#NEAREST_CLAMP}, the nearest filter and the clamped edges of the facade's texture) and
 * writes where the shader keeps the pixel. No depth test, no depth write, the blending of the effect ({@code ALPHA} for the
 * outline and the tint, {@code ADDITIVE} for the glow: the facade's {@code blendFuncAuto} and {@code SRC_ALPHA, ONE}), and a
 * pipeline carries it, so nothing is left to restore for the draws that follow.</li>
 * </ul>
 * A program that does not load (a build without the native shaders) is said once and its draws are skipped; a pipeline the device
 * refuses is remembered per key (one error each). There is no fallback on the facade: it needed a framebuffer of its own and
 * the end of the pass of the view, which is what this lot removes. Rendering thread only.
 *
 * @see PostProcessEffect
 * @see org.atriasoft.ege.engines.EnginePostProcess
 */
public final class PostProcessResources {
	private static final Logger LOGGER = LoggerFactory.getLogger(PostProcessResources.class);
	private static final Uri QUAD_VERTEX = new Uri("DATA", "postprocess/fullscreenQuadNative.vert", "ege");
	private static final Uri SILHOUETTE_VERTEX = new Uri("DATA", "postprocess/silhouetteNative.vert", "ege");
	private static final Uri SILHOUETTE_FRAGMENT = new Uri("DATA", "postprocess/silhouetteNative.frag", "ege");
	private static final Uri OUTLINE_FRAGMENT = new Uri("DATA", "postprocess/outlineNative.frag", "ege");
	private static final Uri MASK_FRAGMENT = new Uri("DATA", "postprocess/maskOverlayNative.frag", "ege");
	/** The name of the silhouette in the shaders of the effects. */
	private static final String SILHOUETTE_MAP = "in_silhouetteTexture";
	/** Position (3 floats, location 0) and texture coordinate (2 floats, location 1) of a vertex of the quad. */
	private static final VertexLayout QUAD_LAYOUT = new VertexLayout(List.of(new VertexBinding(0, 5 * Float.BYTES, false)),
			List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0), new VertexAttribute(1, 0, VertexFormat.FLOAT2, 3 * Float.BYTES)));
	/** The two triangles (0, 1, 2) and (0, 2, 3) of the quad of the facade, as six vertices. */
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
	/** The clear colour of a silhouette: black, nothing there. */
	private static final Color CLEAR = new Color(0.0f, 0.0f, 0.0f, 0.0f);

	/** The three draws of the effects, each its program and its blending. */
	private enum Kind {
		OUTLINE(BlendState.ALPHA), TINT(BlendState.ALPHA), ADDITIVE(BlendState.ADDITIVE);

		final BlendState blend;

		Kind(final BlendState blend) {
			this.blend = blend;
		}

		boolean isOutline() {
			return this == OUTLINE;
		}
	}

	/** What a silhouette pipeline is made for: the layout of the mesh and how its vertices are assembled. */
	private record SilhouetteKey(VertexLayout layout, Topology topology) {
	}

	/** A full-screen program: the program, its Draw block, the sampler of the silhouette and the sets that bind it. */
	private static final class Fullscreen {
		final ShaderProgram program;
		final UniformData draw;
		final SetLayout mapSet;
		final int mapBinding;
		final UniformRef color;
		final UniformRef size;
		final UniformRef texel;
		final SetCache sets = new SetCache();

		Fullscreen(final ShaderProgram program, final boolean outline) {
			this.program = program;
			final SetLayout drawSet = program.reflection().set(2);
			if (drawSet == null || !drawSet.hasRingBlock()) {
				throw new RenderException(program.label(), "no Draw block (set 2, binding 0): the program reads its colour there", "");
			}
			this.draw = UniformData.forBinding(2, drawSet.binding(0));
			this.mapSet = program.reflection().set(1);
			BindingLayout map = null;
			if (this.mapSet != null) {
				for (final BindingLayout binding : this.mapSet.bindings()) {
					if (binding.kind() == BindingKind.TEXTURE && SILHOUETTE_MAP.equals(binding.name())) {
						map = binding;
					}
				}
			}
			if (map == null) {
				throw new RenderException(program.label(), "no sampler " + SILHOUETTE_MAP + " in set 1", "");
			}
			this.mapBinding = map.binding();
			this.color = program.uniform(outline ? "in_outlineColor" : "in_overlayColor");
			this.size = outline ? program.uniform("in_outlineSize") : null;
			this.texel = outline ? program.uniform("in_texelSize") : null;
		}
	}

	/** The silhouette program: the Draw block (projection, view) and the push constant (transformation). */
	private static final class Silhouette {
		final ShaderProgram program;
		final UniformData draw;
		final UniformData push;
		final UniformRef projection;
		final UniformRef view;
		final UniformRef transform;

		Silhouette(final ShaderProgram program) {
			this.program = program;
			final SetLayout drawSet = program.reflection().set(2);
			if (drawSet == null || !drawSet.hasRingBlock() || program.reflection().pushConstants() == null) {
				throw new RenderException(program.label(),
						"no Draw block (set 2) or no push constants: the program reads the projection, the view and the transformation there", "");
			}
			this.draw = UniformData.forBinding(2, drawSet.binding(0));
			this.push = UniformData.forPushConstants(program.reflection().pushConstants());
			this.projection = program.uniform("in_matrixProjection");
			this.view = program.uniform("in_matrixView");
			this.transform = program.uniform("in_matrixTransformation");
		}
	}

	/** The device the objects below belong to, null before the first use. */
	private RenderDevice device;
	private Silhouette silhouette;
	private final Map<Kind, Fullscreen> fullscreens = new EnumMap<>(Kind.class);
	private GpuBuffer quad;
	private final Map<SilhouetteKey, Pipeline> silhouettePipelines = new HashMap<>();
	private final Map<Kind, Pipeline> effectPipelines = new EnumMap<>(Kind.class);
	/** What the device refused or could not load, each said once: the programs ("silhouette", "outline", "mask") and the pipelines. */
	private final Set<Object> failed = new HashSet<>();
	/** The layout of the mesh and the layout of the pipeline made from it, by identity (a mesh always gives the same one). */
	private VertexLayout lastFull;
	private VertexLayout lastDepth;
	private boolean warnedLayout;

	/**
	 * Whether the silhouettes can be drawn on the device: the program is loaded at the first call (said once when it cannot be).
	 * @param current the device of the frame
	 * @return false when the program does not load
	 */
	public boolean silhouetteReady(final RenderDevice current) {
		if (current == null || !onDevice(current)) {
			return false;
		}
		if (this.silhouette != null && !this.silhouette.program.isDestroyed()) {
			return true;
		}
		if (this.failed.contains("silhouette")) {
			return false;
		}
		try {
			this.silhouette = new Silhouette(current.loadProgram(SILHOUETTE_VERTEX, SILHOUETTE_FRAGMENT));
			LOGGER.info("{}: the silhouettes of the post-process are drawn through the render API", this.silhouette.program.label());
			return true;
		} catch (final RuntimeException e) {
			LOGGER.warn("The silhouettes of the post-process cannot be drawn through the render API (a build without the native shaders?), the effects are not drawn: {}",
					e.getMessage());
			this.failed.add("silhouette");
			return false;
		}
	}

	/**
	 * Draw the silhouette of a mesh into the target of its entity, ahead of the view: a pass of its own (colour cleared to nothing,
	 * depth cleared to 1 and not kept) with one draw of the mesh, or none when the mesh is not sent to the device yet (the
	 * silhouette is empty this frame: the target is cleared all the same, so an effect never samples what an earlier frame left).
	 * @param frame the frame being drawn
	 * @param current the device of the frame
	 * @param target the target of the entity: one R8 colour texture and a depth
	 * @param projection the projection of the view, depth in [-1, 1] as the facade's (converted here)
	 * @param view the view matrix of the camera
	 * @param transform the place of the entity in the world
	 * @param mesh what the mesh gave for this frame ({@code ResourceStaticMesh.drawInfo()}), null when it is not sent yet
	 * @return true when the pass was recorded
	 */
	public boolean silhouette(final Frame frame, final RenderDevice current, final RenderTarget target, final Matrix4f projection, final Matrix4f view,
			final Matrix4f transform, final MeshDraw mesh) {
		if (frame == null || target == null || target.depth() == null || !silhouetteReady(current)) {
			return false;
		}
		final VertexLayout depthLayout = mesh == null || mesh.count() <= 0 ? null : depthLayout(mesh.layout());
		final Pipeline pipeline = depthLayout == null ? null : silhouettePipeline(mesh.layout(), depthLayout, mesh.topology());
		try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("ege.silhouette",
				List.of(new ColorAttachment(TextureView.of(target.color(0)), LoadOp.CLEAR, StoreOp.STORE, CLEAR, null)),
				new DepthAttachment(TextureView.of(target.depth()), LoadOp.CLEAR, StoreOp.DONT_CARE, 1.0f, null, null), null))) {
			if (pipeline != null) {
				drawMesh(pass, pipeline, depthLayout, projection, view, transform, mesh);
			}
		}
		return true;
	}

	private void drawMesh(final RenderPassEncoder pass, final Pipeline pipeline, final VertexLayout depthLayout, final Matrix4f projection,
			final Matrix4f view, final Matrix4f transform, final MeshDraw mesh) {
		final VertexBinding binding = depthLayout.bindings().get(0);
		final GpuBuffer positions = binding.binding() < mesh.streams().size() ? mesh.streams().get(binding.binding()) : null;
		if (positions == null) {
			return;
		}
		int drawn = mesh.count();
		if (mesh.indices() == null) {
			// no more vertices than the stream holds (the count of data set since may be above the buffer)
			drawn = (int) Math.min(drawn, positions.desc().size() / binding.stride());
			if (drawn <= 0) {
				return;
			}
		}
		this.silhouette.draw.set(this.silhouette.projection, ClipSpace.zeroToOne(projection));
		this.silhouette.draw.set(this.silhouette.view, view);
		this.silhouette.push.set(this.silhouette.transform, transform);
		pass.setPipeline(pipeline);
		pass.setVertexBuffer(binding.binding(), positions, 0);
		pass.setDrawUniforms(this.silhouette.draw);
		pass.pushConstants(this.silhouette.push);
		if (mesh.indices() != null) {
			pass.setIndexBuffer(mesh.indices(), 0, mesh.indexType() == null ? IndexType.UINT32 : mesh.indexType());
			pass.drawIndexed(drawn, 0, 0);
		} else {
			pass.draw(drawn, 0);
		}
	}

	/** The layout of the pipeline: the position, attribute 0, of the layout of the mesh alone; null for a layout without one. */
	private VertexLayout depthLayout(final VertexLayout layout) {
		if (layout == this.lastFull) {
			return this.lastDepth;
		}
		final VertexAttribute position = layout.attribute(0);
		VertexLayout made = null;
		if (position != null) {
			made = new VertexLayout(List.of(layout.binding(position.binding())), List.of(position));
		} else if (!this.warnedLayout) {
			this.warnedLayout = true;
			LOGGER.warn("A mesh of the post-process whose vertex layout has no position at location 0 has no silhouette");
		}
		this.lastFull = layout;
		this.lastDepth = made;
		return made;
	}

	private Pipeline silhouettePipeline(final VertexLayout full, final VertexLayout depthLayout, final Topology topology) {
		final SilhouetteKey key = new SilhouetteKey(full, topology);
		Pipeline found = this.silhouettePipelines.get(key);
		if (found == null) {
			if (this.failed.contains(key)) {
				return null;
			}
			try {
				found = this.device.pipeline(new PipelineState(this.silhouette.program, depthLayout, topology, RasterState.DEFAULT,
						DepthState.LESS_WRITE, BlendState.OPAQUE), "ege.silhouette");
			} catch (final RuntimeException e) {
				LOGGER.error("No pipeline for the silhouettes of the post-process on this device for the layout {} as {}: its meshes have none", full,
						topology, e);
				this.failed.add(key);
				return null;
			}
			this.silhouettePipelines.put(key, found);
		}
		return found;
	}

	/**
	 * Record an outline around a silhouette into the pass of the view: every pixel outside the silhouette that has a filled pixel
	 * within {@code widthPixels} of it gets the colour, blended by its alpha.
	 * @param mask the pass of the view and the silhouette
	 * @param color the colour of the outline
	 * @param widthPixels the width of the outline in pixels
	 * @return true when the draw was recorded
	 */
	public boolean outline(final PostProcessMask mask, final Color color, final float widthPixels) {
		final Fullscreen outline = fullscreen(mask, Kind.OUTLINE);
		if (outline == null) {
			return false;
		}
		outline.draw.set(outline.color, color);
		outline.draw.set(outline.size, widthPixels);
		outline.draw.set(outline.texel, new Vector2f(1.0f / mask.width(), 1.0f / mask.height()));
		return drawQuad(mask, outline, Kind.OUTLINE);
	}

	/**
	 * Record a colour over a silhouette into the pass of the view: the pixels the silhouette covers get the colour.
	 * @param mask the pass of the view and the silhouette
	 * @param color the colour; its alpha is the intensity
	 * @param additive true to add the colour ({@code SRC_ALPHA, ONE}: a glow), false to blend it by its alpha (a tint)
	 * @return true when the draw was recorded
	 */
	public boolean overlay(final PostProcessMask mask, final Color color, final boolean additive) {
		final Kind kind = additive ? Kind.ADDITIVE : Kind.TINT;
		final Fullscreen overlay = fullscreen(mask, kind);
		if (overlay == null) {
			return false;
		}
		overlay.draw.set(overlay.color, color);
		return drawQuad(mask, overlay, kind);
	}

	private boolean drawQuad(final PostProcessMask mask, final Fullscreen fullscreen, final Kind kind) {
		final Pipeline pipeline = effectPipeline(fullscreen, kind);
		if (pipeline == null) {
			return false;
		}
		final GpuTexture silhouette = mask.silhouette();
		final ResourceSet set = fullscreen.sets.get(this.device, fullscreen.mapSet, List.of(silhouette, mask.generation()),
				() -> List.of(new ResourceBinding.Textures(fullscreen.mapBinding, List.of(silhouette), this.device.sampler(SamplerDesc.NEAREST_CLAMP))));
		final RenderPassEncoder encoder = mask.pass().encoder();
		encoder.setPipeline(pipeline);
		encoder.setVertexBuffer(0, this.quad, 0);
		encoder.bindSet(1, set);
		encoder.setDrawUniforms(fullscreen.draw);
		encoder.draw(6, 0);
		return true;
	}

	/** The program of an effect on the device of the pass, null when there is none (nothing is drawn). */
	private Fullscreen fullscreen(final PostProcessMask mask, final Kind kind) {
		final ViewPass pass = mask.pass();
		if (pass == null || pass.isEmpty() || mask.silhouette() == null || mask.silhouette().isDestroyed() || !onDevice(pass.device())) {
			return null;
		}
		final Kind program = kind.isOutline() ? Kind.OUTLINE : Kind.TINT;
		final String programName = kind.isOutline() ? "outline" : "mask";
		Fullscreen found = this.fullscreens.get(program);
		if (found != null && !found.program.isDestroyed() && this.quad != null && !this.quad.isDestroyed()) {
			return found;
		}
		if (this.failed.contains(programName)) {
			return null;
		}
		try {
			if (this.quad == null || this.quad.isDestroyed()) {
				this.quad = this.device.createBuffer(new BufferDesc("ege.postprocess.quad", (long) QUAD.length * Float.BYTES,
						EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC), MemorySegment.ofArray(QUAD));
			}
			if (found != null) {
				found.sets.release();
			}
			found = new Fullscreen(this.device.loadProgram(QUAD_VERTEX, kind.isOutline() ? OUTLINE_FRAGMENT : MASK_FRAGMENT), kind.isOutline());
			this.fullscreens.put(program, found);
			LOGGER.info("{}: the effects of the post-process are drawn through the render API", found.program.label());
			return found;
		} catch (final RuntimeException e) {
			LOGGER.warn("The {} effects of the post-process cannot be drawn through the render API (a build without the native shaders?), they are not drawn: {}",
					programName, e.getMessage());
			this.failed.add(programName);
			return null;
		}
	}

	private Pipeline effectPipeline(final Fullscreen fullscreen, final Kind kind) {
		Pipeline found = this.effectPipelines.get(kind);
		if (found == null) {
			if (this.failed.contains(kind)) {
				return null;
			}
			try {
				found = this.device.pipeline(new PipelineState(fullscreen.program, QUAD_LAYOUT, Topology.TRIANGLES, RasterState.DEFAULT, DepthState.OFF,
						kind.blend), "ege.postprocess." + kind.name().toLowerCase());
			} catch (final RuntimeException e) {
				LOGGER.error("No pipeline for the {} effect of the post-process on this device: it is not drawn", kind, e);
				this.failed.add(kind);
				return null;
			}
			this.effectPipelines.put(kind, found);
		}
		return found;
	}

	/** Make the objects belong to {@code current}: given back and forgotten when they were made on another device. */
	private boolean onDevice(final RenderDevice current) {
		if (this.device == current) {
			return true;
		}
		release();
		this.device = current;
		return current != null;
	}

	/**
	 * How many pipelines were made, for the tests.
	 * @return the count of silhouette and effect pipelines
	 */
	int pipelineCount() {
		return this.silhouettePipelines.size() + this.effectPipelines.size();
	}

	/**
	 * How many times a set that samples a silhouette was made, for the tests.
	 * @return the count, all the effect programs together
	 */
	int setBuilds() {
		int builds = 0;
		for (final Fullscreen fullscreen : this.fullscreens.values()) {
			builds += fullscreen.sets.builds();
		}
		return builds;
	}

	/**
	 * The program of the silhouettes, for the tests.
	 * @return the program, null before the first use or when it cannot be drawn
	 */
	ShaderProgram silhouetteProgram() {
		return this.silhouette == null ? null : this.silhouette.program;
	}

	/**
	 * The pipeline of a silhouette, for the tests.
	 * @param layout the layout of the mesh
	 * @param topology its topology
	 * @return the pipeline, null when none was made for them
	 */
	Pipeline silhouettePipelineOf(final VertexLayout layout, final Topology topology) {
		return this.silhouettePipelines.get(new SilhouetteKey(layout, topology));
	}

	/**
	 * The pipeline of an effect, for the tests.
	 * @param additive the glow
	 * @param outline the outline (before {@code additive})
	 * @return the pipeline, null when none was made
	 */
	Pipeline effectPipelineOf(final boolean outline, final boolean additive) {
		return this.effectPipelines.get(outline ? Kind.OUTLINE : additive ? Kind.ADDITIVE : Kind.TINT);
	}

	/**
	 * The Draw block of an effect program as the last draw wrote it, for the tests.
	 * @param outline the outline program, else the mask program (the tint and the glow)
	 * @return the values, null before the first draw
	 */
	UniformData effectDraw(final boolean outline) {
		final Fullscreen found = this.fullscreens.get(outline ? Kind.OUTLINE : Kind.TINT);
		return found == null ? null : found.draw;
	}

	/**
	 * The Draw block of the silhouette program as the last draw wrote it, for the tests.
	 * @return the values, null before the first draw
	 */
	UniformData silhouetteDraw() {
		return this.silhouette == null ? null : this.silhouette.draw;
	}

	/**
	 * The push constants of the silhouette program as the last draw wrote them, for the tests.
	 * @return the values, null before the first draw
	 */
	UniformData silhouettePush() {
		return this.silhouette == null ? null : this.silhouette.push;
	}

	/**
	 * Give the programs, the quad and the sets back to their device ({@code destroyLater}) and forget the objects: the next use
	 * makes them again. The failures are forgotten too, a build with its shaders may come.
	 */
	public void release() {
		final RenderDevice owner = this.device;
		for (final Fullscreen fullscreen : this.fullscreens.values()) {
			fullscreen.sets.release();
			giveBack(owner, fullscreen.program);
		}
		if (this.silhouette != null) {
			giveBack(owner, this.silhouette.program);
		}
		giveBack(owner, this.quad);
		this.fullscreens.clear();
		this.silhouette = null;
		this.quad = null;
		this.silhouettePipelines.clear();
		this.effectPipelines.clear();
		this.failed.clear();
		this.lastFull = null;
		this.lastDepth = null;
		this.device = null;
	}

	private static void giveBack(final RenderDevice owner, final GpuObject object) {
		if (owner != null && object != null && !object.isDestroyed()) {
			owner.destroyLater(object);
		}
	}
}
