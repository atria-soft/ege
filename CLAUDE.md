# ege - Ewol Game Engine

Game engine built on top of ewol/gale. Provides entity-component system, cameras, physics integration, post-process effects, and 3D rendering pipeline.

## Resource URI Pattern

```java
new Uri("DATA", "path/to/resource.ext", "ege")  // 3rd param = library name
```

Without the library name, the URI resolver only searches the application classpath, not the ege library resources.

## Cascaded Shadow Maps (CSM)

The engine implements cascaded shadow mapping for directional lights (celestial bodies like the sun).

### Architecture

| Component | Role |
|-----------|------|
| `EngineShadow` | Orchestrates depth passes, manages cascades, renders debug thumbnails; `release()` gives the shadow maps back (no shadow afterwards) |
| `ShadowConfig` | Cascade count (1-4), resolution, shadow distance, PCF kernel size, split lambda |
| `ShadowCascade` | One cascade: computes light-space matrix from camera frustum slice |
| `ShadowMapResources` | GPU resources of one cascade: a depth-only `RenderTarget` of gale's render API (DEPTH24, sampled), its depth-only pass, the depth program; the OpenGL name the receivers bind carries the `SamplerDesc.SHADOW` parameters (hardware comparison) |
| `ShadowRender` | Binds shadow maps + light-space matrices to shader uniforms during main pass |

### Rendering pipeline

1. **Depth pass** (`EngineShadow.render()`): for each celestial body × cascade, a depth-only pass of gale's render API (`RenderPassDesc`: no colour, depth `CLEAR 1.0` / `STORE`, in the frame being drawn: outside a frame there is no shadow) on the cascade's texture; the casters (entity meshes, `ShadowCaster`s) still draw through the facade inside it, with the facade's depth test, polygon offset and `depthPass.vert/frag` (pilot 1 of R4, `gale/doc/RENDER_API.md` §8: the bias moves into a `PipelineState` and the light-space matrices to [0, 1] with the casters). A view drawn in a pass of the render API draws its maps first: `Environement.renderShadowMaps(cameraName)` (`EngineShadow.renderAhead`) before opening the view, then `env.render` of the same camera draws none (once: the next render draws again; another camera, an inset view, draws its own); dementia's scene and lab do
2. **Main pass**: `ShadowRender.bindForRendering()` sends shadow maps (texture units 2+) and matrices to the fragment shader
3. **Fragment shader**: selects cascade by distance, samples `sampler2DShadow` with PCF, blends between adjacent cascades

### Key files

- Depth shaders: `src/resources/resources/ege/data/shadow/depthPass.vert`, `depthPass.frag`
- Debug visualization: `src/resources/resources/ege/data/shadow/debugDepth.frag`
- Built-in lit shaders: `src/main/shaders/static.vert/frag`, `terrain.vert/frag`
- Sample shaders: `samples/src/resources/resources/shadowTest/data/shadowMaterial.vert/frag`, `basicPalette.vert/frag`
- Tests: `src/test/org/atriasoft/ege/shadow/TestShadowCascadeMatrix.java`, `engines/TestEngineShadowPass.java` (the passes on the null device of a headless gale)

### Shared GLSL (`#include`)

gale's shader loader has no include: gale's `render.shader.ShaderIncludes` (moved from ege in lot R2.2) expands the `#include` lines between `#line` directives, in memory, never on disk, and ege's `shader/ShaderAssembler` is a thin layer over it whose default library is `ege`: `#include "shadow/csm.glsl"` is a file of ege's DATA, `#include "gale:view_scene.glsl"` names its library. Through `ShaderAssembler`: `assemble(Uri)` gives the text (cached per Uri, `invalidate()`), `shader(Uri, type)` a gale `ShaderText` (re-assembled at each reload: live edits show up), `program(vertex, fragment)` the `ResourceProgram` (`ResourceProgram.create(ShaderText, ShaderText)` of gale). `ComponentRenderMeshPalette`, `ComponentRenderTexturedMaterialsStaticMesh` and `LabRenderer` use `program`, which throws an exception naming the shader Uri when assembly fails; an application loading a program itself calls it too. `csm.glsl` holds the CSM constants, uniforms, `computeBias` and `selectCascade(depth, blend)`; each shader keeps its own projection and sampling. Tested headless (`ShaderAssemblerTest`, glslangValidator when installed). eMapRender's `terrain.frag` is on it; dementia's copies are not yet. A library never exits the JVM: failures throw (`IllegalStateException` / `UncheckedIOException`).

