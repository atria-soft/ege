package org.atriasoft.ege.lab;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.ewol.compositing.CompositingGC;
import org.atriasoft.ewol.compositing.CompositingText;

/**
 * The texts drawn over the 3D view of a lab with ewol's compositing layers:
 * the info panel (figures, checks, errors: {@link LabText.Line}s) in the top
 * left corner, the help of the keys (F1) in the top right one; in the four
 * views, the lines between them and their names. A line too
 * long for its box is wrapped between words, a monospace line
 * ({@link LabText.Line#mono()}, in {@value #MONO_FONT}) between characters. Laid out on the GUI thread
 * ({@link #build}, again only when something changed), drawn on the
 * rendering thread ({@link #draw}).
 */
final class LabInfoPanel {

	private static final int FONT = 13;
	private static final int TITLE_FONT = 16;
	/** The monospace font of ewol (esvg's), for the lines that must keep their columns. */
	static final String MONO_FONT = "FreeMono";
	/** Its size: smaller than the proportional one, whose characters are narrower (a drawing of 30 columns fits). */
	private static final int MONO_SIZE = 11;
	/** Width of a box, pixels (narrower on a narrow view). */
	static final float WIDTH = 380.0f;
	static final float MARGIN = 10.0f;
	private static final float PADDING = 8.0f;
	private static final Color BACK = new Color(0.0f, 0.0f, 0.0f, 0.6f);
	private static final Color SHADOW = new Color(0.0f, 0.0f, 0.0f, 0.65f);
	private static final Color TITLE = new Color(1.0f, 0.88f, 0.6f, 1.0f);
	private static final Color NORMAL = new Color(0.92f, 0.92f, 0.92f, 1.0f);
	private static final Color GOOD = new Color(0.45f, 0.95f, 0.45f, 1.0f);
	private static final Color WARN = new Color(1.0f, 0.82f, 0.35f, 1.0f);
	private static final Color BAD = new Color(1.0f, 0.42f, 0.32f, 1.0f);
	private static final Color DIM = new Color(0.72f, 0.74f, 0.78f, 1.0f);
	/** The lines between the four views. */
	private static final Color SEPARATOR = new Color(0.12f, 0.13f, 0.15f, 1.0f);
	/** The room around the name of a view, and between it and the sides of its view, pixels. */
	private static final float NAME_PADDING = 3.0f;
	private static final float NAME_MARGIN = 6.0f;

	private final CompositingGC shapes = new CompositingGC();
	private final CompositingText text = new CompositingText("", FONT);
	private final CompositingText title = new CompositingText("", TITLE_FONT);
	private final CompositingText mono = new CompositingText(MONO_FONT, MONO_SIZE);
	/** The boxes laid out, each {@code {x0, y0, x1, y1}}: the names of the views keep out of them. */
	private final List<float[]> boxes = new ArrayList<>();
	private Vector2f builtSize;
	private List<LabText.Line> builtInfo;
	private List<LabText.Line> builtHelp;
	private boolean builtFourViews;
	private boolean released;

	/** Lay the boxes out for a view of {@code size} pixels; the help box only when {@code help} is not empty. */
	void build(final Vector2f size, final List<LabText.Line> info, final List<LabText.Line> help) {
		build(size, info, help, false);
	}

	/**
	 * Lay the boxes out as {@link #build(Vector2f, List, List)}; with {@code fourViews}, the lines between the four
	 * views ({@link LabQuad}) under them and the name of each view in a corner the boxes leave free.
	 */
	void build(final Vector2f size, final List<LabText.Line> info, final List<LabText.Line> help,
			final boolean fourViews) {
		if (this.released || size.equals(this.builtSize) && info.equals(this.builtInfo) && help.equals(this.builtHelp)
				&& fourViews == this.builtFourViews) {
			return;
		}
		this.builtSize = size;
		this.builtInfo = List.copyOf(info);
		this.builtHelp = List.copyOf(help);
		this.builtFourViews = fourViews;
		this.shapes.clear();
		this.text.clear();
		this.title.clear();
		this.mono.clear();
		this.boxes.clear();
		if (fourViews) {
			separators(size);
		}
		final float width = width(size);
		// In the four views the boxes stay in the upper quarters: they never cover the views from the front and left.
		final float bottom = fourViews ? LabQuad.lowerHeight((int) size.y()) + LabQuad.GAP + MARGIN : MARGIN;
		if (width >= 120.0f) {
			if (!info.isEmpty()) {
				box(MARGIN, size.y() - MARGIN, bottom, width, info);
			}
			if (!help.isEmpty()) {
				box(size.x() - MARGIN - width, size.y() - MARGIN, bottom, width, help);
			}
		}
		if (fourViews) {
			for (final LabQuad.Pane pane : LabQuad.Pane.values()) {
				paneName(pane, size);
			}
		}
		this.shapes.flush();
		this.text.flush();
		this.title.flush();
		this.mono.flush();
	}

	/** Width of a box in a view of {@code size} pixels. */
	static float width(final Vector2f size) {
		return Math.min(WIDTH, (size.x() - 3.0f * MARGIN) * 0.5f);
	}

