package dev.legato.android.ui.pill

/** How many level bars the pill shows while recording. */
const val PILL_BAR_COUNT = 9

/** What the floating indicator is showing. */
sealed interface PillState {
    data object Hidden : PillState
    data class Recording(val handsFree: Boolean) : PillState
    data class Working(val detail: String?) : PillState
    /**
     * [retryId] is the history entry a tap runs again; null when there is nothing to retry.
     * [opensApp] marks a failure that is fixed in Legato's settings, not by trying again.
     */
    data class Failed(val message: String, val retryId: String? = null, val opensApp: Boolean = false) : PillState
    data class Notice(val message: String) : PillState
}
