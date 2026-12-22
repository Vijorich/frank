package app.frank.ui

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import app.frank.R

val rubikFontFamily: FontFamily = FontFamily(
    Font(R.font.rubik, FontWeight.Normal, variationSettings = rubikVariation(400)),
    Font(R.font.rubik, FontWeight.Medium, variationSettings = rubikVariation(500)),
    Font(R.font.rubik, FontWeight.SemiBold, variationSettings = rubikVariation(600)),
    Font(R.font.rubik, FontWeight.Bold, variationSettings = rubikVariation(700)),
    Font(R.font.rubik, FontWeight.ExtraBold, variationSettings = rubikVariation(800)),
    Font(R.font.rubik, FontWeight.Black, variationSettings = rubikVariation(900)),
    Font(R.font.rubik_italic, FontWeight.Normal, FontStyle.Italic, variationSettings = rubikVariation(400)),
    Font(R.font.rubik_italic, FontWeight.Medium, FontStyle.Italic, variationSettings = rubikVariation(500)),
    Font(R.font.rubik_italic, FontWeight.SemiBold, FontStyle.Italic, variationSettings = rubikVariation(600)),
    Font(R.font.rubik_italic, FontWeight.Bold, FontStyle.Italic, variationSettings = rubikVariation(700)),
    Font(R.font.rubik_italic, FontWeight.ExtraBold, FontStyle.Italic, variationSettings = rubikVariation(800)),
    Font(R.font.rubik_italic, FontWeight.Black, FontStyle.Italic, variationSettings = rubikVariation(900)),
)

fun appFontFamily(useSystemFont: Boolean): FontFamily =
    if (useSystemFont) FontFamily.Default else rubikFontFamily

internal fun rubikVariation(weight: Int): FontVariation.Settings =
    FontVariation.Settings(FontVariation.weight(weight))

fun buildTypography(family: FontFamily): Typography {
    val base = Typography()
    fun restyle(style: TextStyle, weight: FontWeight? = null) = style.copy(
        fontFamily = family,
        fontWeight = weight ?: style.fontWeight,
    )
    return Typography(
        displayLarge = restyle(base.displayLarge, FontWeight.W400),
        displayMedium = restyle(base.displayMedium, FontWeight.W400),
        displaySmall = restyle(base.displaySmall, FontWeight.W400),
        headlineLarge = restyle(base.headlineLarge, FontWeight.W400),
        headlineMedium = restyle(base.headlineMedium, FontWeight.W400),
        headlineSmall = restyle(base.headlineSmall, FontWeight.W400),
        titleLarge = restyle(base.titleLarge, FontWeight.W400),
        titleMedium = restyle(base.titleMedium, FontWeight.W500),
        titleSmall = restyle(base.titleSmall, FontWeight.W500),
        bodyLarge = restyle(base.bodyLarge, FontWeight.W400),
        bodyMedium = restyle(base.bodyMedium, FontWeight.W400),
        bodySmall = restyle(base.bodySmall, FontWeight.W400),
        labelLarge = restyle(base.labelLarge, FontWeight.W500),
        labelMedium = restyle(base.labelMedium, FontWeight.W500),
        labelSmall = restyle(base.labelSmall, FontWeight.W500),
        displayLargeEmphasized = restyle(base.displayLargeEmphasized),
        displayMediumEmphasized = restyle(base.displayMediumEmphasized),
        displaySmallEmphasized = restyle(base.displaySmallEmphasized),
        headlineLargeEmphasized = restyle(base.headlineLargeEmphasized),
        headlineMediumEmphasized = restyle(base.headlineMediumEmphasized),
        headlineSmallEmphasized = restyle(base.headlineSmallEmphasized),
        titleLargeEmphasized = restyle(base.titleLargeEmphasized),
        titleMediumEmphasized = restyle(base.titleMediumEmphasized),
        titleSmallEmphasized = restyle(base.titleSmallEmphasized),
        bodyLargeEmphasized = restyle(base.bodyLargeEmphasized),
        bodyMediumEmphasized = restyle(base.bodyMediumEmphasized),
        bodySmallEmphasized = restyle(base.bodySmallEmphasized),
        labelLargeEmphasized = restyle(base.labelLargeEmphasized),
        labelMediumEmphasized = restyle(base.labelMediumEmphasized),
        labelSmallEmphasized = restyle(base.labelSmallEmphasized),
    )
}

/** Tabular-numeral (`tnum`) metric styles built on M3 Expressive [Typography] tokens.
 *  Everything here resolves from [MaterialTheme.typography] at the call site so dynamic
 *  font scaling and the font-family preference keep applying.
 *
 *  The bundled Rubik variable font (wght 300-900) ships these optional OpenType
 *  features: `tnum`/`pnum` (tabular/proportional figures; proportional is the
 *  default), `zero` (slashed zero), `frac`/`numr`/`dnom`, `ordn`, `sups`/`subs`/
 *  `sinf`, `case`, `liga`/`dlig`; `kern`, `mark`, `mkmk`, `locl` and `rvrn` are
 *  applied automatically by the shaper. Only `tnum` is used deliberately: figures
 *  that change in place or stack in columns must not shift their neighbours.
 *  `zero` stays off (no 0/O misreading has come up and the slashed form changes
 *  the numeral voice), and the fraction/ordinal/superscript/caps features have no
 *  use sites in this app. Prose keeps Rubik's default proportional figures, which
 *  read better in running text. The system-font fallback (Roboto) also carries
 *  `tnum`, so the preference degrades nowhere. */
