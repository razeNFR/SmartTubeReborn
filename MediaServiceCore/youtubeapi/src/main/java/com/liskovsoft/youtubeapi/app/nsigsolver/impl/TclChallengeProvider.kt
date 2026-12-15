package com.liskovsoft.youtubeapi.app.nsigsolver.impl

import android.os.SystemClock
import com.eclipsesource.v8.V8
import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.reflect.TypeToken
import com.liskovsoft.sharedutils.mylogger.Log
import com.liskovsoft.youtubeapi.app.nsigsolver.common.CacheService
import com.liskovsoft.youtubeapi.app.nsigsolver.common.CachedData
import com.liskovsoft.youtubeapi.app.nsigsolver.common.loadScript
import com.liskovsoft.youtubeapi.app.nsigsolver.common.withLock
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Solves the n-parameter challenge for TCL-flavored players (tv-player-*-tcl.vflset), whose
 * n-function has a different call shape than the regular web/TV player and isn't recognized by
 * the generic (yt-dlp ejs) [V8ChallengeProvider].
 *
 * Unlike the regular player, the TCL n-function is invoked with a full URL object (it mutates the
 * "n" query param in place) rather than the bare n-param string — [solveN] hides that behind the
 * same bare-nParam contract the rest of the codebase uses, by wrapping/unwrapping a synthetic
 * placeholder URL.
 *
 * The V8 runtime stays alive between calls with the compiled n-function inside (see tcl.solver.warm.js),
 * so the ~3 MB player is compiled once per player version instead of once per video.
 * The runtime is released after [IDLE_RELEASE_MS] of inactivity.
 */
