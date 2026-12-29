package app.murinelauncher.widget.search

import android.content.Context
import com.android.launcher3.R

/**
 * Vertical placement options for the floating search capsule on the home screen.
 */
enum class QsbHomePosition(
    val displayNameRes: Int,
    val summaryRes: Int,
    val iconRes: Int
) {
    BELOW_ICONS(
        displayNameRes = R.string.qsb_home_position_below_icons,
        summaryRes = R.string.qsb_home_position_below_icons_summary,
        iconRes = R.drawable.ic_allapps_search
    ),
    ABOVE_ICONS(
        displayNameRes = R.string.qsb_home_position_above_icons,
        summaryRes = R.string.qsb_home_position_above_icons_summary,
        iconRes = R.drawable.ic_allapps_search
    ),
    TOP(
        displayNameRes = R.string.qsb_home_position_top,
        summaryRes = R.string.qsb_home_position_top_summary,
        iconRes = R.drawable.ic_allapps_search
    );

    fun getDisplayName(context: Context): String = context.getString(displayNameRes)
    fun getSummary(context: Context): String = context.getString(summaryRes)
}
