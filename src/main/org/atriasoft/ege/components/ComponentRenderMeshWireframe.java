package org.atriasoft.ege.components;

import java.util.Objects;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.Light;
import org.atriasoft.ege.components.part.PositionningInterface;
import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.ege.engines.EngineLight;
import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.ege.render.WireframeRenderer;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Transform3D;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.loader3d.resources.ResourceStaticMesh;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Render the mesh of the entity as lines through gale's render API ({@link WireframeRenderer}: a pipeline in
 * {@code PolygonMode.LINE}, pilot 4 of R4), into the pass of the view ({@link RenderContext#getViewPass()}): an overlay
 * over the fill of the same mesh (its own program, a depth bias toward the eye), or the mesh as lines alone. The renderer
 * is shared by every component that draws the same way (one program, one pipeline for all the chunks of a terrain).
 * Nothing leaks to the draws of the facade that follow: the pipeline is the API's, and gale's tracker gives the facade
 * its state back at its next draw.
 */
public class ComponentRenderMeshWireframe extends ComponentRender {
	private static final Logger LOGGER = LoggerFactory.getLogger(ComponentRenderMeshWireframe.class);
	/** Warned about a wireframe drawn by a view that opened no pass of the render API (once per run). */
	private static volatile boolean warnedNoView;
	private final WireframeRenderer renderer;
	private ComponentMesh mesh = null;
	private PositionningInterface position = null;

	/**
	 * A wireframe drawn by a shared renderer.
	 * @param renderer how the lines are drawn (program, overlay or alone)
	 */
	public ComponentRenderMeshWireframe(final WireframeRenderer renderer) {
		this.renderer = Objects.requireNonNull(renderer, "renderer");
	}

	/**
	 * An overlay with a renderer of its own: one program per component, never given back. Kept for the callers of the
	 * facade's version until they share a {@link WireframeRenderer}.
	 * @param vertexShader the vertex stage of the overlay
	 * @param fragmentShader the fragment stage of the overlay
	 * @deprecated share a renderer: {@link #ComponentRenderMeshWireframe(WireframeRenderer)}
	 */
	@Deprecated(forRemoval = true)
	public ComponentRenderMeshWireframe(final Uri vertexShader, final Uri fragmentShader) {
		this(new WireframeRenderer(vertexShader, fragmentShader, true));
	}

	@Override
	public void addFriendComponent(final Component component) {
		if (component instanceof final ComponentMesh refTyped) {
			this.mesh = refTyped;
		}
		if (component instanceof final PositionningInterface refTyped) {
			this.position = refTyped;
		}
	}

	@Override
	public void removeFriendComponent(final Component component) {
		// nothing to do.
	}

	@Override
	public void render(final RenderContext context) {
		if (this.mesh == null || this.position == null) {
			return;
		}
		final ResourceStaticMesh staticMesh = this.mesh.getMesh();
		if (staticMesh == null) {
			return;
		}
		final ViewPass view = context.getViewPass();
		if (view == null) {
			if (!ComponentRenderMeshWireframe.warnedNoView) {
				ComponentRenderMeshWireframe.warnedNoView = true;
				LOGGER.warn("A wireframe is drawn by a view without a pass of the render API (Environement.render without a ViewPass): not drawn");
			}
			return;
		}
		final Transform3D transform = this.position.getTransform();
		final EngineLight engineLight = context.getEngineLight();
		final Light[] lights = engineLight != null ? engineLight.getNearest(transform.getPosition()) : null;
		// the matrices of the view are the facade's (the projection set by the widget, the camera by Environement.render)
		this.renderer.draw(view, staticMesh.getVertexArray(), staticMesh.getMode(), OpenGL.getMatrix(), OpenGL.getCameraMatrix(),
				transform.getOpenGLMatrix(), lights);
	}
}
