package com.local.clearpath.data

/**
 * Fixed 16-color palette (swatches only, no labels) stored as integer index 0..15 in SQLite.
 * Every color pairs with a precomputed high-contrast foreground text color.
 */
object ClearPathPalette {

    data class Swatch(
        val fillColor: Int,
        val textColor: Int,
        val borderColor: Int
    )

    // Precomputed ARGB integers so this class has zero Android framework dependency.
    val SWATCHES: List<Swatch> = listOf(
        Swatch(0xFFEF4444.toInt(), 0xFFFFFFFF.toInt(), 0xFFB91C1C.toInt()), // 0  Red
        Swatch(0xFFF97316.toInt(), 0xFFFFFFFF.toInt(), 0xFFC2410C.toInt()), // 1  Orange
        Swatch(0xFFF59E0B.toInt(), 0xFF111827.toInt(), 0xFFB45309.toInt()), // 2  Amber
        Swatch(0xFFEAB308.toInt(), 0xFF111827.toInt(), 0xFFA16207.toInt()), // 3  Yellow
        Swatch(0xFF84CC16.toInt(), 0xFF111827.toInt(), 0xFF4D7C0F.toInt()), // 4  Lime
        Swatch(0xFF22C55E.toInt(), 0xFF052E16.toInt(), 0xFF15803D.toInt()), // 5  Green
        Swatch(0xFF10B981.toInt(), 0xFF022C22.toInt(), 0xFF047857.toInt()), // 6  Emerald
        Swatch(0xFF14B8A6.toInt(), 0xFF042F2E.toInt(), 0xFF0F766E.toInt()), // 7  Teal
        Swatch(0xFF06B6D4.toInt(), 0xFF083344.toInt(), 0xFF0E7490.toInt()), // 8  Cyan
        Swatch(0xFF0EA5E9.toInt(), 0xFFFFFFFF.toInt(), 0xFF0369A1.toInt()), // 9  Sky
        Swatch(0xFF3B82F6.toInt(), 0xFFFFFFFF.toInt(), 0xFF1D4ED8.toInt()), // 10 Blue
        Swatch(0xFF6366F1.toInt(), 0xFFFFFFFF.toInt(), 0xFF4338CA.toInt()), // 11 Indigo
        Swatch(0xFF8B5CF6.toInt(), 0xFFFFFFFF.toInt(), 0xFF6D28D9.toInt()), // 12 Violet
        Swatch(0xFFA855F7.toInt(), 0xFFFFFFFF.toInt(), 0xFF7E22CE.toInt()), // 13 Purple
        Swatch(0xFFEC4899.toInt(), 0xFFFFFFFF.toInt(), 0xFFBE185D.toInt()), // 14 Pink
        Swatch(0xFF64748B.toInt(), 0xFFFFFFFF.toInt(), 0xFF334155.toInt())  // 15 Slate
    )

    const val COUNT: Int = 16

    fun get(index: Int): Swatch = SWATCHES[index.coerceIn(0, SWATCHES.lastIndex)]
}