### Shadow-receiving render components

Any `ComponentRender` that wants shadows must:
1. Lazy-init a `ShadowRender` when `context.getEngineShadow() != null`
2. Call `renderShadow.bindForRendering()` / `unBindForRendering()` around draw calls
3. Have vertex/fragment shaders with CSM uniforms (`in_shadowMap[]`, `in_lightSpaceMatrix[]`, `in_cascadeSplits[]`, etc.)

Currently supported: `ComponentRenderTexturedMaterialsStaticMesh`, `ComponentRenderMeshPalette`.

## Lab kit (`org.atriasoft.ege.lab`)

A small kit to write a standalone lab window for a library (eFlora's trees: `eFlora/lab`; eArchi's buildings:
`eArchi/lab`). Nothing in it knows about trees or buildings. Overview and example: `package-info.java`.

| Class | Role |
|-------|------|
| `Lab` | What a lab implements: `title()`, `start(view)` (declare controls, watch files, first build), `update(view, seconds)` (each frame: take results, `setContent`, `setInfo`), `close()` |
| `LabApplication.run(args, factory)` | Starts Gale/Ewol/Ege and opens the window (`LabWindow`: 3D view left, control panel right: the groups of the lab scroll, the View group and Quit stay in a footer under them, always in sight). `run(args, appClass, resources, factory)`: `DATA:` then names the lab's own files (the kit's are found by their library `ege`) |
| `LabSplit` / `LabSplitter` / `LabPanelSize` / `LabSettings` | The splitter between the view and the panel: a bar of 8 px with a grip (gale cannot change the pointer's shape: lit when hovered, brighter when dragged), dragged with the left button once the pointer went 3 px (a click or a shaky double click changes nothing; the drag is its own to the release: never the camera nor a widget; leave/enter grabbed), a double click puts the default back. `LabSplit` also gives the focus back to the view on any press in the window before the widget pressed takes it (a text field left open closes on a click on a title, a heading, the bar...). Width (`LabPanelSize`): 330 px by default, 240 at least, 60 % of the window at most (and the view kept at 320); kept in pixels when the window changes size (clamped, the width chosen given back when it grows again). While dragged, the view, the bar and the panel are placed again at most once a frame without measuring the widgets again (`onChangeSize` of the panel only). Remembered per lab (`LabSettings`: `~/.config/atriasoft/lab/<class of the lab>.properties`, `panel.width`; written whole beside it then moved, at the end of a drag that changed it and on the double click; failures ignored) |
| `LabLabel` / `LabRow` / `LabLayout` / `LabSelect` | Nothing of the panel is ever clipped at any width the splitter allows: every text is a `LabLabel` (whole when it fits, else without its keys in brackets, else cut and ended by `...`: `LabText.fit`; never wider than its width); a row (`LabRow`, the pure sharing in `LabLayout.share`) gives each piece its whole text when there is room (the rest to those that grow or stretch), else shortens the widest texts first, the small buttons (Prev, Next, -, +) and check boxes kept whole; a drop-down list shows its item in a `LabLabel` (`LabSelect`) |
| `LabView` | The 3D view: ground ruled 1/5/25 m (X red, Z blue), sky, sun with ege's cascaded shadows, human figure of 1.80 m (`placeHuman`, `showHuman(boolean)`: the F2 toggle shows the same state), content as one mesh (`setContent`) or as parts (`setContentParts(list)`: a large scene in cells, each part kept on the graphics card while it is given again, only the parts that change sent), `framesPerSecond()` (frames drawn, counted each second), info panel (`setInfo`), F1 help, file watching (`watch`), `frame()` (the content) or `frame(box)` (any box: the grid of an editor); `setOverlay(mesh)`: the lab's tools drawn over the content (a grid, a cursor; never framed, no shadow cast, its lines on top over everything); `setPointer(LabPointer)`: the mouse to the lab first (hover, leave, press: a press it takes makes the drag and the release its own, one it leaves goes to the camera; the wheel always zooms); a press on the view takes the focus (a text field gives the keys back); it is the `LabReporter`: `report(what, …)` shows a problem in red at the top of the info panel until `clear(what)` |
| `LabQuad` / `LabOrtho` | The four views (`setFourViews(boolean)` / `fourViews()`, the kit's toggle Home: F4 is eFlora's): the view in four quarters, Top (from above, X right, +Z down the picture), Free (the camera as before, its shadows) top right, Front (from +Z) and Left (from +X: a character faces +Z, his left is +X) below; a line of 1 px between them, each named in a corner no box covers. The three along the axes are orthographic, without shadows (`LabRenderer.draw(..., shadowed)`), each its own zoom (the wheel, around the point under the pointer) and pan (a drag, any button); F frames the four; a press (or a drag) belongs to its quarter to the release. `LabPointer` events are of the quarter: its pixels, parallel rays along the axis there. Off: the view as before; each switch frames the free camera again for the shape of its picture (not on foot), ends the drags and a press the lab took. The info box and the help stay in the upper quarters (Top, Free), never over Front and Left; the kit's `Info box` toggle (End, `showInfo(boolean)`) hides the lab's lines of the info box (problems still shown) |
| `LabPointer` | What a lab does with the mouse over the view: `pointer(Event)` with the action (`HOVER`, `LEAVE`, `PRESS`, `DRAG`, `RELEASE`), the button, the pixel, the eye and the ray through the pointer (`LabCamera.ray`), Shift and Control; `ground()` / `at(height)`: the point under the pointer on a level |
| `LabControls` | The single source of the actions: `group(heading)`, `action`, `toggle`, `choice`, `stepper` (with a last argument `enter`, a `Predicate<String>`, its value may be typed: a click on the framed value makes it a text field holding the value all selected, Enter gives what is typed to `enter` (spaces taken off; `false`: refused, the value kept, `'x' refused, the value kept` told under the label of the stepper in the info panel until it next succeeds), Escape or a click elsewhere leaves it; `LabControls.whole(LongConsumer)` takes whole numbers: the seed; its keys and -/+ still step it; without `enter` the value is only shown), `text` (a text field under its label: what is typed goes to the control on Enter; no key: while it has the focus every key is its own, Escape or a click anywhere else gives them back), `palette` (one of a few items, each with its own key: a grid of buttons, two a row, the item chosen lit); each gives a widget of the panel (`LabPanelWidgets`: thin buttons; a choice is its title with Prev/Next, then the drop-down list alone on the row under, its items shown at most 34 characters, `...` after: the lab is told the index; every widget used gives the focus back to the view; texts shortened, never clipped: `LabLabel`), a key (`LabKey.of(char)`, `LabKey.of(KeyKeyboard)`, `LabKey.ctrl(char)` for Ctrl+Z: gale hands the letter with Control set) and a help line (a palette a line per item). A key that cannot be bound is reported and dropped, the control kept: already bound, a kit key (reserved before `Lab.start`), or `refusal(key)` (arrows, Page up/down, F12, Escape). Callbacks and suppliers are guarded: a problem is reported under the control's label (a supplier under `label (state)`, `(items)`, `(item chosen)`, `(value)`, `(text)`) and cleared on its next success |
| `LabKeyRepeat` | Tells gale's auto-repeat (a release and a press at once) from a new press, as dementia's `KeyPressFilter`: a held key repeats steppers and choices, never actions nor toggles |
| `LabMesh` / `LabShapes` | Content: opaque flat-shaded triangles (cast shadows), translucent ones (alpha < 1), lines hidden or on top; boxes, cylinders, polygons, wire boxes, crosses, the human |
| `LabCamera` | Orbit (drag turns, right/middle or Shift drag pans, wheel zooms) or flight (F3; arrows, Page up/down) or on foot (`Mode.WALK`: the eye at `EYE_HEIGHT` 1.70 m, never higher nor lower; a drag turns the look, the arrows walk ahead and aside at 5 m/s, 12 with Shift held (`setRunning`, from `LabWindow`, which gets the press and the release of Shift itself whatever has the focus); a click on the view (not a drag) takes the mouse, `LabView.takeMouse`: ewol's `grabCursor` and gale's `grabPointerEvents` (pointer hidden, motions handed as deltas, `mouseLook`, the first one skipped: the jump to the middle), every button then goes to the view; Escape, the end of the walk or the view closed gives it back; never taken by itself, so the smoke tests' clicks only take it on foot (send Escape before `close=`); `walkFrom(x, z, azimuth)`; `frame` leaves a walker where he stands, the kit's F first goes back to an orbit; no kit control: a lab declares its own toggle, so the footer and Quit stay where they are, eFlora's F11); `frame(box, fovX, aspect, leftShare)` fits a box beside a panel; `setDirection(azimuth, elevation)` turns it (the orbit's clamp kept, 89 degrees at most: an editor looks straight down; `setUnderground(true)`, or `LabView.setUnderground`, lets an orbit go to -89 degrees and `LabRenderer` leaves the ground out while the eye is under it: off by default, eFlora's F4; around the eye in a flight); `lookAt(target, distance)`; `ray(x, y, width, height, fovX)`: the direction through a pixel |
| `LabWorkshop<R, M>` | Build thread, newest request wins, a throwable becomes a `Result` that carries it |
| `LabWatcher` | Data files polled each second; a change is read once it stayed still for a poll |
| `LabText` | Panel lines (`Line(text, kind[, mono])`; `Line.mono(text[, kind])` drawn in FreeMono, wrapped between characters, its columns lined up) and their kinds; `ascii`, `wrap` (between words, a long word between letters; always ends), `wrapChars`, `shorten`, `fit` (a label in a width in pixels) |

Kit keys: `F` frame, `F1` help, `F2` human, `F3` free flight, `Home` four views, `End` info box; the arrows and
Page up/down drive the camera. The two last share the rows of F3 and F1 in the footer, so Quit has not moved.
Tab reaches the application (gale e201a37 turns AWT's focus traversal keys off): a lab may bind it; in a text field it
gives the focus back to the view, as Escape does. Escape is left to the drop-down lists,
F12 is ewol's inspector. `LabWindow.onEventShortCut` sees every key first, whatever widget has the focus; while a
drop-down list is open (`popUpCount() > 0`) it lets the list have the keys, while a text field (`TextField`) has the
focus it lets the field have them, but the keys with Control (the field types nothing with them: Ctrl+S still
saves; Escape gives the focus back to the view; a release still lets a camera key go). A key with Control runs a
`LabKey.ctrl` control, a key without it a plain one; the left Alt or Meta held runs none; AltGr counts as no key held
(it types `#`, `|`, `@` on a French keyboard; Windows hands it with Control). `refusal(key)` refuses a reserved key with
Control too. A text field shows its text in ASCII (`LabText.ascii`); Enter on it left as shown gives the control its
own text back, accents kept.
gale tells nothing when the window loses the focus: a release lost then leaves a camera key held until it is
pressed again. Nothing a lab does while the window opens kills it (a factory, `start`, the controls of the view,
the first sync of the panel: all reported). The info and help boxes stop at the bottom of the view (`... N more
lines`). `LabRenderer` draws with `data/lab/labLit.*` (the CSM code copied from dementia's `surface.frag`) and
`labLine.*`, casts through a `ShadowCaster`, keeps buffers per part of the content (filled when a part comes,
deleted when it goes; the overlay refilled when it changes), leaves texture unit 0 active and
releases everything on the GL thread; `LabView.release()` also releases its `EngineShadow` (`release()`: the depth
textures of the cascades, through `destroyLater`, and the programs). A renderer that cannot be made is reported once, never retried. Tests:
`src/test/org/atriasoft/ege/lab/` (headless). See it only through a virtual X server
(`tools/lab-smoke.sh LAB_SCRIPT OUTDIR "ARGS" STEP...`, which compiles with no display and runs the window in Xvfb;
`eFlora/tools/lab-smoke.sh` and `eArchi/tools/lab-smoke.sh` wrap it), never on the real display. In the smoke steps
`click=4` is the wheel up (away from the user: the view comes closer, the panel scrolls up) and `click=5` the wheel
down; gale numbers them the other way round (5 up, 4 down), which `LabView.onEventInput` reads. Quit is in the
footer: `close=1220,667` at the default 1280x760 and the default width of the panel (the smoke script clears the
lab settings of its user folder first, `SMOKE_KEEP_SETTINGS=1` keeps them; at another width Quit moves: 1170,667
for a panel of 530 px). The splitter is at x = 946 at the default width (drag it with `mousedown=1`, `move=-200,0`,
`mouseup=1`; `dblclick=1` on it: the default back). Resizing the window from xdotool does nothing in Xvfb (no window
manager): the width kept across window sizes is checked by `LabPanelSizeTest` only.

## Editor building blocks

- `widget/Ege3DSceneWidget`: ewol widget owning an `Environement` and a default camera, redrawn every periodic call; subclasses draw their overlay in `onDrawScene()` (eMapFactory's `ApplScene`). Its `onDraw` draws the shadow maps first (`renderShadowMaps`), then the view inside one pass of gale's render API (`render/ViewPass`, the one pass class of ege and dementia (main view, insets, lab, off-screen scene target with its resolve, fog; `handToFacade`, `suspend`): begun at the first draw through it only, so a view without such a draw costs nothing; under OpenGL where the facade draws, read with `GlInterop.currentTarget`). `env.render(delta, camera, view)` hands it to the components (`RenderContext.getViewPass()`); an engine of the facade that binds a framebuffer ends it first (`suspend()`: `EnginePostProcess`), the next draw of the API begins it again. A subclass that overrides `onDraw` calls `super.onDraw()` (both editors do).
- `components/ComponentRenderMeshWireframe` + `render/WireframeRenderer`: a mesh as lines through a pipeline in `PolygonMode.LINE` of the render API, drawn into the pass of the view (pilot 4 of R4: the editors' wireframe, which used the facade's `glPolygonMode`). One renderer per program and kind, shared by every chunk: an overlay (depth bias -1/-1 toward the eye, the old `polygonOffset(-1, -1)`; not drawn on a device without the `wireframe` capability, warned once) or lines alone (drawn filled without it, warned once). It reuses a legacy program as it is (the loose uniforms are the Draw block; the matrices and `in_lights[8]` as `LightRender` writes them; the streams of the mesh's `ResourceVirtualArrayObject` at locations 0-3) and makes the facade's projection [0, 1] (`render/ClipSpace.zeroToOne`: the same window depth, so the depth buffer stays shared with the facade's draws). Tests on the null device: `src/test/org/atriasoft/ege/render/`.
- `ControlCameraTerrainFPS`: free walk over a terrain for map previews (WASD or arrows, right-drag look, eye at a fixed height over a `TerrainHeight` function). Not a `ControlCameraPlayerFPS` variant: that one drives a player entity (components, grabbed pointer), this one drives a bare camera.

## Scene base of the render API (`org.atriasoft.ege.render`, lot R4.3a)

The base the engines and drawers move onto, lot by lot (design: `gale/doc/RENDER_R4.md`). R4.3a wraps the engines as they are: no pixel changes (dementia's 6 reference scenes and the scene-check pictures stay at 0 px).

- `SceneView` (record: name, camera, projection, viewport): `legacy(name, camera)` has no projection or viewport (the engines read the facade's matrix stack); `projectionZeroToOne()` goes through `ClipSpace.zeroToOne`, the one conversion point (the CPU side stays in [-1, 1]).
- Frame graph `ScenePasses` (built by `ScenePasses.Builder`, owned by `Environement.passes()`, rebuilt when the engine list changes): phases `Phase.AHEAD` (before the view: the shadow maps), `VIEW` (the steps `Step.BACKGROUND`, `OPAQUE`, `TRANSPARENT`, `OVERLAY`, `CALLER`, stably sorted, then declaration order), `AFTER` (reads `ScenePasses.VIEW_COLOR`; run by `renderAfter`, which the owner of the view calls after its own draws: `renderView` does not run it). Named targets (`TargetSpec`, `TargetSize.fixed/ofView`) live in a `TargetPool` (one per view for `ofView`, `generation` changes when one is made again, given back by `destroyLater` after 16 absent frames: a view seen at frame n keeps them through n + 16; a fixed target and an `OfView` one never share a key). The build refuses a read before its write, a VIEW pass that writes a target or reads the view, a duplicate name. An engine declares its passes with `Engine.declare(builder)`: the default is its `render` as one legacy step (`declareLegacy`), `EngineSkybox` BACKGROUND, `EngineRender` OPAQUE, `EnginePostProcess` and `EnginePhysics` OVERLAY, `EngineShadow` an AHEAD pass plus its legacy step. `Environement.renderAhead(camera)` runs the AHEAD passes (`renderShadowMaps` delegates to it) and pairs with the `render` of the same view: the shadow maps of the engine are one set, so a `renderAhead` of another view while one waits for its `render` in the same frame throws (a view drawn without `renderAhead`, an inset, takes no part). `ViewPass.current()` is the innermost pass open on the rendering thread (a stack: closing an inner pass gives the outer one back; a closed pass, or one of an earlier frame nobody closed, never comes back; a pass is registered once it has begun); `env.render(delta, camera)` and `Environement.getViewPass()` (what an engine called directly reads, as dementia's `InsetRenderer` does) take it when none is given. The widget and the lab view give the passes' targets back (`Environement.release()`) when they go away.
- `ViewSet0` (set 0 of a view: the `View` block of `gale:view_scene.glsl` and the 12 `sampler2DShadow` maps, a 1x1 depth-1 dummy for the absent ones; `prepare` outside any pass, `write(SceneView, Shadows)`, `bind`), `SetCache` (a set is made again when a texture instance or its generation changes), `DrawBinder` (the one writer of the uniforms of a drawer by name, through the reflection: set 0, the Draw block of set 2 or the push constants of a native program, the Draw block alone of a legacy one; absent names are ignored, set 1 names refused; a set 0 that is not `ViewScene.set0()` is refused by name). `ViewSet0.prepare` keeps the dummy map only once its clear pass closed: inside a pass it throws and keeps nothing.
- `FacadeRatchetTest` has a third counter, the hidden legacy uses (imports of `gale.backend3d`, by-name `ResourceProgram` calls `uniform*`, `setTexture*`, `getUniform`, `checkIdValidity` in the files that name a `ResourceProgram` (loader3d's pattern), `ResourceColored3DObject`): it only goes down, like `OpenGL.` and `GlInterop.`.
- Tests on the null device: `ScenePassesTest`, `ViewSet0Test`, `DrawBinderTest`, `EnvironementPassesTest`.

### Scene-check (`tools/scene-check.sh`)

`tools/scene-check.sh record|compare [SCENE...]` draws 4 scenes of ege alone (`materials`, `skybox`, `postprocess`, `debug`, which also draws a `ComponentRenderMeshWireframe` entity, the render API inside the view: sources in `src/test/org/atriasoft/ege/scenecheck/`, data in `src/testResources/resources/sceneCheck/`) in a gale application without ewol, under its own Xvfb with llvmpipe, and compares the captured PNGs with `tools/scene-check/*.png` (ImageMagick `compare -metric AE`, `SCENE_FUZZ=0`, `SCENE_MAX_PIXELS=0` by default; `REF_DIR`, `OUTDIR`, `SCENE_TIMEOUT`). `record` draws twice and refuses a picture that is not reproducible; a scene whose log has no `GL_RENDERER=...llvmpipe` line fails (the pictures are llvmpipe's). Only `--backend gl` today. Re-record only on a decided change of the picture, never to make a compare pass. Run it before and after a change of a render class of ege.

## Common Pitfalls

### Shadow mapping
- **Hardware shadow comparison**: Depth textures use `GL_COMPARE_R_TO_TEXTURE` + `GL_LEQUAL`. Shaders must use `sampler2DShadow`, not `sampler2D`. To visualize raw depth (debug thumbnails), temporarily set `GL_TEXTURE_COMPARE_MODE = GL_NONE`.
- **Polygon offset**: Enabled during depth pass (`glPolygonOffset(1.0, 1.0)`, through the facade, since the casters draw through it) to prevent shadow acne. Keep values low to avoid visible gap between objects and their shadows. Its render API form is `DepthBias(1, 1, 0)` (constant 1, slope 1: the same `glPolygonOffset(1, 1)` on GL), for when the casters move to the API.
- **Shader bias**: Use adaptive slope-scaled bias `max(0.001 * (1.0 - cosTheta), 0.0002)`. Higher values cause objects to appear floating.
- **Z range extension**: `ShadowCascade` extends the light-space AABB Z range beyond the frustum to capture shadow casters behind the camera. `maxZ += max(zRange * 2.0, 50.0)` (toward light), `minZ -= max(zRange * 0.5, 10.0)` (away from light).
- **LookAt matrix**: Use `ShadowCascade.buildLookAtMatrix()`, not `Matrix4f.createMatrixLookAt()` (which is rotation-only and produces incorrect translation for shadow mapping).

### OpenGL state in render passes
- **Always restore `blendFunc` after changing it.** If a shader pass uses non-standard blending (e.g., additive `GL_SRC_ALPHA, GL_ONE`), call `OpenGL.blendFuncAuto()` before disabling blend. Otherwise the blend function leaks into subsequent passes (text rendering, UI) and makes fonts invisible.
- **General rule:** any OpenGL state changed during a render pass (`blendFunc`, `depthFunc`, `stencilOp`, `cullFace`, etc.) must be restored before returning. OpenGL is global mutable state — treat every setter as requiring a matching restore.

### Build
- **Tests:** all pass since 2026-11-18 (`TestTransformation3D` and `TestShadowCascadeMatrix` fixed): a failing test is a regression.
