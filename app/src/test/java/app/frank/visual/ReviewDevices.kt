package app.frank.visual

/**
 * Device matrix for the visual review pack. Every entry names one window size
 * expressed as Robolectric qualifiers, plus the width/height in dp that the
 * qualifier must produce (asserted by [assertMatchesConfiguration] so a
 * copy-pasted `@Config` string can never drift from the profile it names).
 *
 * The matrix varies width only, on purpose. The app's whole adaptive surface is
 * [app.frank.ui.LocalWidthClass] (M3 breakpoints 600/840); nothing branches on
 * window height, orientation or a folding feature, so a "long phone" renders the
 * same layout stretched and a "fold closed" is just a narrow phone. What does
 * matter and is therefore in the matrix:
 *
 * - narrow phones (320): text squeeze;
 * - a rotated phone (892x412): the MEDIUM layout on a short window, the one
 *   combination where wide chrome and little vertical space meet;
 * - a fold-open inner screen (673x840) and a compact tablet at the exact 600
 *   breakpoint, where the layout switches to MEDIUM;
 * - a tablet landscape / desktop window (1280x800), where the content caps
 *   (640/760dp) and the navigation rail carry the layout.
 *
 * A live window resize cannot be simulated with qualifiers (each qualifier is a
 * fixed sandbox); the in-place width-class switch is covered by
 * [app.frank.visual.LiveResizeTest], and real fold posture or freeform window
 * dragging stays on an emulator.
 */
enum class ReviewDevice(
    val label: String,
    val qualifiers: String,
    val widthDp: Int,
    val heightDp: Int,
) {
    PHONE_NARROW("phone-narrow", "w320dp-h600dp", 320, 600),
    PHONE_SMALL("phone-small", "w360dp-h800dp", 360, 800),
    PHONE("phone", "w412dp-h892dp", 412, 892),
    PHONE_LANDSCAPE("phone-landscape", "w892dp-h412dp", 892, 412),
    FOLD_OPEN("fold-open", "w673dp-h840dp", 673, 840),
    TABLET_PORTRAIT("tablet-portrait", "w600dp-h960dp", 600, 960),
    TABLET_DESKTOP("tablet-desktop", "w1280dp-h800dp", 1280, 800);
}
