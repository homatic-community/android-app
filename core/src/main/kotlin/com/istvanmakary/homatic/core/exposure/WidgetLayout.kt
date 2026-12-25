package com.istvanmakary.homatic.core.exposure

/** The widget's size class from the cell it is placed in (iOS `WidgetFamily` small / medium / large). */
enum class WidgetSize {
    Small, Medium, Large;

    companion object {
        /** Typical launcher cells: 2×2 ≈ 110–170 dp, 4×2 ≈ 250×110, 4×4 ≈ 250×250. */
        fun of(widthDp: Float, heightDp: Float): WidgetSize = when {
            widthDp < 200 -> Small
            heightDp < 200 -> Medium
            else -> Large
        }
    }
}

enum class WidgetKind { Switches, State, States }

/** How many entities a widget shows per size, and how many the picker lets the user choose. */
object WidgetCapacity {
    fun switches(size: WidgetSize): Int = when (size) { WidgetSize.Small -> 1; WidgetSize.Medium -> 4; WidgetSize.Large -> 8 }
    fun states(size: WidgetSize): Int = when (size) { WidgetSize.Small -> 2; WidgetSize.Medium -> 4; WidgetSize.Large -> 8 }

    fun shown(kind: WidgetKind, size: WidgetSize): Int = when (kind) {
        WidgetKind.Switches -> switches(size)
        WidgetKind.State -> 1
        WidgetKind.States -> states(size)
    }

    /** The most a picker keeps (the largest size). */
    fun maxPicked(kind: WidgetKind): Int = shown(kind, WidgetSize.Large)

    /** Which entities a kind of widget offers (null: every exposed one, sensors first). */
    fun domains(kind: WidgetKind): Set<String>? = when (kind) {
        WidgetKind.Switches -> WidgetDomains.toggles + WidgetDomains.actions
        else -> null
    }
}
