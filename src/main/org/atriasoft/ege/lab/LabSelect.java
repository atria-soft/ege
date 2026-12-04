package org.atriasoft.ege.lab;

import org.atriasoft.ewol.widget.Select;

/**
 * ewol's drop-down list whose item shown is a {@link LabLabel}: as wide as
 * the panel gives it, the item shortened with {@code ...} when it is longer,
 * never pushing the panel wider nor clipped. Its list opens as ewol's.
 */
final class LabSelect extends Select<String> {

	/** The item shown ({@code null} while ewol's constructor runs). */
	private final LabLabel shown;

	LabSelect() {
		final LabLabel label = LabLabel.shrinking("");
		label.setGrow(1.0f);
		label.setStretch(true);
		this.contentSizer.subWidgetReplace(this.displayLabel, label);
		this.shown = label;
		updateDisplayLabel();
	}

	@Override
	protected void updateDisplayLabel() {
		if (this.shown == null) {
			return;
		}
		final int index = getSelectedIndex();
		this.shown.setText(index >= 0 && index < this.items.size() ? this.items.get(index) : "");
	}
}
