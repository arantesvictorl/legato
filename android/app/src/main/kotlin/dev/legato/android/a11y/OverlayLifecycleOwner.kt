package dev.legato.android.a11y

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner

/**
 * Compose refuses to run in a view tree without a lifecycle and a saved-state registry.
 * An activity brings both; a window added by a service has to bring its own.
 * One owner per overlay window: once destroyed it cannot be started again.
 */
internal class OverlayLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    private var started = false

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    /** Call on the main thread before the view is attached. */
    fun start() {
        if (started) return
        started = true
        // The registry must be restored while the lifecycle is still in its initial state.
        savedState.performAttach()
        savedState.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        // A lifecycle that never started cannot be destroyed.
        if (!started || registry.currentState == Lifecycle.State.DESTROYED) return
        registry.currentState = Lifecycle.State.DESTROYED
    }
}
