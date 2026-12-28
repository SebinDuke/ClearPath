package com.local.clearpath.ui

import android.content.Context
import com.local.clearpath.R

/** Lightweight wrapper over day/night resource colors (follows system Light/Dark theme). */
class ThemeColors(context: Context) {
    val bg: Int = context.getColor(R.color.cp_bg)
    val surface: Int = context.getColor(R.color.cp_surface)
    val surfaceAlt: Int = context.getColor(R.color.cp_surface_alt)
    val textPrimary: Int = context.getColor(R.color.cp_text_primary)
    val textSecondary: Int = context.getColor(R.color.cp_text_secondary)
    val divider: Int = context.getColor(R.color.cp_divider)
    val accent: Int = context.getColor(R.color.cp_accent)
    val nowLine: Int = context.getColor(R.color.cp_now_line)
}