object FrankTextStyles {

    /** The one way a tabular variant of any type token is made: every digit gets
     *  the same advance, so a value that ticks, animates or stacks in a column
     *  never moves its neighbours. Reach for this whenever a number changes in
     *  place or aligns with numbers above/below it; sentences and labels whose
     *  numbers only ever appear once stay proportional. */
    fun tabular(style: TextStyle): TextStyle = style.copy(fontFeatureSettings = "tnum")

    /** The big tabular hero number for dashboard calories and analytics. Top of
     *  the scale: the emphasized display step, so the hero reads as the page's
     *  primary datum at a glance. Measurements now shares this display step, so
     *  displayLargeEmphasized is no longer exclusive to the two product heroes. */
    fun heroNumber(typography: Typography): TextStyle = tabular(typography.displayLargeEmphasized)

    /** The current measurement value on the Measurements screen. Top of the scale:
     *  the emphasized display step (57sp) so the value ties the two product heroes
     *  in size and reads as the screen's primary datum. The weight is SemiBold 600
     *  and the style is italic, both deliberate app decisions (M3 caps display-size
     *  emphasis at Medium, and italic is not an M3 type role); the italic uses the
     *  bundled Rubik Italic face rather than a synthetic skew. Tabular figures keep
     *  the value from shifting its neighbours when it changes in place. */
    fun measurementValue(typography: Typography): TextStyle =
        tabular(
            typography.displayLargeEmphasized.copy(
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Italic,
            )
        )

    /** The datum a list row exists to show (meal kcal, weigh-in, measurement). Same
     *  size as the row headline, so a value never reads dimmer than its own label. */
    fun rowValue(typography: Typography): TextStyle = tabular(typography.bodyLargeEmphasized)

    /** Tabular value text inside chat-widget tiles and rings; the widgets' one
     *  emphasized numeric label (replaces ad-hoc bold on raw label styles). In the
     *  titleLarge band: DESIGN.md's secondary-metric sizes — a widget headline
     *  number must contrast with its labelSmall captions, not match them. */
    fun widgetValue(typography: Typography): TextStyle = tabular(typography.titleLargeEmphasized)

    /** Tabular number centered inside a progress ring (dashboard calorie %). One
     *  band below [heroNumber] — the ring's diameter, not the panel, caps it — and
     *  one above [widgetValue], so the ring's primary figure still outranks any
     *  tile value beside it. */
    fun ringValue(typography: Typography): TextStyle = tabular(typography.displaySmallEmphasized)

    /** Tabular small caption/meta text under an emphasized value: widget tiles,
     *  chart axes, and hero-panel captions (shopping progress, recipe meta). */
    fun widgetMeta(typography: Typography): TextStyle = tabular(typography.labelSmall)

    /** The diary's rolling date line: every digit shares one advance, so a
     *  character the odometer roll replaces never changes its cell width and
     *  the rest of the line holds still mid-roll. Rubik's proportional default
     *  figures make "1" measurably narrower than "8", which reads as the line
     *  jumping while a day flips. */
    fun dateRoll(typography: Typography): TextStyle = tabular(typography.titleMedium)

    /** Emphasized-on-selected (M3's selection rule): the style's weight rises
     *  exactly one emphasis step (Regular to Medium, Medium to Bold) while
     *  [selected] holds. The size never changes. */
    @Composable
    fun selectionEmphasis(selected: Boolean, style: TextStyle = LocalTextStyle.current): TextStyle {
        val base = (style.fontWeight ?: FontWeight.Normal).weight
        return style.copy(fontWeight = FontWeight(selectionEmphasisWeight(base, selected)))
    }

    /** Animated selection emphasis: [weight] is interpolated through the bundled
     *  Rubik variable font's `wght` axis via a cached single-weight family. The
     *  family cache is quantized to [SelectionEmphasisWeightStep] so the first
     *  sweep creates a bounded set of typefaces (the weight axis is blocking to
     *  resolve; later sweeps reuse the cache). System-font fallback keeps the
     *  discrete [FontWeight] step. */
    @Composable
    fun selectionEmphasisWeight(weight: Int, style: TextStyle = LocalTextStyle.current): TextStyle {
        val italic = style.fontStyle == FontStyle.Italic
        return if (style.fontFamily == rubikFontFamily) {
            style.copy(
                fontFamily = rubikWeightFamily(weight, italic),
                fontWeight = FontWeight(weight),
                fontSynthesis = FontSynthesis.None,
            )
        } else {
            style.copy(fontWeight = FontWeight(weight))
        }
    }
}

/** The one emphasis step: Regular/Medium to Medium/Bold. */
internal fun selectionEmphasisWeight(baseWeight: Int, selected: Boolean): Int {
    val emphasized = if (baseWeight <= 400) 500 else 700
    return if (selected) emphasized else baseWeight
}

internal const val SelectionEmphasisWeightStep = 10

private val rubikWeightFamilies = mutableMapOf<Pair<Int, Boolean>, FontFamily>()

/** Single-weight Rubik family for continuous variable-axis interpolation;
 *  cached per quantized weight and italic flag. */
internal fun rubikWeightFamily(weight: Int, italic: Boolean): FontFamily =
    rubikWeightFamilies.getOrPut(weight to italic) {
        val style = if (italic) FontStyle.Italic else FontStyle.Normal
        val res = if (italic) R.font.rubik_italic else R.font.rubik
        FontFamily(
            Font(
                res,
                FontWeight(weight),
                style,
                variationSettings = rubikVariation(weight),
            ),
        )
    }
