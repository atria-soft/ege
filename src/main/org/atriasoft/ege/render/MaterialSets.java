package org.atriasoft.ege.render;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.atriasoft.ege.Material;
import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;

/**
 * The set 1 of one material of a component (gale/doc/RENDER_R4.md section 3.3): at most four textures and the static block
 * {@code Material}. It is made from the layout of the program's set 1 by the names of its bindings: the textures a component gave
 * ({@link #texture}), {@code in_shadowMap} (the 12 shadow maps of the view, through the comparing sampler: a legacy receiver has
 * them in its set 1, a native one in its set 0), and the block {@code Material} (ambient, diffuse, specular, shininess of ege's
 * {@link Material}), a {@code UNIFORM} buffer made again when a value changes (the old one goes through {@code destroyLater}:
 * a change of material is rare, the rule of the one upload per frame does not apply to a buffer that is made, not updated).
 * <p>
 * The set is made again when what it binds changed: a texture that is not the one it was made with (a texture made again by a
 * resize or a device change, compared by identity, a destroyed one counts as changed), the buffer, the shadow maps
 * ({@link SetCache}). Rendering thread only.
 */
public final class MaterialSets {
	/** The sampler of the legacy receivers' shadow maps. */
	static final String SHADOW_MAPS = "in_shadowMap";
	/** The name of the static block of the material. */
	static final String MATERIAL_BLOCK = "Material";

	/** A texture given by name: the texture and how it is sampled. */
	private record Bound(GpuTexture texture, SamplerDesc sampler) {
	}

	/** No material has this version: stamps start at 1. */
	private static final long NO_VERSION = 0L;

	private final SetCache cache = new SetCache();
	private final Map<String, Bound> textures = new LinkedHashMap<>();
	private Material material = null;
	/** What {@link #material()} gives while none was given: made once, never changed. */
	private final Material defaultMaterial = new Material();
	private GpuBuffer buffer;
	private RenderDevice bufferDevice;
	/** The version of the material the buffer holds ({@link Material#getVersion()}), {@link #NO_VERSION} without a buffer. */
	private long bufferVersion = MaterialSets.NO_VERSION;
	/** The key of the set being resolved, kept between draws. */
	private final List<Object> scratchKey = new ArrayList<>();
	private UniformData blockData;
	private ShaderProgram blockProgram;

	/**
	 * Give the texture a binding of that name samples.
	 * @param name the sampler as the shader declares it ({@code in_textureBase})
	 * @param texture the texture, null while it is not made
	 * @param sampler how it is sampled
	 */
	public void texture(final String name, final GpuTexture texture, final SamplerDesc sampler) {
		this.textures.put(name, new Bound(texture, sampler));
	}

	/**
	 * The material whose factors the block {@code Material} (or the legacy {@code in_material}) holds.
	 * @param value the material, null for the default one
	 */
	public void material(final Material value) {
		this.material = value;
	}

	/**
	 * The material as it is now.
	 * @return the material, the default one when none was given
	 */
	public Material material() {
		return this.material != null ? this.material : this.defaultMaterial;
	}

	/**
	 * How many times the set was made (it changes with a texture).
	 * @return the count
	 */
	public int setBuilds() {
		return this.cache.builds();
	}

