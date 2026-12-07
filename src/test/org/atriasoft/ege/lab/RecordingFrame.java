package org.atriasoft.ege.lab;

import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.render.CommandEncoder;
import org.atriasoft.gale.render.Filter;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.IndexType;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.ReadbackTicket;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.TransientSlice;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.WindowTarget;

/**
 * A frame that does what the frame it wraps does and writes down what its passes were told: the null device counts draws but
 * keeps no log. A pass writes {@code pass}, {@code pipeline N} (the index of the state of the pipeline in the list given to {@link #name}),
 * {@code push N} (the first int of the push constants when they are sent), {@code draw N} (the vertices) and {@code end}.
 */
final class RecordingFrame implements Frame {
	private final Frame frame;
	private final List<String> log = new ArrayList<>();
	private final List<PipelineState> known = new ArrayList<>();
	private int pushOffset;

	/**
	 * @param frame the frame to wrap
	 */
	RecordingFrame(final Frame frame) {
		this.frame = frame;
	}

	/**
	 * Name the pipelines by the order of their states, and the place of the int the push constants are read at.
	 * @param states the states of the pipelines, in the order their index is written
	 * @param offsetOfPushedInt byte offset in the push constants of the int that is written at each push
	 */
	void name(final List<PipelineState> states, final int offsetOfPushedInt) {
		this.known.clear();
		this.known.addAll(states);
		this.pushOffset = offsetOfPushedInt;
	}

	/**
	 * What was recorded since the last call.
	 * @return the lines, in order
	 */
	List<String> drain() {
		final List<String> copy = new ArrayList<>(this.log);
		this.log.clear();
		return copy;
	}

	@Override
	public long index() {
		return this.frame.index();
	}

	@Override
	public WindowTarget window() {
		return this.frame.window();
	}

	@Override
	public CommandEncoder encoder() {
		final CommandEncoder real = this.frame.encoder();
		return new CommandEncoder() {
			@Override
			public RenderPassEncoder openPass() {
				return real.openPass();
			}

			@Override
			public RenderPassEncoder beginPass(final RenderPassDesc desc) {
				RecordingFrame.this.log.add("pass");
				return new RecordingPass(real.beginPass(desc));
			}

			@Override
			public void copyBuffer(final GpuBuffer source, final long sourceOffset, final GpuBuffer target, final long targetOffset,
					final long size) {
				real.copyBuffer(source, sourceOffset, target, targetOffset, size);
			}

			@Override
			public void copyTexture(final TextureView source, final PixelRect rect, final TextureView target, final int x, final int y) {
				real.copyTexture(source, rect, target, x, y);
			}

			@Override
			public void blit(final TextureView source, final PixelRect sourceRect, final TextureView target, final PixelRect targetRect,
					final Filter filter) {
				real.blit(source, sourceRect, target, targetRect, filter);
			}

			@Override
			public void generateMipmaps(final GpuTexture texture) {
				real.generateMipmaps(texture);
			}

			@Override
			public ReadbackTicket readback(final TextureView source, final PixelRect rect) {
				return real.readback(source, rect);
			}

			@Override
			public void pushDebugGroup(final String label) {
				real.pushDebugGroup(label);
			}

			@Override
			public void popDebugGroup() {
				real.popDebugGroup();
			}
		};
	}

	@Override
	public TransientSlice transientVertices(final long bytes) {
		return this.frame.transientVertices(bytes);
	}

	@Override
	public TransientSlice transientIndices(final long bytes) {
		return this.frame.transientIndices(bytes);
	}

	@Override
	public TransientSlice transientUniforms(final long bytes) {
		return this.frame.transientUniforms(bytes);
	}

	@Override
	public void captureWindow(final Consumer<PixelData> consumer) {
		this.frame.captureWindow(consumer);
	}

	@Override
	public void close() {
		this.frame.close();
	}

	/** A pass that writes what it is told, then tells the pass it wraps. */
	private final class RecordingPass implements RenderPassEncoder {
		private final RenderPassEncoder pass;

		RecordingPass(final RenderPassEncoder pass) {
			this.pass = pass;
		}

		@Override
		public void setPipeline(final Pipeline pipeline) {
			RecordingFrame.this.log.add("pipeline " + RecordingFrame.this.known.indexOf(pipeline.state()));
			this.pass.setPipeline(pipeline);
		}

		@Override
		public void setVertexBuffer(final int binding, final GpuBuffer buffer, final long offset) {
			this.pass.setVertexBuffer(binding, buffer, offset);
		}

		@Override
		public void setVertexBuffer(final int binding, final TransientSlice slice) {
			this.pass.setVertexBuffer(binding, slice);
		}

		@Override
		public void setIndexBuffer(final GpuBuffer buffer, final long offset, final IndexType type) {
			this.pass.setIndexBuffer(buffer, offset, type);
		}

		@Override
		public void setIndexBuffer(final TransientSlice slice, final IndexType type) {
			this.pass.setIndexBuffer(slice, type);
		}

		@Override
		public void bindSet(final int set, final ResourceSet resources) {
			this.pass.bindSet(set, resources);
		}

		@Override
		public void bindSet(final int set, final ResourceSet resources, final UniformData ringBlock) {
			this.pass.bindSet(set, resources, ringBlock);
		}

		@Override
		public void setDrawUniforms(final UniformData block) {
			this.pass.setDrawUniforms(block);
		}

		@Override
		public void pushConstants(final UniformData values) {
			RecordingFrame.this.log
					.add("push " + values.data().get(ValueLayout.JAVA_INT_UNALIGNED, RecordingFrame.this.pushOffset));
			this.pass.pushConstants(values);
		}

		@Override
		public void setViewport(final PixelRect rect) {
			this.pass.setViewport(rect);
		}

		@Override
		public void setScissor(final PixelRect rect) {
			this.pass.setScissor(rect);
		}

		@Override
		public void setBlendConstant(final float r, final float g, final float b, final float a) {
			this.pass.setBlendConstant(r, g, b, a);
		}

		@Override
		public void clearColor(final PixelRect rect, final int attachment, final Color color) {
			this.pass.clearColor(rect, attachment, color);
		}

		@Override
		public void clearDepth(final PixelRect rect, final float depth) {
			this.pass.clearDepth(rect, depth);
		}

		@Override
		public void draw(final int vertexCount, final int firstVertex) {
			RecordingFrame.this.log.add("draw " + vertexCount);
			this.pass.draw(vertexCount, firstVertex);
		}

		@Override
		public void drawIndexed(final int indexCount, final int firstIndex, final int baseVertex) {
			RecordingFrame.this.log.add("drawIndexed " + indexCount);
			this.pass.drawIndexed(indexCount, firstIndex, baseVertex);
		}

		@Override
		public void close() {
			RecordingFrame.this.log.add("end");
			this.pass.close();
		}
	}
}
