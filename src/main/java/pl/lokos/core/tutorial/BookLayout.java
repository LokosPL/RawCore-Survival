package pl.lokos.core.tutorial;

/**
 * Geometry of the reading scene. The first block mirrors {@code tools/resourcepack/book_layout.py} (checked by
 * {@code test_book_layout.py}); the resource-pack models are built with the same numbers.
 *
 * <p>Table frame: origin = centre of the table top, +x to the reader's right, +y up, +z towards the reader.
 * Plane frame (book, stand, text, buttons): origin = middle of the spine at page-top level, x right, y up, z out of the
 * page; it sits at {@link #PLANE_CENTRE} and leans back by {@link #TILT_DEG}. Lengths are in blocks.
 */
final class BookLayout {
    // ---- mirrored in book_layout.py --------------------------------------------------------------------------------
    static final double DIST = 1.30;
    static final double EYE_ABOVE = 0.90;
    static final double TILT_DEG = 24.0;
    static final double PAGE_W = 0.74;
    static final double PAGE_H = 1.06;
    static final double[] PLANE_CENTRE = {0.0, 0.66, -0.12};
    static final double TEXT_MARGIN = 0.07;
    /** Layout units per design pixel of the book typefaces (a unit is one font pixel of a text display). */
    static final int UNIT = 1;
    static final int RULER_PX = 124;
    static final double PX = 0.025;
    /** Height of a one-line text display in units (a Minecraft constant, not a choice). */
    static final int BOX_PX = 9;
    static final double TEXT_W = PAGE_W - 2 * TEXT_MARGIN;
    static final double TEXT_SCALE = TEXT_W / (RULER_PX * PX);
    static final double TITLE_SCALE = TEXT_SCALE * 1.5;
    static final int LINE_PX = 9;
    static final int BODY_LINES = 15;
    static final double TITLE_TOP = PAGE_H / 2 - 0.085;
    static final double BODY_TOP = PAGE_H / 2 - 0.255;
    static final double FOLIO_Y = -PAGE_H / 2 + 0.07;
    static final double TEXT_Z = 0.006;
    static final double BACKDROP_Z = -1.55;
    static final double BACKDROP_Y = 1.15;
    static final double BACKDROP_SCALE = 3.4;
    static final double[] CANDLE_POS = {-0.88, 0.0, 0.05};
    static final double[] INKWELL_POS = {0.86, 0.0, 0.10};
    static final double CANDLE_SCALE = 0.62;
    static final double INKWELL_SCALE = 0.62;

    // ---- Java only -------------------------------------------------------------------------------------------------
    /** Widest text line in units; a few units below {@link #RULER_PX} so rounding never overflows the page. */
    static final float LINE_LIMIT_PX = 121f;
    /** Height of one body line in blocks. */
    static final double LINE_H = LINE_PX * PX * TEXT_SCALE;
    /** Height of the one-line text display of a body line in blocks (it is smaller than {@link #LINE_H}). */
    static final double BOX_H = BOX_PX * PX * TEXT_SCALE;
    /** Blocks per unit at body scale. */
    static final double BODY_PX = PX * TEXT_SCALE;
    /** Left edge of the text column of the left / right page (plane frame x). */
    static final double LEFT_TEXT_X = -PAGE_W + TEXT_MARGIN;
    static final double RIGHT_TEXT_X = TEXT_MARGIN;
    /** Text sits this far above a flat page; on the turning leaf it sits above its front/back face. */
    static final double LEAF_TEXT_Z = 0.0075 + 0.004;
    /** Closed-book hinge sits at the middle of the visible book, so the whole book is shifted by half a page. */
    static final double CLOSED_SHIFT = PAGE_W / 2;
    /** Spine thickness: open (squashed) versus closed (full), model z-extent is 3.3 units. */
    static final double SPINE_OPEN_FACTOR = 0.45 / 3.3;

    // buttons (plane frame)
    static final double BUTTON_Y = -PAGE_H / 2 - 0.085;
    static final double ARROW_X = 0.40;
    static final double ARROW_SCALE = 0.5;
    static final double SEAL_SCALE = 0.5;
    static final double TAB_SCALE = 0.6;
    static final double TAB_X = PAGE_W + 0.06;
    static final double TAB_PITCH = 0.19;
    static final double TAB_HALF_H = 0.075;
    static final int TABS = 5;

    private BookLayout() {}

    static double tabY(int i) {
        return (TABS - 1) / 2.0 * TAB_PITCH - i * TAB_PITCH;
    }
}
