package app.frank.ui

import androidx.compose.material3.ListItemDefaults
import androidx.compose.ui.unit.dp

object Dimens {
    val space2 = 2.dp
    val space4 = 4.dp
    val space8 = 8.dp
    val space12 = 12.dp
    val space16 = 16.dp

    /** Callout/panel inset inside the 24/28dp container classes (DESIGN.md's
     *  padding-by-radius band for those tiers). */
    val space20 = 20.dp

    val space24 = 24.dp
    val space32 = 32.dp
    val space64 = 64.dp

    val contentMaxWidth = 640.dp
    val formContentMaxWidth = 480.dp
    val contentListMaxWidth = 760.dp
    /** Two-column settings/list layouts need a column near the compact reading width. */
    val expandedContentMaxWidth = 840.dp
    val bubbleCompactMax = 320.dp
    val bubbleExpandedMax = 480.dp

    val iconSmall = 16.dp
    val iconRow = 20.dp
    val iconMedium = 24.dp
    val iconLarge = 32.dp
    val avatarRow = 40.dp
    /** M3 expressive list leading image/video. */
    val leadingImage = 56.dp
    val photoThumbSize = 64.dp
    val photoCarouselMaxHeight = 256.dp
    val recipePhotoSize = 80.dp
    val recipeImageSize = 96.dp

    val statusDotSize = 8.dp
    val checkIconSize = 20.dp
    val progressIndicatorSize = 40.dp

    /** M3 minimum interactive target: the trailing action box, drag handles, composer slots. */
    val touchTarget = 48.dp

    /** Ruler picker geometry. */
    val rulerTickSpacing = 24.dp
    val rulerHeight = 64.dp
    val rulerMinorTickLength = 8.dp
    val rulerMajorTickLength = 16.dp
    val rulerMarkerLength = 28.dp
    val rulerMinorStrokeWidth = 1.dp
    val rulerMajorStrokeWidth = 2.dp
    val rulerMarkerStrokeWidth = 3.dp
    val rulerTrackStrokeWidth = 1.dp
    val rulerEdgeFadeWidth = 40.dp

    /** Health zone strip (ZoneStripRow) geometry. */
    val zoneStripBarHeight = 28.dp
    val zoneStripTrackHeight = 10.dp
    val zoneStripMarkerRadius = 8.dp
    val zoneStripMarkerHoleRadius = 3.dp

    val searchBarHeight = 56.dp

    /** M3 search settles from its 24dp rest margin to 12dp when focused. */
    val searchBarFocusedMargin = 12.dp

    /** Scroll cap for the provider/model picker inside onboarding. */
    val modelListMaxHeight = 320.dp

    /** Scroll tolerance for the chat transcript's bottom-follow state. */
    val chatAtBottomTolerance = 48.dp
    val heroRingSize = 120.dp
    val emptyStateIconSize = 36.dp
    val emptyStatePlateSize = 72.dp

    val chartRingSize = 96.dp
    val chartRingStroke = 10.dp
    val chartTrackHeight = 6.dp
    val chartAreaHeight = 120.dp
    val chartBodyHeight = 160.dp

    val memoryEditorMinHeight = 160.dp

    /** Scroll cap for picker lists inside dialogs (timezones, etc.). */
    val dialogListMaxHeight = 480.dp

    /** M3 basic-dialog container width cap (min 280dp): the widest dialog
     *  surfaces read as dialogs, not as loose floating panels. */
    val dialogMaxWidth = 560.dp

    /** Text-field sizes (`AppTextFieldSize`): M3 standard and project multiline. */
    val fieldHeightStandard = 56.dp
    val fieldHeightMultiline = 96.dp

    /** M3 segmented-list heights: one-line 56dp, two-line 72dp. The tallest
     *  element inside the item still decides its final height. */
    val listItemTwoLineMinHeight = 72.dp

    /** The seam between segments of one merged list: M3's `SegmentedGap`, so the
     *  stack geometry comes from the component, never from a local value. */
    val stackedListGap = ListItemDefaults.SegmentedGap

    /** Photo/media tile corner (chat carousel, gallery tiles): its own role so a
     *  media resize never rides a spacing token, and retuning spacing cannot
     *  retune media. */
    val radiusMedia = 16.dp

    /** Corner of a list row's leading image at [leadingImage]: a packshot keeps a
     *  small corner instead of the circular crop `ExpressiveLeadingPlate` gives a
     *  person/entity avatar (M3 list guidance: circular for a person or entity,
     *  square/rectangular for a product). */
    val radiusListItemImage = 8.dp

    /** M3 menu item end corners (`CornerMedium`, 12). First and last rows of a menu
     *  group round their outer ends at this value; a lone row is both first and
     *  last, so it carries the full rounding instead of the library's 4dp
     *  standalone shape. */
    val radiusMenuLoneItem = 12.dp

    /** Stacked-card corner language for hub tiles and editor panels. */
    val radiusStackedOuter = 28.dp

    /** Concentric corner for a child inset 20dp inside a stacked panel: 28 − 20 = 8
     *  (EditorPanel photo tiles, fields nested in stacked-card rows). */
    val radiusPanelContent = 8.dp

    /** Vertical rhythm for a floating section title above independent cards/tiles. */
    val sectionHeaderTop = 24.dp

    /** Visible air between a floating section title and the collection it names. */
    val sectionHeaderGap = 8.dp

    /** Gap between the in-card header of a titled stacked group and its first row.
     *  Matches [stackedListGap]: the header is the first segment of the same merged card. */
    val titledGroupHeaderGap = stackedListGap

    /** Non-interactive header segment of a titled stacked group. */
    val titledGroupHeaderMinHeight = 40.dp

    /** Health dashboard tiles: primary (wide) and secondary minimum heights. */
    val hubTilePrimaryMinHeight = 120.dp
    val hubTileSecondaryMinHeight = 104.dp

    /** Seam between dashboard tiles in one section. */
    val hubTileGap = 8.dp

    val radiusSurface = 32.dp

    /** Frank's inline callout class. Apply it directly to custom callouts; remapping
     *  M3 `shapes.large` would also change menus, FABs, and navigation drawers. */
    val radiusCallout = 24.dp

    /** Decorative plate behind empty-state icons: shares [radiusCallout]'s 24 so it
     *  stays inside the 24/28/32 container family instead of inventing its own. */
    val radiusPlate = 24.dp

    /** Chat composer capsule. Matches radiusSurface numerically but is its own
     *  role: retuning surface cards must not retune the composer, and vice versa. */
    val radiusComposer = 32.dp

    val scrollFabClearance = 96.dp

    val dirtySaveBarClearance = 96.dp
}
