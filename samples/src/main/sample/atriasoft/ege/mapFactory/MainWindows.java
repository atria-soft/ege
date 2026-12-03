package sample.atriasoft.ege.mapFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.atriasoft.ewol.widget.LinearLayout;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.Dimension2f;
import org.atriasoft.etk.Distance;
import org.atriasoft.etk.math.Vector2b;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.ewol.widget.Button;
import org.atriasoft.ewol.widget.Icon;
import org.atriasoft.ewol.widget.ScrollView;
import org.atriasoft.ewol.widget.Select;
import org.atriasoft.ewol.widget.LinearLayout.DisplayMode;
import org.atriasoft.ewol.widget.SplitPane;
import org.atriasoft.ewol.widget.Widget;
import org.atriasoft.ewol.widget.Window;
import org.atriasoft.ewol.widget.menu.MenuBar;
import org.atriasoft.ewol.widget.menu.MenuPopup;
import org.atriasoft.ewol.widget.meta.FileChooser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sample.atriasoft.ege.mapFactory.model.MapProject;
import sample.atriasoft.ege.mapFactory.tools.MapToolInterface;
import sample.atriasoft.ege.mapFactory.tools.ToolMapHeight;
import sample.atriasoft.ege.mapFactory.tools.ToolObjectPlacer;
import sample.atriasoft.ege.mapFactory.tools.ToolObjectSelector;

public class MainWindows extends Window {
	final static private Logger LOGGER = LoggerFactory.getLogger(MainWindows.class);

	private static final Color TOOLBAR_SELECTED_COLOR = new Color(0.3f, 0.5f, 0.8f, 1.0f);
	private static final Color TOOLBAR_NORMAL_COLOR = new Color(0.2f, 0.2f, 0.2f, 1.0f);

	ApplScene scene;
	Select toolSelect;
	LinearLayout sizerMenu;
	ScrollView rightScrollView;
	List<MapToolInterface> tools = new ArrayList<>();
	List<Button> toolButtons = new ArrayList<>();
	int currentToolIndex = 0;
	private Path currentProjectFile = null;
	private boolean showingEntityList = false;
	private EntityListWidget entityListWidget = null;

	private static void onToolSelectionChanged(final MainWindows self, final Integer index) {
		if (index >= 0 && index < self.tools.size()) {
			self.selectTool(index);
		}
	}

	private static void onToolButton0(final MainWindows self) {
		self.selectTool(0);
	}

	private static void onToolButton1(final MainWindows self) {
		self.selectTool(1);
	}

	private static void onToolButton2(final MainWindows self) {
		self.selectTool(2);
	}

	private static void onOpenFileSelected(final MainWindows self, final String filePath) {
		LOGGER.info("Opening project: {}", filePath);
		try {
			MapProject.load(Path.of(filePath), self.scene.getMap(), self.scene.getEnvironement());
			self.currentProjectFile = Path.of(filePath);
			self.scene.reloadGround();
			self.scene.getUndoManager().clear();
			self.updateTitle();
		} catch (final IOException e) {
			LOGGER.error("Failed to open project: {}", filePath, e);
		}
	}

	private static void onSaveAsFileSelected(final MainWindows self, final String filePath) {
		LOGGER.info("Saving project as: {}", filePath);
		try {
			MapProject.save(Path.of(filePath), self.scene.getMap());
			self.currentProjectFile = Path.of(filePath);
			self.updateTitle();
		} catch (final IOException e) {
			LOGGER.error("Failed to save project: {}", filePath, e);
		}
	}

	private void onFileNew() {
		LOGGER.info("File > New");
		this.scene.getMap().reset(this.scene.getEnvironement());
		this.scene.reloadGround();
		this.scene.getUndoManager().clear();
		this.currentProjectFile = null;
		updateTitle();
	}

	private void onFileOpen() {
		LOGGER.info("File > Open");
		final FileChooser fileChooser = FileChooser.create()
				.title("Open Project")
				.validateLabel("Open")
				.filterExtension(".mapFactory");
		fileChooser.signalValidate.connectAuto(this, MainWindows::onOpenFileSelected);
		popUpWidgetPush(fileChooser);
	}

	private void onFileSave() {
		LOGGER.info("File > Save");
		if (this.currentProjectFile != null) {
			try {
				MapProject.save(this.currentProjectFile, this.scene.getMap());
			} catch (final IOException e) {
				LOGGER.error("Failed to save project: {}", this.currentProjectFile, e);
			}
		} else {
			onFileSaveAs();
		}
	}

	private void onFileSaveAs() {
		LOGGER.info("File > Save As...");
		final FileChooser fileChooser = FileChooser.save()
				.title("Save Project As")
				.validateLabel("Save")
				.filter("Map projects", "*.mapFactory");
		fileChooser.signalValidate.connectAuto(this, MainWindows::onSaveAsFileSelected);
		popUpWidgetPush(fileChooser);
	}