internal object TclChallengeProvider {
    private val tag = TclChallengeProvider::class.simpleName
    private const val libPrefix = "nsigsolver/"
    private val libFilenames = listOf(
        "${libPrefix}polyfill.js",
        "${libPrefix}meriyah-6.1.4.min.js",
        "${libPrefix}astring-1.9.0.min.js",
        "${libPrefix}tcl.solver.js",
        "${libPrefix}tcl.solver.warm.js"
    )
    private val solverOutputType = object : TypeToken<SolverOutput>() {}.type
    private var v8Runtime: V8? = null
    private val v8Lock = Any()
    private const val cacheSection = "tcl-challenge-solver"
    private const val IDLE_RELEASE_MS = 10 * 60 * 1_000L
    private val gson = Gson()
    // The player whose n-function is compiled inside the runtime
    private var loadedPlayerUrl: String? = null
    private val idleExecutor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "TclV8Release").apply { isDaemon = true }
    }
    private var idleRelease: ScheduledFuture<*>? = null

    private data class SolverOutput(val type: String?, val results: Map<String, String>?, val error: String?, val preprocessed_player: String?)

    /**
     * @param playerUrl the TCL player's url (cache key)
     * @param playerCode the TCL player's JS source (lazy: only needed when the player isn't preprocessed yet)
     * @param nParams bare n-parameter values (as seen in a stream url's "n" query param)
     * @return map from each input nParam to its decoded value, or null for one that failed
     */
    fun solveN(playerUrl: String, playerCode: () -> String?, nParams: List<String>): Map<String, String?> {
        if (nParams.isEmpty()) {
            return emptyMap()
        }

        // n-params are opaque URL-safe tokens; wrap each in a throwaway url so the TCL
        // n-function (which expects a real URL object, not a bare string) has something valid
        // to parse. The wrapper's own shape doesn't matter beyond being a well-formed https url.
        val challengeByParam = nParams.distinct().associateWith { "https://www.youtube.com/videoplayback?n=$it" }

        val output = try {
            synchronized(v8Lock) {
                cancelIdleRelease()
                val startMs = SystemClock.elapsedRealtime()
                val warm = loadedPlayerUrl == playerUrl && v8Runtime != null
                val result = solveSync(playerUrl, playerCode, challengeByParam.values.toList())
                android.util.Log.i("STPerf", "[v8-tcl] solve ${SystemClock.elapsedRealtime() - startMs} ms (warm=$warm)")
                scheduleIdleRelease()
                result
            }
        } catch (e: Exception) {
            Log.e(tag, "TCL n-function solve failed: ${e.message}")
            return nParams.associateWith { null }
        }

        if (output.type == "error") {
            Log.e(tag, "TCL solver error: ${output.error}")
            return nParams.associateWith { null }
        }

        val results = output.results ?: emptyMap()

        return nParams.associateWith { param -> results[challengeByParam[param]] }
    }

    /**
     * Compiles the player in advance, so the first video doesn't pay for it.
     */
    fun warmUp(playerUrl: String, playerCode: () -> String?) {
        solveN(playerUrl, playerCode, listOf("5cNpZqIJ7ixNqU68Y7S"))
    }

    private fun solveSync(playerUrl: String, playerCode: () -> String?, challenges: List<String>): SolverOutput {
        initRuntime()

        val jsonChallenges = gson.toJson(challenges)

        // 1) Fast path: the function is already compiled
        if (loadedPlayerUrl == playerUrl) {
            val output = runSolver("__tclSolveLoaded($jsonChallenges)")
            if (output.type != "error") {
                return output
            }
            Log.e(tag, "TCL loaded function error: ${output.error}")
            loadedPlayerUrl = null
        }

        // 2) Compile the preprocessed player from the disk cache
        val cacheKey = "player:$playerUrl"
        val cachedPreprocessed = CacheService.load(cacheSection, cacheKey)?.code

        if (cachedPreprocessed != null) {
            val output = runSolver("__tclLoad(${gson.toJson(cachedPreprocessed)}, $jsonChallenges)")
            if (output.type != "error") {
                loadedPlayerUrl = playerUrl
                return output
            }
            // cached preprocessed script may be stale (e.g. player build rotated)
            Log.e(tag, "TCL cached player error: ${output.error}")
            CacheService.clear(cacheSection)
        }

        // 3) Preprocess the raw player (slow, once per player version)
        val code = playerCode() ?: return SolverOutput("error", null, "No player code", null)
        val request = mapOf(
            "type" to "player",
            "player" to code,
            "challenges" to challenges,
            "output_preprocessed" to true
        )
        val output = runSolver("tclSolver(${gson.toJson(request)})")
        val preprocessed = output.preprocessed_player

        if (output.type != "error" && preprocessed != null) {
            CacheService.store(cacheSection, cacheKey, CachedData(preprocessed))
            // Keep the compiled function for the next calls
            if (runSolver("__tclLoad(${gson.toJson(preprocessed)}, [])").type != "error") {
                loadedPlayerUrl = playerUrl
            }
        }

        return output
    }

    private fun runSolver(call: String): SolverOutput {
        val stdout = runV8("JSON.stringify($call);")
        return try {
            gson.fromJson(stdout, solverOutputType)
        } catch (e: JsonSyntaxException) {
            SolverOutput("error", null, "Cannot parse TCL solver output: ${e.message}", null)
        }
    }

    private fun runV8(stdin: String): String {
        val runtime = v8Runtime ?: throw IllegalStateException("V8 runtime not initialized yet")
        return runtime.withLock {
            it.executeStringScript(stdin) ?: throw IllegalStateException("V8 runtime error: empty response")
        }
    }

    private fun initRuntime() {
        if (v8Runtime != null) {
            return
        }
        val commonStdin = constructCommonStdin()
        val runtime = V8.createV8Runtime()
        try {
            runtime.withLock {
                it.executeStringScript(commonStdin)
            }
            v8Runtime = runtime
        } catch (t: Throwable) {
            try {
                if (runtime.locker.hasLock()) {
                    runtime.release(false)
                } else {
                    runtime.withLock { it.release(false) }
                }
            } catch (_: Throwable) {}
            throw IllegalStateException("TCL V8 init error: ${t.message}", t)
        }
    }

    private fun constructCommonStdin(): String {
        return """
        ${loadScript(libFilenames, "Failed to read TCL challenge solver script")}
        "";
        """
    }

    private fun scheduleIdleRelease() {
        idleRelease = idleExecutor.schedule({
            synchronized(v8Lock) {
                Log.d(tag, "Releasing the idle V8 runtime")
                shutdownIfNeeded()
            }
        }, IDLE_RELEASE_MS, TimeUnit.MILLISECONDS)
    }

    private fun cancelIdleRelease() {
        idleRelease?.cancel(false)
        idleRelease = null
    }

    private fun shutdownIfNeeded() {
        loadedPlayerUrl = null
        val runtime = v8Runtime ?: return
        runtime.withLock {
            it.release(false)
        }
        v8Runtime = null
    }
}
