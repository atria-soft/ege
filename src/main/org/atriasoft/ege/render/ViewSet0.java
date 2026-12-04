package org.atriasoft.ege.render;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.ege.engines.EngineShadow;
import org.atriasoft.ege.shadow.ShadowCascade;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.RenderTarget;
import org.atriasoft.gale.render.RenderTargetDesc;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.shader.ViewScene;

/**
 * Set 0 of a view (gale/doc/RENDER_R4.md section 3.3): the {@code View} block of {@code gale:view_scene.glsl} (projection,
 * view, the 12 light-space matrices, the cascade splits, the counts, the PCF half kernel) and the 12 shadow maps sampled through
 * the comparing sampler, written once per view by ege and bound as it is by every native program of the view (ege's, and
 * eMapRender's and dementia's later). Its layout is {@link ViewScene}, read through the reflection of that declaration, so a
 * change of the shader's block is a change of {@link ViewScene} and of this class's tests, not of this class.
 * <ul>
 * <li>The projection is written in [0, 1] ({@link ClipSpace#zeroToOne}: the one conversion point, RENDER_R4.md section 3.7); the
 * light-space matrices stay in [-1, 1], a receiver compares window depths whatever the convention of the caster that wrote
 * the map.</li>
 * <li>Vulkan wants a valid descriptor at every element of an array, and a set of the API needs all its members: the maps a view
 * does not have (fewer casters or cascades, an inset without shadow) are a <b>dummy</b> map, 1x1 with a depth of 1 (every comparison
 * says "lit"). It is made by {@link #prepare}, outside any pass.</li>
 * <li>The set (a {@link SetCache}) is made again when a map changed (a new texture after a resize) or the list changed.</li>
 * </ul>
 * Rendering thread only.
 */
public final class ViewSet0 {
	/** The block the draws of the view write and bind: one per {@code ViewSet0}, copied into the ring at each {@code bindSet}. */
	private static final ProgramReflection REFLECTION = new ProgramReflection(ShaderDialect.NATIVE, List.of(), List.of(ViewScene.set0()), null);

	/**
	 * The shadow data of a view: what the engine computed for the camera.
	 *
	 * @param casterCount the casters drawn (the celestial bodies that cast)
	 * @param cascadeCount the cascades per caster
	 * @param pcfHalfKernel 0 hard, 1 medium (3x3), 2 soft (5x5)
	 * @param lightSpace the light-space matrices, in [-1, 1], flat index {@code caster * cascadeCount + cascade} (at most 12)
	 * @param cascadeSplits the split distances in world units, at most 4
	 * @param maps the depth textures, the same index, null for a map that is not there
	 */
	public record Shadows(int casterCount, int cascadeCount, int pcfHalfKernel, List<Matrix4f> lightSpace, float[] cascadeSplits,
			List<GpuTexture> maps) {
		/** No shadow: the receivers see everything lit. */
		public static Shadows none() {
			return new Shadows(0, 0, 0, List.of(), new float[0], List.of());
		}

		/**
		 * What the engine computed for the camera it drew its maps for.
		 * @param engine the shadow engine, null for none
		 * @return the data, {@link #none()} without an engine or without a caster
		 */
		public static Shadows of(final EngineShadow engine) {
			if (engine == null || engine.isReleased() || engine.getActiveShadowCasterCount() == 0) {
				return Shadows.none();
			}
			final int casters = engine.getActiveShadowCasterCount();
			final int cascades = engine.getCascadeCount();
			final int total = Math.min(casters * cascades, ViewScene.SHADOW_MAPS);
			final List<Matrix4f> matrices = new ArrayList<>();
			final List<GpuTexture> maps = new ArrayList<>();
			for (int i = 0; i < total; i++) {
				matrices.add(engine.getLightSpaceMatrix(i));
				final ShadowCascade cascade = engine.getCascade(i / cascades, i % cascades);
				maps.add(cascade == null ? null : cascade.getResources().getDepthTexture());
			}
			final float[] splits = engine.getCascadeSplitDistances();
			return new Shadows(casters, cascades, engine.getPcfHalfKernel(), matrices, splits == null ? new float[0] : splits, maps);
		}
	}

