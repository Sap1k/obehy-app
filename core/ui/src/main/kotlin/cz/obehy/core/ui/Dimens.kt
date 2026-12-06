package cz.obehy.core.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The spacing scale. Every gap and padding in the app is one of these; feature modules never
 * write a `.dp` number themselves (lint check ObehyRawDimension).
 */
@Immutable
data class Spacing(
    val xs: Dp = 4.dp,
    val s: Dp = 8.dp,
    val m: Dp = 12.dp,
    val l: Dp = 16.dp,
    val xl: Dp = 24.dp,
    val xxl: Dp = 32.dp,
    val xxxl: Dp = 48.dp,
)

/** Fixed sizes of recurring things. Add one here rather than sizing something in a feature. */
@Immutable
data class Sizes(
    /** A standard icon. */
    val icon: Dp = 24.dp,
    /** The round or cookie badge an icon sits in at the start of a list item. */
    val iconBadge: Dp = 48.dp,
    /** A lone illustration icon, e.g. on an empty or placeholder screen. */
    val illustration: Dp = 56.dp,
    /** The brand moment on the welcome screen and the symbol inside it. */
    val hero: Dp = 220.dp,
    val heroSymbol: Dp = 112.dp,
    /** The wordmark when it stands on its own; 40 dp is its default height in a header. */
    val logoLarge: Dp = 52.dp,
    val logo: Dp = 40.dp,
    /** The widest a column of content gets (tablets keep a readable line length). */
    val readableWidth: Dp = 560.dp,
    /** The widest a centred paragraph gets. */
    val paragraphWidth: Dp = 420.dp,
    /** An icon inside a line badge, chip or label. */
    val iconSmall: Dp = 16.dp,
    /** The proportional journey bar in a result card. */
    val journeyBar: Dp = 24.dp,
    /** The column the route line is drawn in, beside places and stops: wide enough for the badge on it. */
    val routeGutter: Dp = 24.dp,
    /** A stop on the route line, and the line's thickness. */
    val routeMarker: Dp = 12.dp,
    val routeStroke: Dp = 4.dp,
    /** A stop passed on the way, on the route line. */
    val routePassMarker: Dp = 10.dp,
    /** The badge on the route line saying how far along things are, and the icon in it. */
    val routeHere: Dp = 20.dp,
    val routeHereIcon: Dp = 12.dp,
    /** A journey's map at the head of its screen. */
    val heroMap: Dp = 320.dp,
    /** What's left of it when the content has scrolled up: still a map worth looking at. */
    val heroMapStrip: Dp = 240.dp,
    /** The widest a board's column of line badges gets. */
    val lineColumnMax: Dp = 96.dp,
    /** The widest the results stay when a journey's detail is open beside them. */
    val listPane: Dp = 400.dp,
    /** One vehicle in a train's composition, and how far a cab end slants in. */
    val coachWidth: Dp = 80.dp,
    val coachHeight: Dp = 48.dp,
    val coachCab: Dp = 14.dp,
    /** The cookie a small icon sits on, at the start of a line of information. */
    val iconCookie: Dp = 32.dp,
    /** How tall a vehicle's pill stands on a map, and how far its tip reaches beyond the pill. */
    val mapVehicle: Dp = 22.dp,
    val mapVehicleTip: Dp = 8.dp,
    /** A vehicle as a dot on a live map zoomed out, and its rim. */
    val mapVehicleDot: Dp = 4.dp,
    val mapVehicleDotRim: Dp = 1.dp,
    /** A stop of the open trip on a live map, and its rim. */
    val mapStop: Dp = 4.dp,
    val mapStopRim: Dp = 2.dp,
    /** Any other stop: a small sign with its mode's glyph. */
    val mapStopSign: Dp = 16.dp,
    val mapStopGlyph: Dp = 11.dp,
    /** How far round a small mark on a live map a tap still finds it. */
    val mapTapSlop: Dp = 16.dp,
    /** The selected trip's path on a live map, and the casing round it. */
    val mapPath: Dp = 4.dp,
    val mapPathCasing: Dp = 7.dp,
    /** How far a vehicle's heading arrow sits from its middle, and how big it is. */
    val mapHeading: Dp = 40.dp,
    /** Where you are on a live map: a dot, its rim, and the soft halo round it. */
    val mapMe: Dp = 7.dp,
    val mapMeRim: Dp = 3.dp,
    val mapMeHalo: Dp = 18.dp,
    /** A sheet's grip on a live map. */
    val mapGripWidth: Dp = 32.dp,
    val mapGripHeight: Dp = 4.dp,
    /** How much of a live map the vehicle sheet covers when it only peeks: its head and the stops around the vehicle. */
    val mapSheetPeek: Dp = 340.dp,
    /** A day of a delay history, as a cell of its calendar. */
    val historyDay: Dp = 44.dp,
    /** The ring round the day picked. */
    val historyRing: Dp = 2.dp,
    /** A delay history's chart of days, and of the stops along the way. */
    val historyChart: Dp = 112.dp,
    val historyProfile: Dp = 88.dp,
    /** A bar of the days' chart at its widest, and the least of one there is to see. */
    val historyBarWidth: Dp = 18.dp,
    val historyBarLeast: Dp = 3.dp,
    /** A stop's bar in a delay history. */
    val historyStopBar: Dp = 96.dp,
    val historyStopBarHeight: Dp = 8.dp,
    /** A delay's own column in a delay history's rows. */
    val historyDelayColumn: Dp = 64.dp,
)

private const val HALF_LIGHT = 0.5f

internal val LocalSpacing = staticCompositionLocalOf { Spacing() }
internal val LocalSizes = staticCompositionLocalOf { Sizes() }

/** The Oběhy tokens on top of [androidx.compose.material3.MaterialTheme]: read them like `ObehyTheme.spacing.l`. */
object ObehyTheme {
    /**
     * What a card lies on, so it stands off the page in both themes. Material's lowest container is
     * the brightest on light but sinks below the page on dark.
     */
    val cardColor: Color
        @Composable @ReadOnlyComposable
        get() =
            MaterialTheme.colorScheme.run {
                if (surface.luminance() < HALF_LIGHT) surfaceContainerHigh else surfaceContainerLowest
            }

    val spacing: Spacing
        @Composable @ReadOnlyComposable
        get() = LocalSpacing.current

    val sizes: Sizes
        @Composable @ReadOnlyComposable
        get() = LocalSizes.current
}
