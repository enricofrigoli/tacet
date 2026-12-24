package app.tacet.chat.formula

/** One part of a mathematical formula. [parseFormula] makes it from LaTeX, and [FormulaLayout] gives it a shape. */
sealed interface Formula {

    /** A letter, number or sign. [plain] replaces a sign that the phone's fonts lack. */
    data class Symbol(
        val text: String,
        val kind: Kind = Kind.ORDINARY,
        val face: Face = Face.UPRIGHT,
        val plain: String? = null,
    ) : Formula

    data class Row(val parts: List<Formula>) : Formula

    /** [isLarge] is null when the surroundings decide. Without a line, it is one of two numbers in brackets. */
    data class Fraction(
        val top: Formula,
        val bottom: Formula,
        val hasLine: Boolean = true,
        val isLarge: Boolean? = null,
    ) : Formula

    data class Root(val content: Formula, val degree: Formula? = null) : Formula

    /** Small text to the right of [base]. An operator with limits gets it above and below instead. */
    data class Scripts(val base: Formula?, val below: Formula? = null, val above: Formula? = null) : Formula

    /** Small text exactly above and below [base]. */
    data class Stack(val base: Formula, val above: Formula? = null, val below: Formula? = null) : Formula

    /** A sum, an integral or a word such as "lim". */
    data class Operator(val text: String, val isWord: Boolean, val hasLimits: Boolean) : Formula

    /** Brackets that grow with their content. There is a [separators] entry between two neighbouring [parts]. */
    data class Fence(
        val left: String,
        val parts: List<Formula>,
        val right: String,
        val separators: List<String> = emptyList(),
    ) : Formula

    /** A bracket with a fixed height, which is a multiple of the font size. */
    data class Bracket(val text: String, val height: Float, val kind: Kind) : Formula

    data class Marked(val content: Formula, val mark: Mark) : Formula

    /** [gaps] are the spaces between the columns, as multiples of the font size. */
    data class Grid(
        val rows: List<List<Formula>>,
        val sides: List<Side>,
        val gaps: List<Float>,
        val look: Look = Look.NORMAL,
    ) : Formula {
        enum class Side { START, CENTER, END }

        /** [LARGE] gives every cell the room of a formula of its own. */
        enum class Look { SMALL, NORMAL, LARGE }
    }

    /** An arrow that is as long as the text above and below it. */
    data class Arrow(val above: Formula?, val below: Formula?, val pointsLeft: Boolean) : Formula

    /** As a multiple of the font size. It can be negative. */
    data class Space(val width: Float) : Formula

    data class Frame(val content: Formula) : Formula

    /** What a sign does in a formula. This decides how much space it gets. */
    enum class Kind { ORDINARY, OPERATOR, BINARY, RELATION, OPEN, CLOSE, COMMA, INNER }

    enum class Face { ITALIC, UPRIGHT, BOLD, BOLD_ITALIC, SANS, MONO }

    enum class Mark {
        HAT, WIDE_HAT, TILDE, WIDE_TILDE, BAR, OVERLINE, UNDERLINE, VECTOR, WIDE_ARROW, DOT, TWO_DOTS,
        OVERBRACE, UNDERBRACE, CANCEL,
    }
}
