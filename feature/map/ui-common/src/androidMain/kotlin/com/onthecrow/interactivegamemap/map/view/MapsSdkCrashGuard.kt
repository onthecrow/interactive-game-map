package com.onthecrow.interactivegamemap.map.view

import android.os.Looper
import com.onthecrow.interactivegamemap.analytics.CrashReporter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet

// Its classes inside Google Play services, where the map is drawn
private const val MAPS_SDK_PACKAGE = "com.google.maps.api.android.lib6."

// A few threads of the Maps SDK may fail in one race, a map failing again and again isn't kept on past these
private const val MAX_FAILURES = 5

/**
 * Keeps the app through the race inside the Maps SDK, issuetracker.google.com/issues/404285940: its own threads and
 * the calls to the markers change a HashMap of it without a lock, and one of them fails on what another left half done.
 * Instead of the crash the failure is reported as a non-fatal one and the map is built anew, the old one can't be
 * trusted. Past [MAX_FAILURES] of them the app crashes as it did before.
 * @param isMainThread the thread whose failure can't be kept from crashing the app here, see [handler]
 */
internal class MapsSdkCrashGuard(
    private val crashReporter: CrashReporter,
    private val isMainThread: (Thread) -> Boolean = { it === Looper.getMainLooper().thread },
) {
    private val _failures = MutableStateFlow(0)

    /** How many times the map failed in the race, a new number asks for a new map. */
    val failures: StateFlow<Int> = _failures.asStateFlow()

    /** After Crashlytics, which reports the other crashes as it did. */
    fun install() {
        Thread.setDefaultUncaughtExceptionHandler(handler(Thread.getDefaultUncaughtExceptionHandler()))
    }

    /** Lets the threads of the Maps SDK fail in the race, the other failures go to [next]. */
    fun handler(next: Thread.UncaughtExceptionHandler?) = Thread.UncaughtExceptionHandler { thread, throwable ->
        // The main thread has stopped for good once its failure is here: the calls to the map are guarded on it instead
        if (isMainThread(thread) || !keepAfter(throwable)) {
            next?.uncaughtException(thread, throwable)
        }
    }

    /**
     * Runs calls to the map on the main thread: a failure of the race in them doesn't crash the app.
     * @param rebuild whether a new map is asked for, not when the map is let go of anyway
     */
    inline fun guard(rebuild: Boolean = true, block: () -> Unit) {
        try {
            block()
        } catch (e: ClassCastException) {
            if (!keepAfter(e, rebuild)) throw e
        }
    }

    /** Whether the app goes on after [throwable]: it's the race, reported, and the map can be built anew. */
    fun keepAfter(throwable: Throwable, rebuild: Boolean = true): Boolean {
        if (!throwable.isMapsSdkRace()) return false
        if (rebuild && _failures.updateAndGet { it + 1 } > MAX_FAILURES) return false
        crashReporter.log("The Maps SDK failed in the race of its markers, the app went on")
        crashReporter.recordNonFatal(throwable)
        return true
    }
}

/** The failure of the race: a bucket of a HashMap inside the Maps SDK was made a tree while another thread changed it. */
internal fun Throwable.isMapsSdkRace(): Boolean {
    return this is ClassCastException &&
        message.orEmpty().contains("HashMap\$TreeNode") &&
        stackTrace.any { it.className.startsWith(MAPS_SDK_PACKAGE) }
}