	private final UniformData block = UniformData.forBlock(0, 0, ViewScene.view());
	private final UniformRef projection = ViewSet0.REFLECTION.uniform("in_matrixProjection");
	private final UniformRef viewMatrix = ViewSet0.REFLECTION.uniform("in_matrixView");
	private final UniformRef[] lightSpace = new UniformRef[ViewScene.SHADOW_MAPS];
	private final UniformRef[] splits = new UniformRef[ViewScene.CASCADES];
	private final UniformRef casterCount = ViewSet0.REFLECTION.uniform("in_shadowCasterCount");
	private final UniformRef cascadeCount = ViewSet0.REFLECTION.uniform("in_cascadeCount");
	private final UniformRef pcfHalfKernel = ViewSet0.REFLECTION.uniform("in_pcfHalfKernel");
	private final SetCache cache = new SetCache();
	private RenderTarget dummy;
	/** The maps given for the last shadow data, kept for the draws of a view (no list is made per draw). */
	private Shadows lastShadows;
	private RenderTarget lastDummy;
	private List<GpuTexture> lastMaps;
	private RenderDevice dummyDevice;

	public ViewSet0() {
		for (int i = 0; i < ViewScene.SHADOW_MAPS; i++) {
			this.lightSpace[i] = ViewSet0.REFLECTION.uniform("in_lightSpaceMatrix[" + i + "]");
		}
		for (int i = 0; i < ViewScene.CASCADES; i++) {
			this.splits[i] = ViewSet0.REFLECTION.uniform("in_cascadeSplits[" + i + "]");
		}
	}

	/**
	 * Make the dummy shadow map, once per device: a depth target of 1x1 cleared to 1 in a pass of its own, so it must be called
	 * outside any pass (before the view opens: {@code ScenePasses.renderAhead}). The dummy is kept only once its clear pass
	 * closed: called inside a pass it throws and keeps nothing, the next call outside one makes and clears it.
	 * @param device the device of the frame
	 * @param frame the frame being drawn
	 * @throws IllegalStateException inside a pass of the frame
	 */
	public void prepare(final RenderDevice device, final Frame frame) {
		if (this.dummy != null && this.dummyDevice == device) {
			return;
		}
		dropDummy();
		final RenderTarget made = RenderTarget.create(device, new RenderTargetDesc("viewSet0.dummyShadow", 1, 1, List.of(),
				TextureFormat.DEPTH24, 1));
		try {
			frame.encoder().beginPass(new RenderPassDesc("viewSet0 dummy shadow map", List.of(),
					new DepthAttachment(TextureView.of(made.depth()), LoadOp.CLEAR, StoreOp.STORE, 1.0f, null, null), null)).close();
		} catch (final RuntimeException e) {
			// inside a pass, for one: the map was not cleared, so it is not kept (the next prepare makes it again)
			made.destroy();
			throw e;
		}
		this.dummy = made;
		this.dummyDevice = device;
	}

	private void dropDummy() {
		if (this.dummy != null) {
			this.dummy.destroy();
		}
		this.dummy = null;
		this.dummyDevice = null;
	}

	/**
	 * The dummy map.
	 * @return the texture, null before {@link #prepare}
	 */
	public GpuTexture dummyMap() {
		return this.dummy == null ? null : this.dummy.depth();
	}

