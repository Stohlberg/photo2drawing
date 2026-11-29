package hu.stohlberg.photo2drawing.drawing

/**
 * A technical drawing as plain geometry, in millimetres on the paper, with y pointing down
 * (like the screen, PDF and SVG). The DXF writer flips y.
 */
data class Sheet(
    val width: Double,
    val height: Double,
    val entities: List<Entity>,
    /** Drawing scale as a factor (2.0 means 2:1). */
    val scale: Double,
)

/** Line types and weights after ISO 128. */
enum class Layer(val dxfName: String, val dxfColor: Int, val widthMm: Double, val dash: DoubleArray?) {
    FRAME("FRAME", 7, 0.7, null),
    OUTLINE("OUTLINE", 7, 0.5, null),
    THIN("THIN", 8, 0.25, null),
    HIDDEN("HIDDEN", 6, 0.25, doubleArrayOf(3.0, 1.5)),
    CENTER("CENTER", 1, 0.25, doubleArrayOf(8.0, 1.5, 1.0, 1.5)),
    CUT("CUTTING_PLANE", 1, 0.7, null),
    HATCH("HATCH", 8, 0.18, null),
    DIM("DIMENSIONS", 3, 0.25, null),
    TEXT("TEXT", 7, 0.25, null),
}

enum class HAlign { START, CENTER, END }

sealed interface Entity {
    val layer: Layer
}

data class Line(val x1: Double, val y1: Double, val x2: Double, val y2: Double, override val layer: Layer) : Entity

data class Circle(val cx: Double, val cy: Double, val r: Double, override val layer: Layer) : Entity

/**
 * Text whose anchor is at the vertical middle of the letters. [rotation] is in degrees,
 * counter-clockwise as seen on the paper (90 reads bottom to top).
 * [masked] texts get a white box behind them on screen, PDF and SVG so lines don't cross them.
 */
data class Text(
    val x: Double,
    val y: Double,
    val height: Double,
    val value: String,
    val rotation: Double = 0.0,
    val align: HAlign = HAlign.CENTER,
    override val layer: Layer = Layer.TEXT,
    val masked: Boolean = false,
    val bold: Boolean = false,
) : Entity

/** A filled triangle: dimension arrowheads and section arrows. */
data class Solid(val points: List<Pair<Double, Double>>, override val layer: Layer) : Entity

/**
 * Drawing text heights are capital heights (ISO 3098); a font's size is its em, about 1.35 times
 * the capital height for the ISO lettering font.
 */
const val FONT_SIZE_PER_CAP_HEIGHT = 1.35

/** Rough text width for layout and masks, for the narrow ISO 3098 lettering. */
fun estimateTextWidth(value: String, height: Double): Double = value.length * height * 0.72
