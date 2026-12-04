package sample.atriasoft.ege.shadowtest;

import org.atriasoft.ewol.widget.LinearLayout;
import org.atriasoft.ege.celestial.CelestialBody;
import org.atriasoft.ege.shadow.ShadowConfig;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.ewol.widget.Button;
import org.atriasoft.ewol.widget.CheckBox;
import org.atriasoft.ewol.widget.Label;
import org.atriasoft.ewol.widget.LinearLayout.DisplayMode;
import org.atriasoft.ewol.widget.Slider;
import org.atriasoft.ewol.widget.SplitPane;
import org.atriasoft.ewol.widget.Window;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Main window for the shadow test application.
 * Layout: 3D scene on the left, control panel on the right.
 */
public class ShadowWindows extends Window {
	private static final Logger LOGGER = LoggerFactory.getLogger(ShadowWindows.class);

	private final ShadowScene scene;
	private Button pauseButton;
	private boolean sunPaused = false;
	private float savedAngularSpeed = 0.3f;
	private Label angleLabel;
	private Label inclinationLabel;
	private Label infoLabel;
	private Slider angleSlider;
	private Slider inclinationSlider;
	private Label cascadeLabel;
	private Button pcfButton;
	private Label lampIntensityLabel;

	// --- Static callbacks for connectAuto (prevent GC via weak ref) ---

	private static void onPauseClicked(final ShadowWindows self) {
		final CelestialBody sun = self.scene.getSun();
		final CelestialBody moon = self.scene.getMoon();
		if (self.sunPaused) {
			sun.setAngularSpeed(self.savedAngularSpeed);
			moon.setAngularSpeed(self.savedAngularSpeed);
			self.sunPaused = false;
			self.pauseButton.label("Pause");
			LOGGER.info("Sun/Moon RESUMED (speed={})", self.savedAngularSpeed);
		} else {
			self.savedAngularSpeed = sun.getAngularSpeed();
			sun.setAngularSpeed(0.0f);
			moon.setAngularSpeed(0.0f);
			self.sunPaused = true;
			self.pauseButton.label("Resume");
			LOGGER.info("Sun/Moon PAUSED at angle={}", sun.getCurrentAngle());
		}
	}

	private static void onAngleChanged(final ShadowWindows self, final Float degrees) {
		final float radians = (float) (degrees * Math.PI / 180.0);
		self.scene.getSun().setCurrentAngle(radians);
		// Keep moon in opposition
		self.scene.getMoon().setCurrentAngle(radians + (float) Math.PI);
		self.angleLabel.setText(String.format("Angle: %.1f", degrees));
	}

	private static void onInclinationChanged(final ShadowWindows self, final Float degrees) {
		final float radians = (float) (degrees * Math.PI / 180.0);
		self.scene.getSun().setOrbitalInclination(radians);
		// Sync moon inclination
		self.scene.getMoon().setOrbitalInclination(radians);
		self.inclinationLabel.setText(String.format("Inclination: %.1f", degrees));
	}

	private static void onFrustumToggled(final ShadowWindows self, final Boolean value) {
		self.scene.setDrawFrustumWireframe(value);
	}

	private static void onLightAABBToggled(final ShadowWindows self, final Boolean value) {
		self.scene.setDrawLightAABB(value);
	}

	private static void onSunDirectionToggled(final ShadowWindows self, final Boolean value) {
		self.scene.setDrawSunDirection(value);
	}

	private static void onCascadeCountChanged(final ShadowWindows self, final Float value) {
		final int count = Math.round(value);
		self.scene.getEngineShadow().getConfig().setCascadeCount(count);
		self.cascadeLabel.setText("Cascades: " + count);
	}

	private static void onPcfCycleClicked(final ShadowWindows self) {
		final ShadowConfig config = self.scene.getEngineShadow().getConfig();
		final int current = config.getPcfKernelSize();
		final int next;
		if (current <= 1) {
			next = 3;
		} else if (current <= 3) {
			next = 5;
		} else {
			next = 1;
		}
		config.setPcfKernelSize(next);
		final String label = next == 1 ? "hard (1x1)" : next == 3 ? "medium (3x3)" : "soft (5x5)";
		self.pcfButton.label("PCF: " + label);
	}

