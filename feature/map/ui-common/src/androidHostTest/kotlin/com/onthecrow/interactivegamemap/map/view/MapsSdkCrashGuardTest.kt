package com.onthecrow.interactivegamemap.map.view

import com.onthecrow.interactivegamemap.analytics.CrashReporter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

private class RecordingCrashReporter : CrashReporter {
    val nonFatals = mutableListOf<Throwable>()

    override fun log(message: String) = Unit

    override fun setKeys(keys: Map<String, Any?>) = Unit

    override fun recordNonFatal(throwable: Throwable) {
        nonFatals += throwable
    }
}

/** What the crash handler after the guard got. */
private class RecordingHandler : Thread.UncaughtExceptionHandler {
    val crashes = mutableListOf<Throwable>()

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        crashes += throwable
    }
}

/** As in a report of Google Play: a bucket of a HashMap of the Maps SDK, made a tree under another thread. */
private fun raceFailure() = ClassCastException(
    "java.util.HashMap\$Node cannot be cast to java.util.HashMap\$TreeNode"
).apply {
    stackTrace = arrayOf(
        StackTraceElement("java.util.HashMap\$TreeNode", "moveRootToFront", "HashMap.java", 1993),
        StackTraceElement("java.util.HashMap\$TreeNode", "treeify", "HashMap.java", 2109),
        StackTraceElement("java.util.HashMap", "treeifyBin", "HashMap.java", 778),
        StackTraceElement("java.util.HashMap", "putVal", "HashMap.java", 650),
        StackTraceElement("java.util.HashMap", "put", "HashMap.java", 618),
        StackTraceElement("com.google.maps.api.android.lib6.phoenix.de", "b", "PG", 49),
        StackTraceElement("com.google.maps.api.android.lib6.impl.eu", "run", "PG", 13),
        StackTraceElement("java.util.concurrent.ThreadPoolExecutor", "runWorker", "ThreadPoolExecutor.java", 1100),
    )
}

class MapsSdkCrashGuardTest {
    private val crashReporter = RecordingCrashReporter()
    private val mainThread = Thread {}
    private val sdkThread = Thread({}, "androidmapsapi-bg-2")
    private val guard = MapsSdkCrashGuard(crashReporter, isMainThread = { it === mainThread })
    private val next = RecordingHandler()
    private val handler = guard.handler(next)

    @Test
    fun `the race on a thread of the Maps SDK is reported and a new map is asked for`() {
        val failure = raceFailure()

        handler.uncaughtException(sdkThread, failure)

        assertEquals(emptyList(), next.crashes)
        assertEquals(listOf<Throwable>(failure), crashReporter.nonFatals)
        assertEquals(1, guard.failures.value)
    }

    @Test
    fun `the other crashes go on to the next handler`() {
        val other = ClassCastException("java.lang.Integer cannot be cast to java.lang.String")
        val illegal = IllegalStateException("java.util.HashMap\$TreeNode")

        handler.uncaughtException(sdkThread, other)
        handler.uncaughtException(sdkThread, illegal)

        assertEquals(listOf<Throwable>(other, illegal), next.crashes)
        assertEquals(emptyList(), crashReporter.nonFatals)
        assertEquals(0, guard.failures.value)
    }

    @Test
    fun `the race on the main thread goes on to the next handler, it has stopped by then`() {
        val failure = raceFailure()

        handler.uncaughtException(mainThread, failure)

        assertEquals(listOf<Throwable>(failure), next.crashes)
        assertEquals(0, guard.failures.value)
    }

    @Test
    fun `a map failing again and again crashes the app as before`() {
        repeat(5) { handler.uncaughtException(sdkThread, raceFailure()) }
        assertEquals(emptyList(), next.crashes)

        val last = raceFailure()
        handler.uncaughtException(sdkThread, last)

        assertEquals(listOf<Throwable>(last), next.crashes)
        assertEquals(5, crashReporter.nonFatals.size)
    }

    @Test
    fun `the race in the calls to the map is kept from the app`() {
        guard.guard { throw raceFailure() }

        assertEquals(1, crashReporter.nonFatals.size)
        assertEquals(1, guard.failures.value)
    }

    @Test
    fun `the other failures in the calls to the map are thrown`() {
        val other = ClassCastException("java.lang.Integer cannot be cast to java.lang.String")

        val thrown = assertFailsWith<ClassCastException> { guard.guard { throw other } }

        assertSame(other, thrown)
        assertEquals(emptyList(), crashReporter.nonFatals)
    }

    @Test
    fun `a map let go of asks for no new one`() {
        guard.guard(rebuild = false) { throw raceFailure() }

        assertEquals(1, crashReporter.nonFatals.size)
        assertEquals(0, guard.failures.value)
    }

    @Test
    fun `the race is told by the message and the classes of the Maps SDK`() {
        assertTrue(raceFailure().isMapsSdkRace())
        val elsewhere = ClassCastException("java.util.HashMap\$Node cannot be cast to java.util.HashMap\$TreeNode")
            .apply { stackTrace = arrayOf(StackTraceElement("com.example.Cache", "put", "Cache.kt", 1)) }
        assertFalse(elsewhere.isMapsSdkRace())
    }
}
