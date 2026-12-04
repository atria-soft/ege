package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.ege.camera.Camera;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderTarget;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.Test;

/**
 * The frame graph of an ege scene on the null device: the order of the phases and of the steps, what a graph refuses when it is
 * built (a read before its write, a view that reads itself), the sizes of the targets, the generation that changes with them, the
 * views that go absent, and the targets given back through {@code destroyLater}.
 */
class ScenePassesTest {
	private static SceneView view(final String name, final int width, final int height) {
		return new SceneView(name, new Camera(), null, new PixelRect(0, 0, width, height));
	}

	private static TargetSpec silhouette(final String name) {
		return new TargetSpec(name, TextureFormat.R8, TargetSize.ofView(), 1, StoreOp.DONT_CARE);
	}

	private static TargetSpec shadowMap(final String name, final int resolution) {
		return new TargetSpec(name, TextureFormat.DEPTH24, TargetSize.fixed(resolution, resolution), 1, StoreOp.STORE);
	}

	private static ScenePass writer(final String name, final Phase phase, final TargetSpec... specs) {
		return ScenePasses.pass(name, phase, Step.OPAQUE, List.of(), List.of(specs), view -> true, context -> {
		});
	}

	private static ScenePass reader(final String name, final Phase phase, final String... reads) {
		return ScenePasses.pass(name, phase, Step.OPAQUE, List.of(reads), List.of(), view -> true, context -> {
		});
	}