	/**
	 * Write the View block for a view.
	 * @param view the view: its camera gives the view matrix, its projection (in [-1, 1]) becomes [0, 1]
	 * @param shadows the shadow data
	 * @return the block (also {@link #block()})
	 * @throws IllegalStateException for a view without projection (the legacy overloads: the engines read the facade's stack)
	 */
	public UniformData write(final SceneView view, final Shadows shadows) {
		if (view.projection() == null) {
			throw new IllegalStateException("the view " + view.name() + " has no projection: set 0 needs one (SceneView.legacy has none)");
		}
		this.block.set(this.projection, view.projectionZeroToOne());
		this.block.set(this.viewMatrix, view.camera().getConvertionMatrix());
		final int total = Math.min(shadows.lightSpace().size(), ViewScene.SHADOW_MAPS);
		for (int i = 0; i < ViewScene.SHADOW_MAPS; i++) {
			this.block.set(this.lightSpace[i], i < total ? shadows.lightSpace().get(i) : Matrix4f.IDENTITY);
		}
		for (int i = 0; i < ViewScene.CASCADES; i++) {
			this.block.set(this.splits[i], i < shadows.cascadeSplits().length ? shadows.cascadeSplits()[i] : 0.0f);
		}
		this.block.set(this.casterCount, shadows.casterCount());
		this.block.set(this.cascadeCount, shadows.cascadeCount());
		this.block.set(this.pcfHalfKernel, shadows.pcfHalfKernel());
		return this.block;
	}

	/**
	 * The View block as it was last written.
	 * @return the block
	 */
	public UniformData block() {
		return this.block;
	}

	/**
	 * The 12 textures of the set for these shadows: the maps, the dummy for the others.
	 * @param shadows the shadow data
	 * @return 12 textures
	 * @throws IllegalStateException before {@link #prepare}
	 */
	public List<GpuTexture> maps(final Shadows shadows) {
		if (this.dummy == null) {
			throw new IllegalStateException("ViewSet0.prepare was not called: no dummy shadow map");
		}
		// the same list for every draw of a view (the shadow data is the same instance until the view ends), while no map in it died
		if (this.lastShadows == shadows && this.lastMaps != null && this.lastDummy == this.dummy && alive(this.lastMaps)) {
			return this.lastMaps;
		}
		final List<GpuTexture> textures = new ArrayList<>(ViewScene.SHADOW_MAPS);
		for (int i = 0; i < ViewScene.SHADOW_MAPS; i++) {
			final GpuTexture map = i < shadows.maps().size() ? shadows.maps().get(i) : null;
			textures.add(map != null && !map.isDestroyed() ? map : this.dummy.depth());
		}
		this.lastShadows = shadows;
		this.lastDummy = this.dummy;
		this.lastMaps = List.copyOf(textures);
		return this.lastMaps;
	}

	private static boolean alive(final List<GpuTexture> textures) {
		for (int i = 0; i < textures.size(); i++) {
			if (textures.get(i).isDestroyed()) {
				return false;
			}
		}
		return true;
	}

	/**
	 * The set 0 for these shadows, made again when a map changed.
	 * @param device the device of the frame
	 * @param shadows the shadow data
	 * @return the set
	 */
	public ResourceSet resources(final RenderDevice device, final Shadows shadows) {
		final List<GpuTexture> textures = maps(shadows);
		return this.cache.get(device, ViewScene.set0(), textures, () -> List.of(new ResourceBinding.Ring(0),
				new ResourceBinding.Textures(1, textures, device.sampler(SamplerDesc.SHADOW))));
	}

	/**
	 * Bind set 0 into a pass: the block (copied into the ring) and the maps.
	 * @param encoder the encoder of the pass
	 * @param device the device of the frame
	 * @param shadows the shadow data the block was written with
	 */
	public void bind(final RenderPassEncoder encoder, final RenderDevice device, final Shadows shadows) {
		encoder.bindSet(0, resources(device, shadows), this.block);
	}

	/**
	 * How many times the set was made (changes with a map).
	 * @return the count
	 */
	public int setBuilds() {
		return this.cache.builds();
	}

	/** Give the set and the dummy back ({@code destroyLater}). */
	public void release() {
		this.cache.release();
		dropDummy();
	}
}