	/**
	 * A box of {@code lines} whose top-left corner is {@code (x, top)}, no
	 * lower than {@code bottom}: the lines that do not fit are counted on a
	 * last line ({@code ... 12 more lines}).
	 */
	private void box(final float x, final float top, final float bottom, final float width,
			final List<LabText.Line> lines) {
		final float inner = width - 2.0f * PADDING;
		final List<LabText.Line> wrapped = new ArrayList<>();
		for (final LabText.Line line : lines) {
			final CompositingText font = fontOf(line);
			final String ascii = LabText.ascii(line.text());
			final List<String> parts = line.mono() ? LabText.wrapChars(ascii, inner, text -> font.calculateSize(text).x())
					: LabText.wrap(ascii, inner, text -> font.calculateSize(text).x());
			for (final String part : parts) {
				wrapped.add(new LabText.Line(part, line.kind(), line.mono()));
			}
		}
		final List<LabText.Line> shown = fit(wrapped, top - bottom - 2.0f * PADDING);
		float height = 2.0f * PADDING;
		for (final LabText.Line line : shown) {
			height += fontOf(line).getHeight();
		}
		this.shapes.setColor(BACK);
		this.shapes.setPos(x, top - height);
		this.shapes.rectangle(x + width, top);
		this.boxes.add(new float[] { x, top - height, x + width, top });
		float y = top - PADDING;
		for (final LabText.Line line : shown) {
			y -= fontOf(line).getHeight();
			if (!line.text().isEmpty()) {
				print(fontOf(line), line.text(), x + PADDING, y, colorOf(line.kind()));
			}
		}
	}

	/** The lines between the four views: a cross through the view. */
	private void separators(final Vector2f size) {
		final int width = (int) size.x();
		final int height = (int) size.y();
		final int left = LabQuad.leftWidth(width);
		final int lower = LabQuad.lowerHeight(height);
		this.shapes.setColor(SEPARATOR);
		this.shapes.setPos(left, 0.0f);
		this.shapes.rectangle(left + LabQuad.GAP, height);
		this.shapes.setPos(0.0f, lower);
		this.shapes.rectangle(width, lower + LabQuad.GAP);
	}

	/**
	 * The name of {@code pane} on a dark ground, in its top right corner, else in the first other corner no box
	 * covers (none: not shown).
	 */
	private void paneName(final LabQuad.Pane pane, final Vector2f size) {
		final LabQuad.Rect rect = LabQuad.rect(pane, (int) size.x(), (int) size.y());
		final String name = pane.title();
		final float textWidth = this.text.calculateSize(name).x();
		final float textHeight = this.text.getHeight();
		final float labelWidth = textWidth + 2.0f * NAME_PADDING;
		final float labelHeight = textHeight + 2.0f * NAME_PADDING;
		if (labelWidth + 2.0f * NAME_MARGIN > rect.width() || labelHeight + 2.0f * NAME_MARGIN > rect.height()) {
			return;
		}
		final float leftX = rect.x() + NAME_MARGIN;
		final float rightX = rect.x() + rect.width() - NAME_MARGIN - labelWidth;
		final float lowY = rect.y() + NAME_MARGIN;
		final float highY = rect.y() + rect.height() - NAME_MARGIN - labelHeight;
		final float[][] corners = { { rightX, highY }, { rightX, lowY }, { leftX, highY }, { leftX, lowY } };
		for (final float[] corner : corners) {
			final float x = corner[0];
			final float y = corner[1];
			if (covered(x, y, x + labelWidth, y + labelHeight)) {
				continue;
			}
			this.shapes.setColor(BACK);
			this.shapes.setPos(x, y);
			this.shapes.rectangle(x + labelWidth, y + labelHeight);
			print(this.text, name, x + NAME_PADDING, y + NAME_PADDING, TITLE);
			return;
		}
	}

	/** Whether a box laid out overlaps the rectangle from {@code (x0, y0)} to {@code (x1, y1)}. */
	private boolean covered(final float x0, final float y0, final float x1, final float y1) {
		for (final float[] box : this.boxes) {
			if (x0 < box[2] && box[0] < x1 && y0 < box[3] && box[1] < y1) {
				return true;
			}
		}
		return false;
	}

	/** The first of {@code lines} that fit in {@code room} pixels, then a line counting the others. */
	private List<LabText.Line> fit(final List<LabText.Line> lines, final float room) {
		float used = 0.0f;
		for (int i = 0; i < lines.size(); i++) {
			used += fontOf(lines.get(i)).getHeight();
			if (used > room) {
				// Room for the line that counts the others.
				final int kept = Math.max(0, i - 1);
				final List<LabText.Line> shown = new ArrayList<>(lines.subList(0, kept));
				shown.add(LabText.Line.dim("... " + (lines.size() - kept) + " more lines"));
				return shown;
			}
		}
		return lines;
	}

	private CompositingText fontOf(final LabText.Line line) {
		if (line.mono()) {
			return this.mono;
		}
		return line.kind() == LabText.Kind.TITLE ? this.title : this.text;
	}

	private static void print(final CompositingText font, final String line, final float x, final float y,
			final Color color) {
		font.setColor(SHADOW);
		font.setPos(new Vector2f(x + 1.0f, y - 1.0f));
		font.print(line);
		font.setColor(color);
		font.setPos(new Vector2f(x, y));
		font.print(line);
	}

	private static Color colorOf(final LabText.Kind kind) {
		return switch (kind) {
			case TITLE -> TITLE;
			case NORMAL -> NORMAL;
			case GOOD -> GOOD;
			case WARN -> WARN;
			case BAD -> BAD;
			case DIM -> DIM;
		};
	}

	/** Draw what {@link #build} laid out. */
	void draw() {
		if (this.released) {
			return;
		}
		this.shapes.draw(true);
		this.text.draw(true);
		this.title.draw(true);
		this.mono.draw(true);
	}

	/** Give the layers back (from any thread); nothing is built nor drawn afterwards. */
	void release() {
		if (!this.released) {
			this.released = true;
			this.shapes.release();
			this.text.release();
			this.title.release();
			this.mono.release();
		}
	}
}
