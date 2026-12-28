package com.liskovsoft.youtubeapi.service.internal

import android.os.SystemClock
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.app.AppService
import com.liskovsoft.youtubeapi.app.PoTokenGate
import com.liskovsoft.youtubeapi.app.ReloadPlaybackGate
import com.liskovsoft.youtubeapi.common.helpers.AppClient
import com.liskovsoft.youtubeapi.innertube.InnertubeService
import com.liskovsoft.youtubeapi.service.YouTubeSignInService
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaItemFormatInfo
import com.liskovsoft.youtubeapi.videoinfo.V2.VideoInfoService
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch

internal object FormatInfoWrapper {
    private const val FORMAT_CACHE_MAX_SIZE = 12
    private val mCachedFormatInfos = object : LinkedHashMap<String, MediaItemFormatInfo>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MediaItemFormatInfo>?): Boolean {
            return size > FORMAT_CACHE_MAX_SIZE
        }
    }
    private var mTryInnertubeFirst: Boolean = false
    private val mInnertubeResult = object { var isUnplayable: Boolean = false; var client: AppClient? = null }
    private val mInnertubeProvider: (String, String?) -> MediaItemFormatInfo? =
        { videoId, clickTrackingParams ->
            getFormatInfoInnertube(videoId, clickTrackingParams).also {
                mInnertubeResult.isUnplayable = it?.isUnplayable ?: true
                mInnertubeResult.client = it?.clientInfo as? AppClient
                persistFormatInfoType(it)
            }
        }
    private val mLegacyProvider: (String, String?) -> MediaItemFormatInfo? =
        { videoId, clickTrackingParams -> getFormatInfoLegacy(videoId, clickTrackingParams) }

    // Per-videoId in-flight deduplication: clicking video B never blocks behind a stale hover prefetch of video A,
    // while concurrent callers for the same videoId share one network request.
    private class InFlightRequest {
        val latch = CountDownLatch(1)
        @Volatile var result: MediaItemFormatInfo? = null
        @Volatile var error: Throwable? = null
    }

    private val mInFlight = ConcurrentHashMap<String, InFlightRequest>()

    @JvmStatic
    fun getFormatInfo(videoId: String, clickTrackingParams: String?): MediaItemFormatInfo? {
        getCachedFormatInfo(videoId)?.let { return it }

        val mine = InFlightRequest()
        val existing = mInFlight.putIfAbsent(videoId, mine)
        if (existing != null) {
            try {
                existing.latch.await()
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return getCachedFormatInfo(videoId)
            }
            existing.error?.let { throw it }
            return existing.result
        }

        try {
            val res = selectPlaybackFormatInfo(videoId, clickTrackingParams)
            mine.result = res
            return res
        } catch (t: Throwable) {
            mine.error = t
            throw t
        } finally {
            mInFlight.remove(videoId, mine)
            mine.latch.countDown()
            ReloadPlaybackGate.reset(videoId)
        }
    }

    @JvmStatic
    fun switchNextFormat(force: Boolean) {
        if (mTryInnertubeFirst && !mInnertubeResult.isUnplayable) {
            if (!force && mInnertubeResult.client?.let { PoTokenGate.resetCache(it) } ?: false)
                return

            mTryInnertubeFirst = false
        } else {
            val endReached: Boolean = getVideoInfoService().switchNextFormat(force)
            if (endReached)
                mTryInnertubeFirst = true
        }
    }

    /**
     * Prepares everything the first video needs (poToken, player's signature functions),
     * so the first video starts as fast as the next ones.
     */
    @JvmStatic
    fun warmUp() {
        if (mTryInnertubeFirst) {
            return
        }

        val startMs = SystemClock.elapsedRealtime()
        val client = getVideoInfoService().getStartClient()

        try {
            // Ensure VisitorData is ready before the first /player request
            AppService.instance().visitorData
            if (!client.isJsRequired) {
                com.liskovsoft.youtubeapi.videoinfo.V2.NativeVisitorIdService.getVisitorData()
            }
            if (client.isWebPotRequired || client.isTvPotRequired) {
                PoTokenGate.getPoToken(client)
            }
            if (client.isJsRequired) {
                // Compiles the player inside the JS engine and keeps it there
                AppService.instance().bulkSigExtract(client, listOf("5cNpZqIJ7ixNqU68Y7S"), null)
            }
            // Also pre-warm the authenticated TV client + V8 JS solver in the background so if the
            // unauthenticated fast-path client (e.g. VISIONOS) hits a bot check, the 1st video starts
            // immediately without paying ~1.8s for cold player.js / V8 compilation.
            val tvFallback = com.liskovsoft.youtubeapi.common.helpers.AppClient.TV
            if (client != tvFallback) {
                if (tvFallback.isWebPotRequired || tvFallback.isTvPotRequired) {
                    PoTokenGate.getPoToken(tvFallback)
                }
                if (tvFallback.isJsRequired) {
                    AppService.instance().bulkSigExtract(tvFallback, listOf("5cNpZqIJ7ixNqU68Y7S"), null)
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("STPerf", "[core] warm up error: ${e.message}")
        }

        android.util.Log.i("STPerf", "[core] warm up ($client + TV, js=true): ${SystemClock.elapsedRealtime() - startMs} ms")
    }

    @JvmStatic
    fun resetFormat() {
        getVideoInfoService().resetInfoType()
    }

    @JvmStatic
    fun invalidateCache() {
        synchronized(mCachedFormatInfos) {
            mCachedFormatInfos.clear()
        }
    }

    @JvmStatic
    fun syncWithAuthInfoIfNeeded(formatInfo: MediaItemFormatInfo?) {
        if (formatInfo == null) {
            return
        }

        if (shouldBeSynced(formatInfo) && !formatInfo.isSynced()) {
            val videoInfo = getVideoInfoService().getAuthVideoInfo(formatInfo.getVideoId(), formatInfo.getClickTrackingParams())
            formatInfo.sync(YouTubeMediaItemFormatInfo.from(videoInfo))
        }

        if (shouldBeSynced(formatInfo)) { // still not synced
            throw IllegalStateException("Update history error: the format should be synced first")
        }
    }

    private fun shouldBeSynced(formatInfo: MediaItemFormatInfo): Boolean {
        return !formatInfo.isAuth() && !formatInfo.isUnplayable() && getSignInService().isSigned
    }

    private fun selectPlaybackFormatInfo(videoId: String, clickTrackingParams: String?): MediaItemFormatInfo? {
        var startMs = SystemClock.elapsedRealtime()
        var formatInfo = getPrimaryProvider()(videoId, clickTrackingParams)
        android.util.Log.i("STPerf", "[core] primary provider (innertube=$mTryInnertubeFirst): ${SystemClock.elapsedRealtime() - startMs} ms")

        if (formatInfo != null && formatInfo.isUnplayable()) {
            startMs = SystemClock.elapsedRealtime()
            formatInfo = getSecondaryProvider()(videoId, clickTrackingParams)
            android.util.Log.i("STPerf", "[core] secondary provider: ${SystemClock.elapsedRealtime() - startMs} ms")
        }

        return formatInfo
    }

    private fun getPrimaryProvider(): (String, String?) -> MediaItemFormatInfo? {
        return if (mTryInnertubeFirst) mInnertubeProvider else mLegacyProvider
    }

    private fun getSecondaryProvider(): (String, String?) -> MediaItemFormatInfo? {
        return if (mTryInnertubeFirst) mLegacyProvider else mInnertubeProvider
    }

    private fun getFormatInfoInnertube(videoId: String, clickTrackingParams: String?): MediaItemFormatInfo? {
        //videoId = "K04WmBtVsOs"; // the testing video: Memories of Memories

        val cachedFormatInfo: MediaItemFormatInfo? = getCachedFormatInfo(videoId)

        if (cachedFormatInfo != null) {
            return cachedFormatInfo
        }

        checkSigned()

        AppService.instance().resetClientPlaybackNonce() // history fix: unique value per each video info

        val formatInfo = InnertubeService.createFormatInfo(videoId)

        setCachedFormatInfo(formatInfo, clickTrackingParams)

        return formatInfo
    }

    private fun getFormatInfoLegacy(videoId: String?, clickTrackingParams: String?): MediaItemFormatInfo? {
        val cachedFormatInfo = getCachedFormatInfo(videoId)

        if (cachedFormatInfo != null) {
            return cachedFormatInfo
        }

        checkSigned()

        val videoInfo = getVideoInfoService().getVideoInfo(videoId, clickTrackingParams)

        val formatInfo = YouTubeMediaItemFormatInfo.from(videoInfo)

        setCachedFormatInfo(formatInfo, clickTrackingParams)

        return formatInfo
    }

    private fun getCachedFormatInfo(videoId: String?): MediaItemFormatInfo? {
        if (videoId == null) {
            return null
        }
        synchronized(mCachedFormatInfos) {
            val cached = mCachedFormatInfos[videoId]
            if (cached != null && cached.isCacheActual()) {
                return cached
            }
            mCachedFormatInfos.remove(videoId)
            return null
        }
    }

    private fun setCachedFormatInfo(formatInfo: MediaItemFormatInfo?, clickTrackingParams: String?) {
        val videoId = formatInfo?.getVideoId() ?: return
        synchronized(mCachedFormatInfos) {
            if (formatInfo.isUnplayable()) {
                mCachedFormatInfos.remove(videoId)
                return
            }

            formatInfo.setClickTrackingParams(clickTrackingParams)
            mCachedFormatInfos[videoId] = formatInfo
        }
    }

    private fun persistFormatInfoType(formatInfo: MediaItemFormatInfo?) {
        if (!GlobalPreferences.isInitialized()) {
            return
        }

        val appClient = formatInfo?.clientInfo as? AppClient

        val videoInfoType = appClient?.ordinal ?: -1

        if (getData().videoInfoType != videoInfoType)
            getData().videoInfoType = videoInfoType
    }

    private fun checkSigned() {
        getSignInService().checkAuth()
    }

    private fun getSignInService(): YouTubeSignInService {
        return YouTubeSignInService.instance()
    }

    private fun getVideoInfoService(): VideoInfoService {
        return VideoInfoService.instance()
    }

    private fun getData(): MediaServiceData {
        return MediaServiceData.instance()
    }
}