	private void onFileQuit() {
		LOGGER.info("File > Quit");
		System.exit(0);
	}

	private void updateTitle() {
		if (this.currentProjectFile != null) {
			setPropertyTitle("Map Factory - " + this.currentProjectFile.getFileName());
		} else {
			setPropertyTitle("Map Factory (create your dream world)");
		}
	}

	private void showToolsPanel() {
		this.showingEntityList = false;
		this.rightScrollView.setSubWidget(this.sizerMenu);
		selectTool(this.currentToolIndex);
	}

	private void showEntityListPanel() {
		this.showingEntityList = true;
		if (this.entityListWidget == null) {
			this.entityListWidget = new EntityListWidget(this.scene.getMap(), this::onEntitySelectedFromList);
			this.entityListWidget.setPropertyExpand(Vector2b.TRUE);
			this.entityListWidget.setPropertyFill(Vector2b.TRUE);
		}
		this.entityListWidget.refresh();
		this.rightScrollView.setSubWidget(this.entityListWidget);
	}

	private void onEntitySelectedFromList(final org.atriasoft.ege.Entity entity) {
		// Switch to Object Selector tool if not already active
		final int selectorIndex = 2;
		if (this.currentToolIndex != selectorIndex) {
			this.currentToolIndex = selectorIndex;
			this.scene.setCurrentTool(this.tools.get(selectorIndex));
			this.toolSelect.setPropertySelectedIndex(selectorIndex);
			updateToolbarSelection(selectorIndex);
		}
		// Select the entity
		final ToolObjectSelector selector = (ToolObjectSelector) this.tools.get(selectorIndex);
		selector.selectEntity(entity);
		// Update list highlight
		if (this.entityListWidget != null) {
			this.entityListWidget.setSelectedEntity(entity);
		}
	}

	private void onSelectionChangedFromTool(final org.atriasoft.ege.Entity entity) {
		if (this.entityListWidget != null) {
			this.entityListWidget.setSelectedEntity(entity);
		}
	}

	private void selectTool(final int index) {
		this.currentToolIndex = index;
		this.showingEntityList = false;

		// Ensure tools panel is shown in the scroll view
		this.rightScrollView.setSubWidget(this.sizerMenu);

		// Clear previous tool widget
		this.sizerMenu.subWidgetRemoveAll();

		// Set new tool
		final MapToolInterface tool = this.tools.get(index);
		this.scene.setCurrentTool(tool);
		final Widget toolDisplay = tool.getWidget();
		this.sizerMenu.subWidgetAdd(toolDisplay);

		// Sync Select dropdown (does not emit signal, no feedback loop)
		this.toolSelect.setPropertySelectedIndex(index);

		// Update toolbar button colors
		updateToolbarSelection(index);
	}

	private void updateToolbarSelection(final int selectedIndex) {
		for (int i = 0; i < this.toolButtons.size(); i++) {
			this.toolButtons.get(i)
					.setPropertyColor(i == selectedIndex ? TOOLBAR_SELECTED_COLOR : TOOLBAR_NORMAL_COLOR);
		}
	}

