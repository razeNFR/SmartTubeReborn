package com.liskovsoft.googlecommon.common.helpers

import com.google.net.cronet.okhttptransport.CronetInterceptor
import com.liskovsoft.sharedutils.cronet.CronetManager
import com.liskovsoft.sharedutils.okhttp.OkHttpManager
import com.liskovsoft.youtubeapi.common.helpers.AppConstants
import com.liskovsoft.youtubeapi.app.AppService
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.CopyOnWriteArrayList

internal object RetrofitOkHttpHelper {
    private val authSkipList = CopyOnWriteArrayList<Request>() // possible parallel access (ArrayIndexOutOfBoundsException on line 28)

    @JvmStatic
    val authHeaders = mutableMapOf<String, String>()

    @JvmStatic
    val client: OkHttpClient by lazy { createClient() }

    @JvmStatic
    var disableCompression: Boolean = false

    private const val MUSIC_API_PREFIX = "https://music.youtube.com/youtubei/v1/"

    /**
     * YouTube Music refused the account token: music requests are sent anonymously
     */
    @JvmStatic
    @Volatile
    var isMusicAuthBroken: Boolean = false

    /**
     * At least one YouTube Music request was accepted with the account token
     */
    @JvmStatic
    @Volatile
    var isMusicAuthUsed: Boolean = false

    @JvmStatic
    fun addAuthSkip(request: Request) {
        if (!authSkipList.contains(request))
            authSkipList.add(request)
    }

    private val commonHeaders = mapOf(
        // Enable compression in production
        "Accept-Encoding" to DefaultHeaders.ACCEPT_ENCODING,
    )

    private val apiHeaders = mapOf(
        "User-Agent" to DefaultHeaders.APP_USER_AGENT,
        "Referer" to DefaultHeaders.REFERER
    )

    private val apiPrefixes = arrayOf(
        "https://www.googleapis.com/upload/drive/v3",
        "https://www.googleapis.com/drive/v3",
        "https://m.youtube.com/youtubei/v1/",
        "https://www.youtube.com/youtubei/v1/",
        "https://youtubei.googleapis.com/youtubei/v1",
        "https://www.youtube.com/api/stats/",
        "https://clients1.google.com/complete/"
    )

    /**
     * NOTE: visitor header could broke many apis. E.g. VisitorService
     */
    private val visitorApiSuffixes = arrayOf(
        "/youtubei/v1/browse",
        "/youtubei/v1/search",
        "/youtubei/v1/player",
        "/youtubei/v1/reel/",
        "/youtubei/v1/next",
        "/api/stats/",
    )

    private val tParamSuffixes = listOf("/browse", "/next", "/reel", "/playlist")

    private fun createClient(): OkHttpClient {
        val builder = OkHttpManager.instance().client.newBuilder()
        addCommonHeaders(builder)
        //addCronetInterceptor(builder)
        return builder.build()
    }

