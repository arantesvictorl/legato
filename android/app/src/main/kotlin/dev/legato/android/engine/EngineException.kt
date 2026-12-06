package dev.legato.android.engine

/**
 * A failure with a message meant for the user. [showInPill] marks the ones short and clear
 * enough to stand in the pill by themselves, such as a model that was never downloaded.
 * [fixedInApp] marks the ones a retry cannot cure, because a setting has to change first.
 */
class EngineException(
    message: String,
    val showInPill: Boolean = false,
    val fixedInApp: Boolean = false,
    cause: Throwable? = null,
) : Exception(message, cause)