	public MainWindows() {
		setPropertyTitle("Map Factory (create your dream world)");
		
		// Main vertical layout: toolbar on top, split pane below
		final LinearLayout mainLayout = new LinearLayout(DisplayMode.VERTICAL);
		mainLayout.setPropertyExpand(Vector2b.TRUE);
		mainLayout.setPropertyFill(Vector2b.TRUE);
		setSubWidget(mainLayout);
		
		// Register available tools
		this.tools.add(new ToolMapHeight());
		this.tools.add(new ToolObjectPlacer());
		final ToolObjectSelector objectSelector = new ToolObjectSelector();
		objectSelector.setOnSelectionChanged(this::onSelectionChangedFromTool);
		this.tools.add(objectSelector);

		// Menu bar
		final MenuBar menuBar = MenuBar.create()
				.menu("File", () -> MenuPopup.create()
						.item("New", null, null, this::onFileNew)
						.item("Open", null, null, this::onFileOpen)
						.separator()
						.item("Save", null, null, this::onFileSave)
						.item("Save As...", null, null, this::onFileSaveAs)
						.separator()
						.item("Quit", null, null, this::onFileQuit))
				.menu("View", () -> {
					final MenuPopup popup = MenuPopup.create();
					if (!this.showingEntityList) {
						popup.item("Tools", "check", null, this::showToolsPanel);
						popup.item("Entity List", null, null, this::showEntityListPanel);
					} else {
						popup.item("Tools", null, null, this::showToolsPanel);
						popup.item("Entity List", "check", null, this::showEntityListPanel);
					}
					return popup;
				})
				.menu("Edit", () -> {
					final MenuPopup popup = MenuPopup.create();
					if (this.scene.getUndoManager().canUndo()) {
						popup.item("Undo", null, "ctrl+z", () -> this.scene.getUndoManager().undo());
					} else {
						popup.disabledItem("Undo");
					}
					if (this.scene.getUndoManager().canRedo()) {
						popup.item("Redo", null, "ctrl+y", () -> this.scene.getUndoManager().redo());
					} else {
						popup.disabledItem("Redo");
					}
					popup.separator();
					popup.disabledItem("Cut");
					popup.disabledItem("Copy");
					popup.disabledItem("Paste");
					popup.separator();
					popup.disabledItem("Select All");
					return popup;
				});
		mainLayout.subWidgetAdd(menuBar);

		// Toolbar (horizontal bar with icon buttons, limited to 50px height)
		final LinearLayout toolbar = new LinearLayout(DisplayMode.HORIZONTAL);
		toolbar.setPropertyExpand(new Vector2b(true, false));
		toolbar.setPropertyFill(new Vector2b(true, false));
		toolbar.setPropertyLockExpand(new Vector2b(true, true));
		toolbar.setPropertyMaxSize(new Dimension2f(new Vector2f(0, 50), Distance.PIXEL));
		mainLayout.subWidgetAdd(toolbar);
		
		final Button btnHeight = Button.create();
		btnHeight.setPropertyMaxSize(new Dimension2f(new Vector2f(30, 30)));
		btnHeight.setSubWidget(Icon.create("pencil").size(new Dimension2f(new Vector2f(24, 24))));
		btnHeight.signalClick.connectAuto(this, MainWindows::onToolButton0);
		toolbar.subWidgetAdd(btnHeight);
		this.toolButtons.add(btnHeight);
		
		final Button btnPlacer = Button.create();
		btnPlacer.setPropertyMaxSize(new Dimension2f(new Vector2f(30, 30)));
		btnPlacer.setSubWidget(Icon.create("add").size(new Dimension2f(new Vector2f(24, 24))));
		btnPlacer.signalClick.connectAuto(this, MainWindows::onToolButton1);
		toolbar.subWidgetAdd(btnPlacer);
		this.toolButtons.add(btnPlacer);
		
		final Button btnSelector = Button.create();
		btnSelector.setPropertyMaxSize(new Dimension2f(new Vector2f(30, 30)));
		btnSelector.setSubWidget(Icon.create("search").size(new Dimension2f(new Vector2f(24, 24))));
		btnSelector.signalClick.connectAuto(this, MainWindows::onToolButton2);
		toolbar.subWidgetAdd(btnSelector);
		this.toolButtons.add(btnSelector);

		// SplitPane with scene on the left and menu on the right
		final SplitPane splitPane = SplitPane.horizontal().splitPosition(0.75f).separatorSize(6).minSizes(200, 150)
				.expand(true, true).fill(true, true);
		mainLayout.subWidgetAdd(splitPane);
		
		this.scene = new ApplScene();
		this.scene.setPropertyExpand(Vector2b.TRUE);
		this.scene.setPropertyFill(Vector2b.TRUE);
		splitPane.setFirstWidget(this.scene);
		
		// Right panel: Select on top, ScrollView below
		final LinearLayout rightPanel = new LinearLayout(DisplayMode.VERTICAL);
		rightPanel.setPropertyExpand(Vector2b.TRUE);
		rightPanel.setPropertyFill(Vector2b.TRUE);
		splitPane.setSecondWidget(rightPanel);
		
		// Tool selector dropdown (synced with toolbar)
		this.toolSelect = Select.create("Height Map", "Object Placer", "Object Selector").selectedIndex(0)
				.expand(true, false).fill(true, false);
		this.toolSelect.signalSelectionChanged.connectAuto(this, MainWindows::onToolSelectionChanged);
		rightPanel.subWidgetAdd(this.toolSelect);
		
		// ScrollView for the tool options (vertical only)
		this.rightScrollView = new ScrollView();
		this.rightScrollView.setPropertyExpand(Vector2b.TRUE);
		this.rightScrollView.setPropertyFill(Vector2b.TRUE);
		this.rightScrollView.setPropertyShowHorizontal(false);
		rightPanel.subWidgetAdd(this.rightScrollView);

		this.sizerMenu = new LinearLayout(DisplayMode.VERTICAL);
		this.sizerMenu.setPropertyExpand(Vector2b.TRUE);
		this.sizerMenu.setPropertyFill(Vector2b.TRUE);
		this.rightScrollView.setSubWidget(this.sizerMenu);
		
		// Set default tool
		selectTool(0);
	}

}
