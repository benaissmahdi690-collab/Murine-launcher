package app.murinelauncher.widget.search

import android.content.Context
import com.android.launcher3.R

/**
 * Visual style modes for the floating search capsule in both the app drawer and home screen.
 */
enum class QsbCapsuleStyle(
    val displayNameRes: Int,
    val summaryRes: Int,
    val iconRes: Int
) {
    GLASS(
        displayNameRes = R.string.qsb_capsule_style_glass,
        summaryRes = R.string.qsb_capsule_style_glass_summary,
        iconRes = R.drawable.ic_allapps_search
    ),
    FROSTED(
        displayNameRes = R.string.qsb_capsule_style_frosted,
        summaryRes = R.string.qsb_capsule_style_frosted_summary,
        iconRes = R.drawable.ic_allapps_search
    ),
    MATERIAL(
        displayNameRes = R.string.qsb_capsule_style_material,
        summaryRes = R.string.qsb_capsule_style_material_summary,
        iconRes = R.drawable.ic_allapps_search
    );

    fun getDisplayName(context: Context): String = context.getString(displayNameRes)
    fun getSummary(context: Context): String = context.getString(summaryRes)
}
