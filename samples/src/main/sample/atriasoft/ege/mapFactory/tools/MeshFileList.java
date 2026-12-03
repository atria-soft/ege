package sample.atriasoft.ege.mapFactory.tools;

import java.nio.file.Path;

import org.atriasoft.esignal.Signal;
import org.atriasoft.ewol.widget.meta.filechooser.DirectoryListing;
import org.atriasoft.ewol.widget.meta.filechooser.FileList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The list of the mesh files of a folder, on the file chooser's {@link FileList}. A click on a
 * file selects it at once, the arrow keys once they stop moving ({@link #signalFileSelect}: a
 * mesh is loaded per signal, not per row crossed); a double click or Enter validates it
 * ({@link #signalFileValidate}).
 */
public class MeshFileList extends FileList {
	private static final Logger LOGGER = LoggerFactory.getLogger(MeshFileList.class);

	/** A file is selected (a click, or the keyboard once still): its path. */
	public final Signal<String> signalFileSelect = new Signal<>();
	/** A file is validated (double click or Enter): its path. */
	public final Signal<String> signalFileValidate = new Signal<>();

	public MeshFileList() {
		super();
		// the files alone: the folders are not browsed from here
		setFilesOnly(true);
		this.signalSettle.connect(entry -> {
			if (entry != null && !entry.directory()) {
				this.signalFileSelect.emit(entry.path().toString());
			}
		});
		this.signalActivate.connect(entry -> {
			if (!entry.directory()) {
				LOGGER.info("Validated mesh file: {}", entry.path());
				this.signalFileValidate.emit(entry.path().toString());
			}
		});
	}

	/**
	 * Show the files of a folder.
	 * @param path the folder
	 */
	public void setPropertyPath(final String path) {
		setListing(DirectoryListing.read(Path.of(path)));
	}

	public MeshFileList showFiles(final boolean show) {
		setFoldersOnly(!show);
		return this;
	}

	public MeshFileList showFolders(final boolean show) {
		setFilesOnly(!show);
		return this;
	}

	public MeshFileList showHidden(final boolean show) {
		setShowHidden(show);
		return this;
	}

	// Factory methods

	public static MeshFileList create(final String path) {
		final MeshFileList list = new MeshFileList();
		list.setPropertyPath(path);
		return list;
	}
}