	private static void onThumbnailsToggled(final ShadowWindows self, final Boolean value) {
		self.scene.getEngineShadow().setDebugThumbnailEnabled(value);
	}

	private static void onLampsToggled(final ShadowWindows self, final Boolean value) {
		self.scene.setLampsEnabled(value);
	}

	private static void onLampIntensityChanged(final ShadowWindows self, final Float value) {
		self.scene.setLampIntensity(value);
		self.lampIntensityLabel.setText(String.format("Intensity: %.1f", value));
	}

	public ShadowWindows() {
		setTitle("Shadow Test - Phase 2 CSM (ewol)");

		// Create the 3D scene
		this.scene = new ShadowScene();
		this.scene.setStretch(true);

		// Create the control panel
		final LinearLayout controlPanel = createControlPanel();

		// SplitPane: 3D scene (left, 78%) + controls (right, 22%)
		final SplitPane splitPane = SplitPane.horizontal()
				.splitPosition(0.78f)
				.separatorSize(4)
				.minSizes(300, 180);
		splitPane.setFirstWidget(this.scene);
		splitPane.setSecondWidget(controlPanel);

		setSubWidget(splitPane);
	}

	private LinearLayout createControlPanel() {
		final LinearLayout panel = new LinearLayout(DisplayMode.VERTICAL);

		// --- Title ---
		final Label title = new Label("").markup("<b>Shadow Debug Controls</b>");
		panel.subWidgetAdd(title);

		// --- Sun/Moon control section ---
		final Label sunSectionLabel = new Label("").markup("<b>Sun / Moon</b>");
		panel.subWidgetAdd(sunSectionLabel);

		// Pause/Resume button
		this.pauseButton = Button.create("Pause");
		this.pauseButton.setStretch(true);
		this.pauseButton.onClick(() -> ShadowWindows.onPauseClicked(this));
		panel.subWidgetAdd(this.pauseButton);

		// Angle slider (0-360 degrees)
		this.angleLabel = new Label("Angle: 45.0");
		panel.subWidgetAdd(this.angleLabel);

		this.angleSlider = Slider.create()
				.range(0, 360)
				.value(45.0f)
				.step(1.0f);
		this.angleSlider.setStretch(true);
		this.angleSlider.onChange(value -> ShadowWindows.onAngleChanged(this, value.floatValue()));
		panel.subWidgetAdd(this.angleSlider);

		// Inclination slider (0-90 degrees) — orbital tilt (summer/winter)
		final float initialInclinationDeg = (float) (0.1 * 180.0 / Math.PI);
		this.inclinationLabel = new Label(String.format("Inclination: %.1f", initialInclinationDeg));
		panel.subWidgetAdd(this.inclinationLabel);

		this.inclinationSlider = Slider.create()
				.range(0, 90)
				.value(initialInclinationDeg)
				.step(1.0f);
		this.inclinationSlider.setStretch(true);
		this.inclinationSlider.onChange(value -> ShadowWindows.onInclinationChanged(this, value.floatValue()));
		panel.subWidgetAdd(this.inclinationSlider);

		// --- Wireframe section ---
		final Label wireSectionLabel = new Label("").markup("<b>Wireframe</b>");
		panel.subWidgetAdd(wireSectionLabel);

		// Camera frustum wireframe
		final CheckBox frustumCheck = CheckBox.create("Camera Frustum");
		frustumCheck.setStretch(true);
		frustumCheck.onChange(checked -> ShadowWindows.onFrustumToggled(this, checked));
		panel.subWidgetAdd(frustumCheck);

		// Light AABB wireframe
		final CheckBox aabbCheck = CheckBox.create("Light AABB");
		aabbCheck.setStretch(true);
		aabbCheck.onChange(checked -> ShadowWindows.onLightAABBToggled(this, checked));
		panel.subWidgetAdd(aabbCheck);

		// Sun direction line
		final CheckBox sunDirCheck = CheckBox.create("Sun Direction")
				.checked(true);
		sunDirCheck.setStretch(true);
		sunDirCheck.onChange(checked -> ShadowWindows.onSunDirectionToggled(this, checked));
		panel.subWidgetAdd(sunDirCheck);

		// --- Shadow Quality section ---
		final Label shadowSectionLabel = new Label("").markup("<b>Shadow Quality</b>");
		panel.subWidgetAdd(shadowSectionLabel);

		// Cascade count slider (1-4)
		this.cascadeLabel = new Label("Cascades: 3");
		panel.subWidgetAdd(this.cascadeLabel);

		final Slider cascadeSlider = Slider.create()
				.range(1, 4)
				.value(3.0f)
				.step(1.0f);
		cascadeSlider.setStretch(true);
		cascadeSlider.onChange(value -> ShadowWindows.onCascadeCountChanged(this, value.floatValue()));
		panel.subWidgetAdd(cascadeSlider);

		// PCF cycle button
		this.pcfButton = Button.create("PCF: medium (3x3)");
		this.pcfButton.setStretch(true);
		this.pcfButton.onClick(() -> ShadowWindows.onPcfCycleClicked(this));
		panel.subWidgetAdd(this.pcfButton);

		// Debug thumbnails checkbox
		final CheckBox thumbnailsCheck = CheckBox.create("Debug Thumbnails")
				.checked(true);
		thumbnailsCheck.setStretch(true);
		thumbnailsCheck.onChange(checked -> ShadowWindows.onThumbnailsToggled(this, checked));
		panel.subWidgetAdd(thumbnailsCheck);

		// --- Street Lamps section ---
		final Label lampSectionLabel = new Label("").markup("<b>Street Lamps</b>");
		panel.subWidgetAdd(lampSectionLabel);

		final CheckBox lampsCheck = CheckBox.create("Lamps On")
				.checked(true);
		lampsCheck.setStretch(true);
		lampsCheck.onChange(checked -> ShadowWindows.onLampsToggled(this, checked));
		panel.subWidgetAdd(lampsCheck);

		this.lampIntensityLabel = new Label("Intensity: 1.0");
		panel.subWidgetAdd(this.lampIntensityLabel);

		final Slider intensitySlider = Slider.create()
				.range(0, 2)
				.value(1.0f)
				.step(0.1f);
		intensitySlider.setStretch(true);
		intensitySlider.onChange(value -> ShadowWindows.onLampIntensityChanged(this, value.floatValue()));
		panel.subWidgetAdd(intensitySlider);

		// --- Info section ---
		final Label infoSectionLabel = new Label("").markup("<b>Info</b>");
		panel.subWidgetAdd(infoSectionLabel);

		this.infoLabel = new Label("Sun: ...");
		this.infoLabel.setStretch(true);
		// The text is longer than the panel: cap its least width so that it is cut, not the panel widened.
		this.infoLabel.maxWidth(200);
		panel.subWidgetAdd(this.infoLabel);

		return panel;
	}