    private fun addCommonHeaders(builder: OkHttpClient.Builder) {
        builder.addInterceptor { chain ->
            val request = chain.request()
            val headers = request.headers()
            val requestBuilder = request.newBuilder()

            applyHeaders(this.commonHeaders, headers, requestBuilder)

            val url = request.url().toString()

            if (apiPrefixes.any { url.startsWith(it) }) {
                val doSkipAuth = authSkipList.remove(request)

                // Empty Home fix (anonymous user) and improve Recommendations for everyone
                if (visitorApiSuffixes.any { url.contains(it) })
                    headers["X-Goog-Visitor-Id"] ?: AppService.instance().visitorData?.let { requestBuilder.header("X-Goog-Visitor-Id", it) }

                // Do not inject TV Referer onto native youtubei.googleapis.com endpoints (VISIONOS / ANDROID_XR / ANDROID_VR)
                if (!url.startsWith("https://youtubei.googleapis.com/")) {
                    applyHeaders(this.apiHeaders, headers, requestBuilder)
                }

                val tParam = if (tParamSuffixes.any { url.contains(it) }) YouTubeHelper.generateTParameter() else null

                if (authHeaders.isEmpty() || doSkipAuth) {
                    applyQueryKeys(mapOf("key" to AppConstants.API_KEY, "prettyPrint" to "false", "t" to tParam),
                        request, requestBuilder)
                } else {
                    applyQueryKeys(mapOf("prettyPrint" to "false", "t" to tParam), request, requestBuilder)
                    applyHeaders(authHeaders, headers, requestBuilder)
                }
            } else if (url.startsWith("https://www.youtube.com/api/lounge/")) {
                val doSkipAuth = authSkipList.remove(request)
                applyHeaders(this.apiHeaders, headers, requestBuilder)
                if (authHeaders.isNotEmpty() && !doSkipAuth) {
                    applyHeaders(authHeaders, headers, requestBuilder)
                }
            } else if (url.startsWith(MUSIC_API_PREFIX)) {
                // YouTube Music: try with the user's account, fall back to anonymous if the token isn't accepted
                val doSkipAuth = authSkipList.remove(request)
                val anonRequest = requestBuilder.build()
                // Real YouTube Music session (in-app Google sign-in): cookies + SAPISIDHASH.
                // Always used: the "skip auth" flag of the music calls is about the TV token only.
                val cookieBuilder = anonRequest.newBuilder()
                val sessionKey = com.liskovsoft.youtubeapi.music.YtMusicAuth.applyHeaders(cookieBuilder)
                if (sessionKey != null) {
                    val response = chain.proceed(cookieBuilder.build())
                    com.liskovsoft.youtubeapi.music.YtMusicAuth.onResponseCookies(sessionKey, response.headers("Set-Cookie"))
                    return@addInterceptor response
                }
                if (authHeaders.isNotEmpty() && !doSkipAuth && !isMusicAuthBroken) {
                    val authBuilder = anonRequest.newBuilder()
                    applyHeaders(authHeaders, anonRequest.headers(), authBuilder)
                    val response = chain.proceed(authBuilder.build())
                    if (response.code() in 400..403) {
                        response.close()
                        isMusicAuthBroken = true
                        android.util.Log.w("RetrofitOkHttpHelper", "YouTube Music refused the account token (HTTP ${response.code()}). Using anonymous requests.")
                    } else {
                        isMusicAuthUsed = true
                        return@addInterceptor response
                    }
                }
                return@addInterceptor chain.proceed(anonRequest)
            }

            chain.proceed(requestBuilder.build())
        }
    }

    private fun applyHeaders(newHeaders: Map<String, String?>, oldHeaders: Headers, builder: Request.Builder) {
        for (header in newHeaders) {
            if (disableCompression && header.key == "Accept-Encoding") {
                continue
            }

            // Don't override existing headers
            oldHeaders[header.key] ?: header.value?.let { builder.header(header.key, it) } // NOTE: don't remove null check
        }
    }

    private fun applyQueryKeys(keys: Map<String, String?>, request: Request, builder: Request.Builder) {
        val originUrl = request.url()

        var newUrlBuilder: HttpUrl.Builder? = null

        for (entry in keys) {
            // Don't override existing keys
            originUrl.queryParameter(entry.key) ?: run {
                if (entry.value == null)
                    return@run

                if (newUrlBuilder == null) {
                    newUrlBuilder = originUrl.newBuilder()
                }

                newUrlBuilder?.addQueryParameter(entry.key, entry.value)
            }
        }

        newUrlBuilder?.run {
            builder.url(build())
        }
    }

    private fun addCronetInterceptor(builder: OkHttpClient.Builder) {
        val engine = CronetManager.getEngine(AppService.instance().context)
        if (engine != null) {
            builder.addInterceptor(CronetInterceptor.newBuilder(engine).build())
        }
    }
}