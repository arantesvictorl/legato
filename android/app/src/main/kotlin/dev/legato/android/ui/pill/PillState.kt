package dev.legato.android.ui.pill

/** How many level bars the pill shows while recording. */
const val PILL_BAR_COUNT = 9

/** What the floating indicator is showing. */
sealed interface PillState {
    data object Hidden : PillState
    data class Recording(val handsFree: Boolean) : PillState
    data class Working(val detail: String?) : PillState
    data class Failed(val message: String) : PillState
    data class Notice(val message: String) : PillState
}