	/**
	 * Whether the program has a block {@code Material} in its set 1 (a legacy one has {@code in_material} in its Draw block).
	 * @param program the program
	 * @return true when the block is written here
	 */
	static boolean hasBlock(final ShaderProgram program) {
		final SetLayout layout = program.reflection().set(1);
		if (layout == null) {
			return false;
		}
		for (final BindingLayout binding : layout.bindings()) {
			if (binding.kind() == BindingKind.BUFFER_BLOCK && MaterialSets.MATERIAL_BLOCK.equals(binding.name())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The set 1 for a program.
	 * @param device the device of the view
	 * @param program the program, whose set 1 layout says what to bind
	 * @param scene the view, for the shadow maps
	 * @return the set; null when a texture the layout needs is not given (or not made yet), or a binding has a name nobody serves
	 */
	ResourceSet resolve(final RenderDevice device, final ShaderProgram program, final SceneDraw scene) {
		final SetLayout layout = program.reflection().set(1);
		if (layout == null) {
			return null;
		}
		// the key of the set, in a list kept between draws: a draw that finds its set allocates nothing here
		final List<Object> key = this.scratchKey;
		key.clear();
		final List<BindingLayout> layoutBindings = layout.bindings();
		for (int i = 0; i < layoutBindings.size(); i++) {
			final BindingLayout binding = layoutBindings.get(i);
			if (binding.kind() == BindingKind.TEXTURE) {
				if (MaterialSets.SHADOW_MAPS.equals(binding.name())) {
					final List<GpuTexture> maps = scene.shadowMaps();
					for (int map = 0; map < maps.size(); map++) {
						key.add(maps.get(map));
					}
					continue;
				}
				final Bound bound = this.textures.get(binding.name());
				if (bound == null || bound.texture() == null || bound.texture().isDestroyed()) {
					return null;
				}
				key.add(bound.texture());
				key.add(bound.sampler());
			} else if (binding.kind() == BindingKind.BUFFER_BLOCK && MaterialSets.MATERIAL_BLOCK.equals(binding.name())) {
				key.add(block(device, program, binding));
			} else {
				return null;
			}
		}
		final ResourceSet found = this.cache.find(device, key);
		if (found != null) {
			return found;
		}
		// a set to make: its bindings, from the same objects as the key
		final List<ResourceBinding> bindings = new ArrayList<>();
		for (final BindingLayout binding : layoutBindings) {
			if (binding.kind() == BindingKind.TEXTURE) {
				if (MaterialSets.SHADOW_MAPS.equals(binding.name())) {
					bindings.add(new ResourceBinding.Textures(binding.binding(), List.copyOf(scene.shadowMaps()), device.sampler(SamplerDesc.SHADOW)));
				} else {
					final Bound bound = this.textures.get(binding.name());
					bindings.add(new ResourceBinding.Textures(binding.binding(), List.of(bound.texture()), device.sampler(bound.sampler())));
				}
			} else {
				bindings.add(new ResourceBinding.Block(binding.binding(), this.buffer, 0));
			}
		}
		return this.cache.put(device, layout, key, bindings);
	}

	/**
	 * The buffer of the block {@code Material} with the values of the material: made again when the material changed, which
	 * its {@link Material#getVersion() version} says (nothing is read or allocated when it did not).
	 */
	private GpuBuffer block(final RenderDevice device, final ShaderProgram program, final BindingLayout binding) {
		final Material value = material();
		final long version = value.getVersion();
		if (this.buffer != null && this.bufferDevice == device && !this.buffer.isDestroyed() && this.blockProgram == program
				&& this.bufferVersion == version) {
			return this.buffer;
		}
		releaseBuffer();
		if (this.blockProgram != program) {
			this.blockData = UniformData.forBlock(1, binding.binding(), binding.block());
			this.blockProgram = program;
		}
		final UniformRef ambient = program.uniform("in_material.ambientFactor");
		final UniformRef diffuse = program.uniform("in_material.diffuseFactor");
		final UniformRef specular = program.uniform("in_material.specularFactor");
		final UniformRef shininess = program.uniform("in_material.shininess");
		this.blockData.set(ambient, value.getAmbientFactor());
		this.blockData.set(diffuse, value.getDiffuseFactor());
		this.blockData.set(specular, value.getSpecularFactor());
		this.blockData.set(shininess, value.getShininess());
		final MemorySegment content = this.blockData.data();
		this.buffer = device.createBuffer(new BufferDesc("ege.material", content.byteSize(), EnumSet.of(BufferUsage.UNIFORM), BufferUpdate.STATIC),
				content);
		this.bufferDevice = device;
		this.bufferVersion = version;
		return this.buffer;
	}

	private void releaseBuffer() {
		if (this.buffer != null && this.bufferDevice != null && !this.buffer.isDestroyed()) {
			this.bufferDevice.destroyLater(this.buffer);
		}
		this.buffer = null;
		this.bufferDevice = null;
		this.bufferVersion = MaterialSets.NO_VERSION;
	}

	/**
	 * A value of the block {@code Material} as the last draw wrote it, for the tests.
	 * @param program the program of the block
	 * @param name the member, as the shader names it ({@code in_material.shininess})
	 * @param component which float of the member
	 * @return the value
	 */
	float blockValue(final ShaderProgram program, final String name, final int component) {
		final UniformRef ref = program.uniform(name);
		return this.blockData.data().get(ValueLayout.JAVA_FLOAT_UNALIGNED, ref.offset() + 4L * component);
	}

	/** Give the set and the buffer back ({@code destroyLater}). */
	public void release() {
		this.cache.release();
		releaseBuffer();
		this.blockProgram = null;
		this.blockData = null;
	}
}
