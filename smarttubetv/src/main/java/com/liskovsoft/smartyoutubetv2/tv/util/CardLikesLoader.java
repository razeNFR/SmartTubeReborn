package com.liskovsoft.smartyoutubetv2.tv.util;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.LruCache;
import android.view.View;

import com.liskovsoft.mediaserviceinterfaces.MediaItemService;
import com.liskovsoft.mediaserviceinterfaces.data.DislikeData;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Share of likes of the cards (Return YouTube Dislike), one request per video:
 * loaded on a dedicated bounded background pool (never stalling the UI thread) only for cards that stay on screen,
 * cached, and paused only on real network/rate-limit errors (not when a video simply has no RYD data).
 */
public final class CardLikesLoader {
    private static final String TAG = CardLikesLoader.class.getSimpleName();
    private static final long LOAD_DELAY_MS = 550; // skip burst requests during browse/scroll
    private static final long ERROR_PAUSE_MS = 60_000;
    private static final LruCache<String, Integer> sCache = new LruCache<>(600);
    private static final Handler sMainHandler = new Handler(Looper.getMainLooper());
    private static final AtomicInteger sThreadId = new AtomicInteger(1);
    private static final ExecutorService sExecutor = new ThreadPoolExecutor(
            0, 2, 30L, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(12),
            r -> {
                Thread t = new Thread(r, "SmartTube-CardLikes-" + sThreadId.getAndIncrement());
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            },
            new ThreadPoolExecutor.DiscardOldestPolicy()
    );
    private static volatile long sPausedUntilMs;

    public interface Callback {
        void onLikePercent(int percent);
    }

    private static final class Request implements Runnable {
        final View card;
        final String videoId;
        final Callback callback;
        volatile boolean cancelled;
        volatile Future<?> future;

        Request(View card, String videoId, Callback callback) {
            this.card = card;
            this.videoId = videoId;
            this.callback = callback;
        }

        @Override
        public void run() {
            if (cancelled || !androidx.core.view.ViewCompat.isAttachedToWindow(card)
                    || SystemClock.elapsedRealtime() < sPausedUntilMs) {
                return;
            }

            future = sExecutor.submit(() -> {
                if (cancelled || SystemClock.elapsedRealtime() < sPausedUntilMs) {
                    return;
                }
                try {
                    MediaItemService service = YouTubeServiceManager.instance().getMediaItemService();
                    DislikeData data = service.getDislikeData(videoId);
                    int percent = data != null ? data.getLikePercent() : -1;
                    sCache.put(videoId, percent);
                    if (!cancelled) {
                        sMainHandler.post(() -> {
                            if (!cancelled && card.getTag(R.id.gtv_card_likes_request) == this) {
                                callback.onLikePercent(percent);
                            }
                        });
                    }
                } catch (Throwable error) {
                    Log.e(TAG, "Likes not loaded: %s", error.getMessage());
                    sPausedUntilMs = SystemClock.elapsedRealtime() + ERROR_PAUSE_MS;
                }
            });
        }

        void cancel() {
            cancelled = true;
            card.removeCallbacks(this);
            Future<?> f = future;
            if (f != null) {
                f.cancel(false);
            }
        }
    }

    private CardLikesLoader() {}

    /**
     * Cancels the request of the previous video shown by the card (recycled views)
     */
    public static void load(View card, String videoId, Callback callback) {
        cancel(card);

        if (videoId == null) {
            return;
        }

        Integer cached = sCache.get(videoId);
        if (cached != null) {
            callback.onLikePercent(cached);
            return;
        }

        Request request = new Request(card, videoId, callback);
        card.setTag(R.id.gtv_card_likes_request, request);
        card.postDelayed(request, LOAD_DELAY_MS);
    }

    public static void cancel(View card) {
        Object request = card.getTag(R.id.gtv_card_likes_request);
        if (request instanceof Request) {
            ((Request) request).cancel();
        }
        card.setTag(R.id.gtv_card_likes_request, null);
    }
}