	@Test
	void thePhasesRunAheadThenTheViewStepsInTheirOrderThenAfter() {
		final List<String> log = new ArrayList<>();
		final ScenePasses.Builder builder = new ScenePasses.Builder();
		// declared out of order on purpose: the steps decide, the declaration order only inside a step
		builder.view("caller", Step.CALLER, context -> log.add("caller"));
		builder.after("fog", context -> log.add("fog"));
		builder.view("overlay", Step.OVERLAY, context -> log.add("overlay"));
		builder.ahead("shadow", context -> log.add("shadow"));
		builder.view("opaque1", Step.OPAQUE, context -> log.add("opaque1"));
		builder.view("sky", Step.BACKGROUND, context -> log.add("sky"));
		builder.view("opaque2", Step.OPAQUE, context -> log.add("opaque2"));
		builder.view("blend", Step.TRANSPARENT, context -> log.add("blend"));
		final ScenePasses passes = builder.build();
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			final SceneView view = ScenePassesTest.view("main", 320, 200);
			passes.renderAhead(device, frame, view, 20);
			assertEquals(List.of("shadow"), log, "ahead of the view: nothing of the view yet");
			try (ViewPass pass = ViewPass.open(device, frame, view.viewport())) {
				passes.renderView(device, frame, view, pass, 20);
				assertEquals(List.of("shadow", "sky", "opaque1", "opaque2", "blend", "overlay", "caller"), log,
						"renderView stops at the steps: the owner of the view still draws, then calls renderAfter");
				log.add("the owner's own draws");
				passes.renderAfter(device, frame, view, pass, 20);
			}
		}
		assertEquals(List.of("shadow", "sky", "opaque1", "opaque2", "blend", "overlay", "caller", "the owner's own draws", "fog"), log);
	}

	@Test
	void anAheadStepThatFailsDoesNotStopTheOthers() {
		final List<String> log = new ArrayList<>();
		final ScenePasses passes = new ScenePasses.Builder().ahead("first", context -> log.add("first"))
				.ahead("broken", context -> {
					throw new IllegalStateException("broken on purpose");
				}).ahead("last", context -> log.add("last")).build();
		final NullDevice device = new NullDevice();
		final SceneView view = ScenePassesTest.view("main", 64, 64);
		for (int i = 0; i < 2; i++) {
			try (Frame frame = device.beginFrame()) {
				passes.renderAhead(device, frame, view, 0);
				passes.renderView(device, frame, view, null, 0);
			}
		}
		assertEquals(List.of("first", "last", "first", "last"), log);
	}

	@Test
	void renderAheadAndRenderViewPairPerView() {
		final ScenePasses passes = new ScenePasses.Builder().ahead("shadow", context -> {
		}).build();
		final NullDevice device = new NullDevice();
		final SceneView main = ScenePassesTest.view("main", 320, 200);
		final SceneView inset = ScenePassesTest.view("inset", 100, 100);
		try (Frame frame = device.beginFrame()) {
			passes.renderAhead(device, frame, main, 0);
			passes.renderAhead(device, frame, main, 0);
			final IllegalStateException refused = assertThrows(IllegalStateException.class, () -> passes.renderAhead(device, frame, inset, 0));
			assertTrue(refused.getMessage().contains("main") && refused.getMessage().contains("inset"), refused.getMessage());
			// a view drawn without renderAhead (its maps are drawn in its view) takes no part
			passes.renderView(device, frame, inset, null, 0);
			assertThrows(IllegalStateException.class, () -> passes.renderAhead(device, frame, inset, 0));
			passes.renderView(device, frame, main, null, 0);
			passes.renderAhead(device, frame, inset, 0);
			passes.renderView(device, frame, inset, null, 0);
			// the next frame never meets a renderAhead the frame before did not pair
			passes.renderAhead(device, frame, main, 0);
		}
		try (Frame frame = device.beginFrame()) {
			passes.renderAhead(device, frame, inset, 0);
			passes.renderView(device, frame, inset, null, 0);
		}
	}

	@Test
	void aPassGetsTheFrameTheViewAndTheDelta() {
		final List<PassContext> seen = new ArrayList<>();
		final ScenePasses passes = new ScenePasses.Builder().ahead("a", seen::add).view("v", Step.OPAQUE, seen::add).build();
		final NullDevice device = new NullDevice();
		final SceneView view = ScenePassesTest.view("main", 64, 64);
		try (Frame frame = device.beginFrame(); ViewPass pass = ViewPass.open(device, frame, view.viewport())) {
			passes.renderAhead(device, frame, view, 7);
			passes.renderView(device, frame, view, pass, 9);
			assertEquals(2, seen.size());
			assertNull(seen.get(0).viewPass(), "ahead of the view there is no pass of the view");
			assertEquals(7, seen.get(0).deltaMilli());
			assertSame(pass, seen.get(1).viewPass());
			assertEquals(9, seen.get(1).deltaMilli());
			assertSame(view.camera(), seen.get(1).camera());
			assertSame(frame, seen.get(1).frame());
		}
	}

	@Test
	void outsideAFrameTheLegacyStepsStillRunAndNoTargetIsMade() {
		final List<String> log = new ArrayList<>();
		final ScenePasses passes = new ScenePasses.Builder()
				.add(ScenePasses.pass("shadow", Phase.AHEAD, Step.OPAQUE, List.of(), List.of(ScenePassesTest.silhouette("s")), view -> true,
						context -> log.add("ahead")))
				.view("legacy", Step.OPAQUE, context -> log.add("view")).build();
		final SceneView view = ScenePassesTest.view("main", 64, 64);
		passes.renderAhead(null, null, view, 0);
		passes.renderView(null, null, view, null, 0);
		assertEquals(List.of("ahead", "view"), log, "a legacy engine does what it did, the render API draws nothing there");
		assertEquals(0, passes.pool().size());
	}

	@Test
	void aPassThatIsNotWantedIsSkippedAndSizesNothing() {
		final List<String> log = new ArrayList<>();
		final ScenePasses passes = new ScenePasses.Builder()
				.add(ScenePasses.pass("silhouette", Phase.AHEAD, Step.OPAQUE, List.of(), List.of(ScenePassesTest.silhouette("s")), view -> false,
						context -> log.add("silhouette")))
				.add(ScenePasses.pass("effect", Phase.VIEW, Step.OVERLAY, List.of(), List.of(), view -> false, context -> log.add("effect"))).build();
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			// the objects of the frame itself (the window) are there already
			final int before = device.liveObjectCount();
			final SceneView view = ScenePassesTest.view("main", 64, 64);
			passes.renderAhead(device, frame, view, 0);
			passes.renderView(device, frame, view, null, 0);
			assertEquals(before, device.liveObjectCount());
		}
		assertTrue(log.isEmpty());
		assertEquals(0, passes.pool().size(), "no effect, no silhouette target");
	}

	@Test
	void aReadBeforeItsWriteIsRefused() {
		// nothing wrote it
		assertThrows(IllegalArgumentException.class,
				() -> new ScenePasses.Builder().add(ScenePassesTest.reader("fx", Phase.VIEW, "silhouette.0")).build());
		// written, but declared after
		assertThrows(IllegalArgumentException.class, () -> new ScenePasses.Builder().add(ScenePassesTest.reader("fx", Phase.VIEW, "silhouette.0"))
				.add(ScenePassesTest.writer("silhouette.0", Phase.AHEAD, ScenePassesTest.silhouette("silhouette.0"))).build());
		// written by a later phase
		assertThrows(IllegalArgumentException.class, () -> new ScenePasses.Builder()
				.add(ScenePassesTest.writer("late", Phase.AFTER, ScenePassesTest.silhouette("late"))).add(ScenePassesTest.reader("early", Phase.AHEAD, "late")).build());
		// in the same phase, but not AHEAD
		assertThrows(IllegalArgumentException.class, () -> new ScenePasses.Builder()
				.add(ScenePassesTest.writer("w", Phase.AFTER, ScenePassesTest.silhouette("t"))).add(ScenePassesTest.reader("r", Phase.AFTER, "t")).build());
		// the same, in the right order and the right phases: fine
		assertNotNull(new ScenePasses.Builder().add(ScenePassesTest.writer("silhouette.0", Phase.AHEAD, ScenePassesTest.silhouette("silhouette.0")))
				.add(ScenePassesTest.reader("fx", Phase.VIEW, "silhouette.0")).build());
		// an AHEAD pass may read what an earlier AHEAD pass wrote (the maps of a view, then what samples them)
		assertNotNull(new ScenePasses.Builder().add(ScenePassesTest.writer("shadow", Phase.AHEAD, ScenePassesTest.shadowMap("map", 256)))
				.add(ScenePassesTest.reader("blur", Phase.AHEAD, "map")).build());
	}

	@Test
	void aViewNeverReadsItselfAndOnlyAfterReadsTheFinishedView() {
		assertThrows(IllegalArgumentException.class, () -> new ScenePasses.Builder().add(ScenePassesTest.reader("v", Phase.VIEW, ScenePasses.VIEW_COLOR)).build());
		assertThrows(IllegalArgumentException.class, () -> new ScenePasses.Builder().add(ScenePassesTest.reader("a", Phase.AHEAD, ScenePasses.VIEW_COLOR)).build());
		assertNotNull(new ScenePasses.Builder().add(ScenePassesTest.reader("fog", Phase.AFTER, ScenePasses.VIEW_COLOR)).build());
		// a step of the view draws into the view: no named target of its own
		assertThrows(IllegalArgumentException.class,
				() -> new ScenePasses.Builder().add(ScenePassesTest.writer("v", Phase.VIEW, ScenePassesTest.silhouette("t"))).build());
	}

	@Test
	void aNameIsDeclaredOnceAndAnyTargetIsWrittenOnce() {
		assertThrows(IllegalArgumentException.class, () -> new ScenePasses.Builder().ahead("p", context -> {
		}).ahead("p", context -> {
		}).build());
		assertThrows(IllegalArgumentException.class,
				() -> new ScenePasses.Builder().add(ScenePassesTest.writer("a", Phase.AHEAD, ScenePassesTest.silhouette("t")))
						.add(ScenePassesTest.writer("b", Phase.AHEAD, ScenePassesTest.silhouette("t"))).build());
	}

	@Test
	void aTargetOfTheSizeOfTheViewFollowsItAndItsGenerationSaysSo() {
		final ScenePasses passes = new ScenePasses.Builder().add(ScenePassesTest.writer("silhouette.0", Phase.AHEAD, ScenePassesTest.silhouette("silhouette.0")))
				.build();
		final NullDevice device = new NullDevice();
		final SceneView small = ScenePassesTest.view("main", 320, 200);
		final SceneView large = ScenePassesTest.view("main", 640, 360);
		try (Frame frame = device.beginFrame()) {
			passes.renderAhead(device, frame, small, 0);
		}
		final RenderTarget first = passes.target("silhouette.0", small);
		assertNotNull(first);
		assertEquals(320, first.width());
		assertEquals(200, first.height());
		assertNotNull(first.depth(), "with the best depth the device has");
		assertEquals(TextureFormat.R8, first.color(0).desc().format());
		final long generation = passes.generation("silhouette.0", small);
		assertNotEquals(0, generation);
		try (Frame frame = device.beginFrame()) {
			passes.renderAhead(device, frame, small, 0);
		}
		assertSame(first, passes.target("silhouette.0", small));
		assertEquals(generation, passes.generation("silhouette.0", small), "the same size: nothing made again");
		final int live = device.liveObjectCount();
		try (Frame frame = device.beginFrame()) {
			passes.renderAhead(device, frame, large, 0);
			assertEquals(640, passes.target("silhouette.0", large).width());
			assertNotEquals(generation, passes.generation("silhouette.0", large), "resized: the sets that sample it are made again");
			assertEquals(2, device.pendingDestroyCount(), "the old colour and depth go through destroyLater: a frame in flight may sample them");
		}
		assertTrue(device.liveObjectCount() >= live);
	}

	@Test
	void aViewOfNoPixelIsIgnored() {
		final ScenePasses passes = new ScenePasses.Builder().add(ScenePassesTest.writer("s", Phase.AHEAD, ScenePassesTest.silhouette("s"))).build();
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			final SceneView empty = ScenePassesTest.view("empty", 0, 0);
			passes.renderAhead(device, frame, empty, 0);
			passes.renderView(device, frame, empty, null, 0);
			passes.renderAhead(device, frame, new SceneView("legacy", new Camera(), null, null), 0);
		}
		assertNull(passes.target("s", ScenePassesTest.view("empty", 0, 0)), "nothing made for a size of nothing");
		final SceneView view = ScenePassesTest.view("main", 128, 64);
		try (Frame frame = device.beginFrame()) {
			passes.renderAhead(device, frame, view, 0);
		}
		final long generation = passes.generation("s", view);
		try (Frame frame = device.beginFrame()) {
			passes.renderAhead(device, frame, ScenePassesTest.view("main", 0, 0), 0);
		}
		assertEquals(128, passes.target("s", view).width(), "a size of nothing leaves the target as it is");
		assertEquals(generation, passes.generation("s", view));
	}

	@Test
	void aFixedTargetIsTheSameForEveryViewAndDepthOnlyForADepthFormat() {
		final ScenePasses passes = new ScenePasses.Builder().add(ScenePassesTest.writer("shadow.0.0", Phase.AHEAD, ScenePassesTest.shadowMap("shadowMap.0.0", 512)))
				.build();
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			final SceneView main = ScenePassesTest.view("main", 320, 200);
			final SceneView inset = ScenePassesTest.view("inset", 100, 100);
			passes.renderAhead(device, frame, main, 0);
			passes.renderView(device, frame, main, null, 0);
			passes.renderAhead(device, frame, inset, 0);
			passes.renderView(device, frame, inset, null, 0);
		}
		final RenderTarget map = passes.target("shadowMap.0.0", ScenePassesTest.view("main", 1, 1));
		assertSame(map, passes.target("shadowMap.0.0", ScenePassesTest.view("inset", 1, 1)));
		assertEquals(512, map.width());
		assertEquals(512, map.height());
		assertNotNull(map.depth());
		assertEquals(TextureFormat.DEPTH24, map.depth().desc().format());
		assertEquals(1, passes.pool().size());
		assertThrows(IndexOutOfBoundsException.class, () -> map.color(0), "depth only: no colour texture");
	}

	@Test
	void eachViewHasItsOwnTargetsAndAnAbsentViewGivesThemBack() {
		final ScenePasses passes = new ScenePasses.Builder().add(ScenePassesTest.writer("s", Phase.AHEAD, ScenePassesTest.silhouette("s"))).build();
		final NullDevice device = new NullDevice();
		final SceneView main = ScenePassesTest.view("main", 320, 200);
		final SceneView inset = ScenePassesTest.view("inset", 100, 60);
		try (Frame frame = device.beginFrame()) {
			passes.renderAhead(device, frame, main, 0);
			passes.renderView(device, frame, main, null, 0);
			passes.renderAhead(device, frame, inset, 0);
			passes.renderView(device, frame, inset, null, 0);
		}
		assertEquals(2, passes.pool().size());
		assertEquals(100, passes.target("s", inset).width());
		assertEquals(320, passes.target("s", main).width());
		// the inset is not drawn any more: after a while its targets go, the main view keeps its own
		for (int i = 0; i < TargetPool.ABSENT_FRAMES + 2; i++) {
			try (Frame frame = device.beginFrame()) {
				passes.renderAhead(device, frame, main, 0);
			}
		}
		assertEquals(1, passes.pool().size());
		assertNull(passes.target("s", inset));
		assertNotNull(passes.target("s", main));
	}

	@Test
	void aViewKeepsItsTargetsThroughSixteenAbsentFramesAndGivesThemBackAtTheNext() {
		final ScenePasses passes = new ScenePasses.Builder().add(ScenePassesTest.writer("s", Phase.AHEAD, ScenePassesTest.silhouette("s"))).build();
		final NullDevice device = new NullDevice();
		final SceneView main = ScenePassesTest.view("main", 320, 200);
		final SceneView inset = ScenePassesTest.view("inset", 100, 60);
		try (Frame frame = device.beginFrame()) {
			passes.renderAhead(device, frame, inset, 0);
			passes.renderView(device, frame, inset, null, 0);
		}
		// absent for 16 frames (ABSENT_FRAMES): still there
		for (int i = 0; i < TargetPool.ABSENT_FRAMES; i++) {
			try (Frame frame = device.beginFrame()) {
				passes.renderAhead(device, frame, main, 0);
				passes.renderView(device, frame, main, null, 0);
			}
		}
		assertNotNull(passes.target("s", inset), "16 absent frames: kept");
		try (Frame frame = device.beginFrame()) {
			passes.renderAhead(device, frame, main, 0);
			passes.renderView(device, frame, main, null, 0);
		}
		assertNull(passes.target("s", inset), "the next frame gives it back");
	}

	@Test
	void aFixedTargetNamedLikeAnOfViewKeyIsNotTheTargetOfThatView() {
		final ScenePasses passes = new ScenePasses.Builder().add(ScenePassesTest.writer("fixed", Phase.AHEAD, ScenePassesTest.shadowMap("a@v", 64)))
				.add(ScenePassesTest.writer("ofView", Phase.AHEAD, ScenePassesTest.silhouette("a"))).build();
		final NullDevice device = new NullDevice();
		final SceneView view = ScenePassesTest.view("v", 320, 200);
		try (Frame frame = device.beginFrame()) {
			passes.renderAhead(device, frame, view, 0);
		}
		assertEquals(2, passes.pool().size(), "two targets: the fixed a@v and the target a of the view v");
		assertEquals(64, passes.target("a@v", view).width());
		assertEquals(320, passes.target("a", view).width());
		assertNotSame(passes.target("a@v", view), passes.target("a", view));
	}

	@Test
	void anotherDeviceMakesTheTargetsAgain() {
		final ScenePasses passes = new ScenePasses.Builder().add(ScenePassesTest.writer("s", Phase.AHEAD, ScenePassesTest.silhouette("s"))).build();
		final SceneView view = ScenePassesTest.view("main", 64, 64);
		final NullDevice first = new NullDevice();
		try (Frame frame = first.beginFrame()) {
			passes.renderAhead(first, frame, view, 0);
		}
		final RenderTarget before = passes.target("s", view);
		final long generation = passes.generation("s", view);
		final NullDevice second = new NullDevice();
		try (Frame frame = second.beginFrame()) {
			final int baseline = second.liveObjectCount();
			passes.renderAhead(second, frame, view, 0);
			assertEquals(baseline + 2, second.liveObjectCount(), "on the new device: a colour and a depth");
		}
		assertNotEquals(before, passes.target("s", view));
		assertNotEquals(generation, passes.generation("s", view));
	}

	@Test
	void releaseGivesEveryTargetBackThroughDestroyLater() {
		final ScenePasses passes = new ScenePasses.Builder().add(ScenePassesTest.writer("s", Phase.AHEAD, ScenePassesTest.silhouette("s")))
				.add(ScenePassesTest.writer("m", Phase.AHEAD, ScenePassesTest.shadowMap("m", 64))).build();
		final NullDevice device = new NullDevice();
		final SceneView view = ScenePassesTest.view("main", 64, 64);
		try (Frame frame = device.beginFrame()) {
			passes.renderAhead(device, frame, view, 0);
			assertEquals(0, device.pendingDestroyCount());
			passes.release();
			assertEquals(3, device.pendingDestroyCount(), "the colour and the depth of the silhouette, the depth of the map");
		}
		assertNull(passes.target("s", view));
		assertEquals(0, passes.pool().size());
		// the graph can be used again
		try (Frame frame = device.beginFrame()) {
			passes.renderAhead(device, frame, view, 0);
		}
		assertNotNull(passes.target("s", view));
	}

	@Test
	void dropGivesBackTheTargetOfANameAndOnlyIt() {
		final TargetPool pool = new TargetPool();
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			pool.ensure(device, frame.index(), ScenePassesTest.shadowMap("shadowMap.0.0", 64), null, 0, 0);
			pool.ensure(device, frame.index(), ScenePassesTest.shadowMap("shadowMap.0.1", 64), null, 0, 0);
			final RenderTarget first = pool.target("shadowMap.0.0", null);
			final GpuTexture firstDepth = first.depth();
			assertNotNull(pool.target("shadowMap.0.1", null));
			pool.drop("shadowMap.0.0");
			assertEquals(1, pool.size());
			assertNull(pool.target("shadowMap.0.0", null));
			assertNotNull(pool.target("shadowMap.0.1", null), "the other map stays");
			assertTrue(firstDepth.isDestroyed(), "given back to the device");
			pool.drop("never made");
			assertEquals(1, pool.size());
		}
	}

	@Test
	void aSizeTheDeviceRefusesLeavesNoTargetAndGivesBackWhatWasThere() {
		final TargetPool pool = new TargetPool();
		final NullDevice device = new NullDevice();
		final TargetSpec fine = ScenePassesTest.shadowMap("m", 64);
		final int tooBig = device.capabilities().maxTextureSize() * 2;
		try (Frame frame = device.beginFrame()) {
			pool.ensure(device, frame.index(), fine, null, 0, 0);
			final RenderTarget made = pool.target("m", null);
			assertNotNull(made);
			final GpuTexture madeDepth = made.depth();
			pool.ensure(device, frame.index(), ScenePassesTest.shadowMap("m", tooBig), null, 0, 0);
			assertNull(pool.target("m", null), "no target for a size the device refuses");
			assertEquals(0, pool.generation("m", null));
			assertEquals(0, pool.size());
			assertTrue(madeDepth.isDestroyed(), "what was there is given back");
			// the same refusal again, then a size the device makes: the target is back
			pool.ensure(device, frame.index(), ScenePassesTest.shadowMap("m", tooBig), null, 0, 0);
			assertNull(pool.target("m", null));
			pool.ensure(device, frame.index(), fine, null, 0, 0);
			assertNotNull(pool.target("m", null));
		}
	}
}