	@Override
	public void onRegenerateDisplay() {
		super.onRegenerateDisplay();
		// Update info label with sun/moon state
		if (this.infoLabel != null && this.scene != null) {
			final CelestialBody sun = this.scene.getSun();
			final CelestialBody moon = this.scene.getMoon();
			final float angleDeg = (float) (sun.getCurrentAngle() * 180.0 / Math.PI);
			final float inclDeg = (float) (sun.getOrbitalInclination() * 180.0 / Math.PI);
			final Vector3f sunDir = sun.getDirection();
			final Vector3f moonDir = moon.getDirection();
			this.infoLabel.setText(String.format(
					"A:%.0f I:%.0f\nSun h=%.2f %s\nMoon h=%.2f %s",
					angleDeg, inclDeg,
					sunDir.y(), sun.isAboveHorizon() ? "above" : "BELOW",
					moonDir.y(), moon.isAboveHorizon() ? "above" : "BELOW"));
			// Sync slider position when animating
			if (!this.sunPaused && this.angleSlider != null) {
				this.angleSlider.setValue(angleDeg);
				// the slider no longer tells its listener about a setValue: refresh the label it used to refresh
				this.angleLabel.setText(String.format("Angle: %.1f", this.angleSlider.getValue()));
			}
		}
	}
}
