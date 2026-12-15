package com.liskovsoft.youtubeapi.app.nsigsolver.impl

import android.os.SystemClock
import com.eclipsesource.v8.V8
import com.eclipsesource.v8.V8ScriptExecutionException
import com.liskovsoft.youtubeapi.app.nsigsolver.common.loadScript
import com.liskovsoft.youtubeapi.app.nsigsolver.common.withLock
import com.liskovsoft.youtubeapi.app.nsigsolver.provider.JsChallengeProviderError
import com.liskovsoft.youtubeapi.app.nsigsolver.runtime.JsRuntimeChalBaseJCP
import com.liskovsoft.youtubeapi.app.nsigsolver.runtime.Script
import com.liskovsoft.youtubeapi.app.nsigsolver.runtime.ScriptSource
import com.liskovsoft.youtubeapi.app.nsigsolver.runtime.ScriptType
import com.liskovsoft.youtubeapi.app.nsigsolver.runtime.ScriptVariant
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

internal object V8ChallengeProvider: JsRuntimeChalBaseJCP() {
    private val tag = V8ChallengeProvider::class.simpleName
    private val v8NpmLibFilename = listOf("${libPrefix}polyfill.js", "${libPrefix}meriyah-6.1.4.min.js", "${libPrefix}astring-1.9.0.min.js")
    private var v8Runtime: V8? = null
    private val v8Lock = Any()
    private const val IDLE_RELEASE_MS = 10 * 60 * 1_000L
    private val idleExecutor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "V8ChalRelease").apply { isDaemon = true }
    }
    private var idleRelease: ScheduledFuture<*>? = null

    override fun iterScriptSources(): Sequence<Pair<ScriptSource, (ScriptType) -> Script?>> = sequence {
        for ((source, func) in super.iterScriptSources()) {
            if (source == ScriptSource.WEB || source == ScriptSource.BUILTIN)
                yield(Pair(ScriptSource.BUILTIN, ::v8NpmSource))
            yield(Pair(source, func))
        }
    }

    private fun v8NpmSource(scriptType: ScriptType): Script? {
        if (scriptType != ScriptType.LIB)
            return null
        // V8-specific lib scripts that uses Deno NPM imports
        val code = loadScript(v8NpmLibFilename, "Failed to read v8 challenge solver lib script")
        return Script(scriptType, ScriptVariant.V8_NPM, ScriptSource.BUILTIN, scriptVersion, code)
    }

    override fun runJsRuntime(stdin: String): String {
        synchronized(v8Lock) {
            cancelIdleRelease()
            var startMs = SystemClock.elapsedRealtime()
            initRuntime()
            val initMs = SystemClock.elapsedRealtime() - startMs

            startMs = SystemClock.elapsedRealtime()
            val result = runV8(stdin)
            val runMs = SystemClock.elapsedRealtime() - startMs

            scheduleIdleRelease()
            android.util.Log.i("STPerf", "[v8] init $initMs ms, run $runMs ms (stdin ${stdin.length / 1024} KB)")

            return result
        }
    }

    private fun runV8(stdin: String): String {
        val runtime = v8Runtime ?: throw JsChallengeProviderError("V8 runtime not initialized yet")
        try {
            return runtime.withLock {
                it.executeStringScript(stdin) ?: throw JsChallengeProviderError("V8 runtime error: empty response")
            }
        } catch (e: V8ScriptExecutionException) {
            if (e.message?.contains("Invalid or unexpected token") ?: false)
                ie.cache.clear(cacheSection) // cached data broken?
            loadedPlayerUrl = null
            throw JsChallengeProviderError("V8 runtime error: ${e.message}", e)
        }
    }

    private fun initRuntime() {
        if (v8Runtime != null)
            return
        val commonStdin = constructCommonStdin()
        val runtime = V8.createV8Runtime()
        try {
            runtime.withLock {
                it.executeStringScript(commonStdin)
                it.executeStringScript("""
                    (function() {
                        var _origJsc = jsc;
                        var _origFunction = Function;
                        var _cachedCode = null;
                        var _cachedResultObj = null;
                        globalThis.Function = function(arg, body) {
                            if (arg === '_result' && arguments.length === 2) {
                                if (body && body === _cachedCode && _cachedResultObj) {
                                    return function(res) { res.n = _cachedResultObj.n; res.sig = _cachedResultObj.sig; };
                                }
                                var fn = _origFunction(arg, body);
                                return function(res) {
                                    fn(res);
                                    _cachedCode = body;
                                    _cachedResultObj = { n: res.n, sig: res.sig };
                                };
                            }
                            return _origFunction.apply(this, arguments);
                        };
                        globalThis.jsc = function(input) {
                            if (input && input.type === 'cached') {
                                if (!_cachedCode) return { type: 'error', error: 'No cached player in V8' };
                                input = { type: 'preprocessed', preprocessed_player: _cachedCode, requests: input.requests };
                            }
                            return _origJsc(input);
                        };
                    })();
                    "";
                """)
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
            throw JsChallengeProviderError("V8 init error: ${t.message}", if (t is Exception) t else RuntimeException(t))
        }
    }

    private fun disposeRuntime() {
        loadedPlayerUrl = null
        val runtime = v8Runtime ?: return

        // NOTE: getting lock fixes "Invalid V8 thread access: the locker has been released!"
        runtime.withLock {
            it.release(false)
        }
        v8Runtime = null
    }

    private fun scheduleIdleRelease() {
        idleRelease = idleExecutor.schedule({
            synchronized(v8Lock) {
                disposeRuntime()
            }
        }, IDLE_RELEASE_MS, TimeUnit.MILLISECONDS)
    }

    private fun cancelIdleRelease() {
        idleRelease?.cancel(false)
        idleRelease = null
    }
}