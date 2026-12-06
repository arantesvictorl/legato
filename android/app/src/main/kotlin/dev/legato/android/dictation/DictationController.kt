package dev.legato.android.dictation

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import dev.legato.android.R
import dev.legato.android.audio.AudioFocus
import dev.legato.android.audio.Recorder
import dev.legato.android.audio.RecorderException
import dev.legato.android.data.HistoryRepository
import dev.legato.android.data.Secrets
import dev.legato.android.data.SettingsStore
import dev.legato.android.engine.ApiEngine
import dev.legato.android.engine.EngineException
import dev.legato.android.engine.LocalEngine
import dev.legato.android.engine.ModelStore
import dev.legato.android.engine.title
import dev.legato.android.ui.pill.PillState
import dev.legato.core.EngineKind
import dev.legato.core.LanguageCheck
import dev.legato.core.SAMPLE_RATE
import dev.legato.core.Settings
import dev.legato.core.TextProcessor
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs a dictation from the press on the bubble to text in the field, and owns the pieces
 * that takes. Its methods are meant for the main thread; the heavy work leaves it.
 */
class DictationController(
    context: Context,
    scope: CoroutineScope,
    private val settings: SettingsStore,
    private val secrets: Secrets,
    private val history: HistoryRepository,
    private val models: ModelStore,
    private val localEngine: LocalEngine,
    private val apiEngine: ApiEngine,
    private val recorder: Recorder,
) {
    /** A short clip came out in another language. Holds what the model wrote. */
    private class Unclear(val heard: String) : Exception()

    private val context = context.applicationContext
    private val main: CoroutineScope = scope + Dispatchers.Main.immediate
    private val haptics = Haptics(context)
    private val languageId = LanguageId(context)
    private val audioFocus = AudioFocus(context)
    private val store get() = history.store

    private val pillState = MutableStateFlow<PillState>(PillState.Hidden)
    private val flying = MutableStateFlow<Set<String>>(emptySet())

    private var handsFree = false
    private var flashing = false
    private var hideJob: Job? = null
    private var working = 0
    private var workingSince = 0L
    private var workingTicker: Job? = null
    /** A failure or notice that came up during a recording, kept until the pill is free to show it. */
    private var heldFlash: Pair<PillState, Long>? = null
    /** Where the text of the recording in progress is headed. */
    private var recordingSink: TextSink? = null
    private var targetApp: String? = null

    /** What the floating indicator should show. */
    val pill: StateFlow<PillState> = pillState.asStateFlow()

    /** Loudness bars for the pill while recording: PILL_BAR_COUNT values, oldest first. */
    val levels: StateFlow<FloatArray> = recorder.levels

    /** Dictations being transcribed right now. Their history entries are not failures yet. */
    val inFlight: StateFlow<Set<String>> = flying.asStateFlow()

    val isRecording: Boolean get() = recorder.isRecording

    /**
     * The field to type into when a call does not bring its own: retries and anything
     * started without a sink. The accessibility service sets it while it is connected.
     */
    @Volatile var sink: TextSink? = null

    init {
        recorder.onLimit = { main.launch { stop() } }
        localEngine.keepLoaded = { recorder.isRecording }
    }

    /** The name the history shows for the engine these settings select. */
    fun engineName(settings: Settings): String =
        if (settings.engine == EngineKind.LOCAL) settings.localModel.title else settings.apiModel

    // Recording

    /**
     * Starts recording; text goes to [sink] (or to [DictationController.sink]) when it is done.
     * Called while already recording, it only switches between held and hands-free.
     * Returns false when it could not start (no microphone, no speech model); the pill says why.
     */
    fun start(handsFree: Boolean, sink: TextSink? = null): Boolean {
        if (recorder.isRecording) {
            this.handsFree = handsFree
            refreshPill()
            return true
        }
        val current = settings.current
        if (current.engine == EngineKind.LOCAL && !models.isDownloaded(current.localModel)) {
            // Better said now than after a minute of talking.
            flash(PillState.Failed(context.getString(R.string.dictation_model_missing), opensApp = true), 4000)
            return false
        }
        try {
            recorder.start()
        } catch (failure: RecorderException) {
            flash(
                PillState.Failed(
                    failure.message ?: context.getString(R.string.dictation_no_microphone),
                    opensApp = failure.reason == RecorderException.Reason.NO_PERMISSION,
                ),
                4000,
            )
            return false
        } catch (_: Throwable) {
            flash(PillState.Failed(context.getString(R.string.dictation_no_microphone)), 4000)
            return false
        }
        // Pauses music and the like, so it is not recorded along with the voice.
        audioFocus.request()
        this.handsFree = handsFree
        recordingSink = sink ?: this.sink
        targetApp = recordingSink?.packageName
        cancelFlash()
        if (current.haptics) haptics.tick()
        refreshPill()
        // Start loading while the user is still talking, so the wait overlaps the speech.
        if (current.engine == EngineKind.LOCAL) localEngine.warmUp(current.localModel)
        return true
    }

    /** Ends the recording and turns it into text. */
    fun stop() {
        if (!recorder.isRecording) return
        val samples = recorder.stop()
        audioFocus.abandon()
        val sink = recordingSink
        val app = targetApp
        recordingSink = null
        val current = settings.current
        if (current.haptics) haptics.tick()
        if (samples.size <= SAMPLE_RATE / 4) {
            if (!showHeldFlash()) refreshPill()
            return
        }
        if (samples.none { it != 0f }) {
            // Pure digital silence: the system kept the microphone from this app.
            // Anything held from an earlier dictation follows when this has had its time.
            flash(PillState.Failed(context.getString(R.string.dictation_no_sound)), 4000)
            return
        }
        // What an earlier dictation had to say goes up now; it outranks "working" for its time.
        showHeldFlash()
        beginWork()
        main.launch {
            val entry = try {
                // Audio goes to disk first. Whatever happens next, the dictation is not lost.
                withContext(Dispatchers.IO) {
                    store.begin(samples, engineName(current), context.getString(R.string.dictation_interrupted), app)
                }
            } catch (_: Throwable) {
                // A full disk, most likely. The samples are still in memory and no engine needs
                // the disk, so the text can still be typed; only the history goes without it.
                null
            }
            // Without an entry there is nothing to retry from, so nothing is held back for a second look.
            transcribe(samples, entry?.id, sink, insert = true, app = app, verify = entry != null)
            endWork()
        }
    }

    /** Ends the recording and throws it away. */
    fun cancel() {
        if (!recorder.isRecording) return
        recorder.cancel()
        audioFocus.abandon()
        recordingSink = null
        if (!showHeldFlash()) refreshPill()
    }

    // Transcription

    /**
     * Runs a failed dictation again and types the result. [entryId] comes from the failure the
     * pill is showing, so a tap never brings back some older dictation.
     */
    fun retry(entryId: String) {
        cancelFlash()
        rerun(entryId, insert = true)
    }

    /** Transcribes a history entry again from its audio. The text is copied, not typed. */
    fun retranscribe(entryId: String) {
        rerun(entryId, insert = false)
    }

    /** Hides a failure or a notice before its time is up. */
    fun dismiss() {
        cancelFlash()
        if (!showHeldFlash()) refreshPill()
    }

    private fun rerun(id: String, insert: Boolean) {
        if (id in flying.value) return
        beginWork()
        main.launch {
            val samples = try {
                withContext(Dispatchers.IO) { store.loadAudio(id) }
            } catch (_: Throwable) {
                null
            }
            if (samples == null) {
                endWork()
                flash(PillState.Failed(context.getString(R.string.dictation_audio_missing)), 4000)
                return@launch
            }
            val target = sink
            val app = store.entry(id)?.app ?: target?.packageName
            // Asked for by hand, so the text goes through even if it looks like the wrong language.
            transcribe(samples, id, target, insert = insert, app = app, verify = false)
            endWork()
        }
    }

    /** [id] is the history entry to keep up to date, or null when the audio could not be saved. */
    private fun transcribe(
        samples: FloatArray, id: String?, sink: TextSink?, insert: Boolean, app: String?, verify: Boolean,
    ) {
        if (id != null && id in flying.value) return
        // An unsaved dictation still counts as in flight, under a name no entry has.
        val flight = id ?: "unsaved-${SystemClock.elapsedRealtimeNanos()}"
        flying.update { it + flight }
        beginWork()
        val current = settings.current
        main.launch {
            var ended = false
            try {
                val result = withContext(Dispatchers.Default) {
                    var text = recognize(samples, current, verify)
                    if (current.cleansUp(app) && text.isNotBlank()) text = cleanUp(text, current)
                    TextProcessor.process(text, current.vocabulary, current.replacements, current.trailingSpace)
                }
                endWork()
                ended = true
                if (result.isEmpty()) {
                    if (id != null) withContext(Dispatchers.IO) { store.remove(id) }
                    flash(PillState.Notice(context.getString(R.string.dictation_not_caught)), 1600)
                    return@launch
                }
                if (id != null) {
                    withContext(Dispatchers.IO) {
                        store.complete(id, result, engineName(current))
                        store.prune(settings.current.historyLimit)
                    }
                }
                val typed = insert && sink != null && try {
                    sink.insert(result)
                } catch (_: Throwable) {
                    false
                }
                if (typed) {
                    if (id == null) {
                        flash(PillState.Notice(context.getString(R.string.dictation_not_saved)), 2500)
                    } else {
                        refreshPill()
                    }
                } else {
                    copy(result)
                    flash(PillState.Notice(context.getString(R.string.dictation_copied)), 1600)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (unclear: Unclear) {
                if (!ended) endWork()
                ended = true
                // The check can be wrong, so the miss is cheap: one tap types what was heard.
                if (id != null) record(id, context.getString(R.string.dictation_other_language, unclear.heard))
                flash(PillState.Failed(context.getString(R.string.dictation_unsure), retryId = id), 6000)
            } catch (failure: Throwable) {
                if (!ended) endWork()
                ended = true
                if (id != null) record(id, failure.message?.takeIf { it.isNotBlank() } ?: failure.javaClass.simpleName)
                val engine = failure as? EngineException
                val message = when {
                    engine != null && engine.showInPill -> engine.message
                    // "Tap to retry" would be a lie without saved audio to retry from.
                    id == null -> context.getString(R.string.dictation_not_saved)
                    else -> null
                }
                flash(
                    PillState.Failed(
                        message ?: context.getString(R.string.dictation_failed_retry),
                        retryId = id,
                        opensApp = engine?.fixedInApp == true,
                    ),
                    10_000,
                )
            } finally {
                if (!ended) endWork()
                flying.update { it - flight }
            }
        }
    }

    private suspend fun recognize(samples: FloatArray, current: Settings, verify: Boolean): String =
        when (current.engine) {
            EngineKind.LOCAL -> {
                if (!models.isDownloaded(current.localModel)) {
                    throw EngineException(
                        context.getString(R.string.dictation_model_missing), showInPill = true, fixedInApp = true,
                    )
                }
                val text = localEngine.transcribe(samples, current.localModel)
                val seconds = samples.size.toDouble() / SAMPLE_RATE
                // The model reports no confidence here, so every short clip gets the check.
                val foreign = verify && LanguageCheck.soundsLikeAnotherLanguage(
                    text, current.language, seconds, 0f, current.vocabulary,
                ) { phrase, language -> languageId.share(phrase, language) }
                if (foreign) throw Unclear(text)
                text
            }
            EngineKind.API -> apiEngine.transcribe(
                samples, current.apiBaseURL, current.apiModel, secrets.get(Secrets.API_KEY),
                current.language, current.vocabulary,
            )
        }

    /** Cleanup is a nicety: if it fails or stalls, the plain transcript goes through. */
    private suspend fun cleanUp(text: String, current: Settings): String {
        val cleaned = try {
            withTimeoutOrNull(CLEANUP_TIMEOUT_MS) {
                apiEngine.cleanUp(
                    text, current.cleanupBaseURL, current.effectiveCleanupModel, secrets.get(Secrets.CLEANUP_KEY),
                    current.cleanupPrompt,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        return cleaned ?: text
    }

    private suspend fun record(id: String, error: String) {
        try {
            withContext(Dispatchers.IO) { store.fail(id, error) }
        } catch (_: Throwable) {
        }
    }

    private fun copy(text: String) {
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.dictation_clip_label), text))
        } catch (_: Throwable) {
        }
    }

    // Pill

    private fun beginWork() {
        working += 1
        if (working != 1) return
        workingSince = SystemClock.elapsedRealtime()
        refreshPill()
        workingTicker = main.launch {
            while (true) {
                delay(500)
                refreshPill()
            }
        }
    }

    private fun endWork() {
        working = maxOf(0, working - 1)
        if (working == 0) {
            workingTicker?.cancel()
            workingTicker = null
        }
    }

    /** Shows what is true right now: recording wins over working, working over nothing. */
    private fun refreshPill() {
        if (recorder.isRecording) {
            pillState.value = PillState.Recording(handsFree)
            return
        }
        // A notice or a failure stays up for its time; the ticker must not wipe it.
        if (flashing) return
        if (working == 0) {
            pillState.value = PillState.Hidden
            return
        }
        val elapsed = (SystemClock.elapsedRealtime() - workingSince) / 1000
        val loading = settings.current.engine == EngineKind.LOCAL && localEngine.state.value == LocalEngine.State.LOADING
        val detail = when {
            loading -> context.getString(R.string.dictation_loading_model)
            elapsed >= 3 -> "${elapsed}s"
            else -> null
        }
        pillState.value = PillState.Working(detail)
    }

    private fun flash(state: PillState, millis: Long) {
        // Never cover a recording in progress: its bars and stop button matter more.
        // It is shown once the recording ends. A failure is never displaced by a mere notice.
        if (recorder.isRecording) {
            if (state is PillState.Failed || heldFlash?.first !is PillState.Failed) heldFlash = state to millis
            return
        }
        hideJob?.cancel()
        flashing = true
        pillState.value = state
        hideJob = main.launch {
            delay(millis)
            flashing = false
            if (!showHeldFlash()) refreshPill()
        }
    }

    /** Shows what [flash] had to keep back during a recording. False when there was nothing. */
    private fun showHeldFlash(): Boolean {
        val (state, millis) = heldFlash ?: return false
        if (recorder.isRecording) return false
        heldFlash = null
        flash(state, millis)
        return true
    }

    private fun cancelFlash() {
        hideJob?.cancel()
        hideJob = null
        flashing = false
    }

    private companion object {
        const val CLEANUP_TIMEOUT_MS = 8_000L
    }
}
