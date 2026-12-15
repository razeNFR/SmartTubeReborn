package com.liskovsoft.smartyoutubetv2.common.misc;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Playlist;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.youtubeapi.music.YtMusicApi;
import com.liskovsoft.youtubeapi.music.YtMusicApi.MusicTrack;
import com.liskovsoft.youtubeapi.music.YtMusicApi.QueuePage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * "Up next" of a music: the user's queue (Playlist) first, then the YouTube Music queue
 * (the album/playlist being played, else the song radio) with infinite continuation,
 * shuffle, repeat, reorder and next-track preloading.
 */
public final class MusicQueue {
    public static final int REPEAT_OFF = 0;
    public static final int REPEAT_ALL = 1;
    public static final int REPEAT_ONE = 2;

    private static final int CONTINUATION_THRESHOLD = 6;
    private static final Handler sMainHandler = new Handler(Looper.getMainLooper());
    private static final List<MusicTrack> sTracks = Collections.synchronizedList(new ArrayList<>());
    private static volatile String sListId;
    private static volatile String sContinuation;
    private static volatile String sLoadingFor;
    private static volatile boolean sLoadingMore;
    private static volatile boolean sShuffle;
    private static volatile int sRepeatMode = REPEAT_OFF;
    private static volatile String sPreloadedId;
    private static final List<OnLoaded> sPendingCallbacks = new ArrayList<>();

    public interface OnLoaded {
        void onLoaded();
    }

    private MusicQueue() {
    }

    public static boolean isShuffle() {
        return sShuffle;
    }

    public static void setShuffle(boolean shuffle, @Nullable Video current) {
        sShuffle = shuffle;
        if (shuffle) {
            Playlist.instance().shuffleAfterCurrent();
            synchronized (sTracks) {
                int idx = indexOf(current);
                int from = idx >= 0 ? idx + 1 : 0;
                if (from < sTracks.size() - 1) {
                    Collections.shuffle(sTracks.subList(from, sTracks.size()));
                }
            }
        }
    }

    public static int getRepeatMode() {
        return sRepeatMode;
    }

    public static boolean isRepeatOne() {
        return sRepeatMode == REPEAT_ONE;
    }

    public static int cycleRepeatMode() {
        sRepeatMode = (sRepeatMode + 1) % 3;
        return sRepeatMode;
    }

    public static void setRepeatMode(int mode) {
        sRepeatMode = Math.max(REPEAT_OFF, Math.min(REPEAT_ONE, mode));
    }

    /**
     * Loads the YouTube Music queue for this music, unless it's already part of the loaded one.
     */
    public static void prepare(@Nullable Video video, @Nullable OnLoaded callback) {
        if (video == null || !MusicHelper.isMusic(video)) {
            return;
        }

        int existingIndex = indexOf(video);
        if (existingIndex >= 0 && !isOtherList(video)) {
            maybeLoadMore(existingIndex, callback);
            if (callback != null) {
                sMainHandler.post(callback::onLoaded);
            }
            return;
        }

        String playedId = MusicHelper.getPlayedId(video);
        if (playedId == null) {
            if (callback != null) {
                sMainHandler.post(callback::onLoaded);
            }
            return;
        }
        synchronized (sPendingCallbacks) {
            if (callback != null) {
                sPendingCallbacks.add(callback);
            }
            if (playedId.equals(sLoadingFor)) {
                return; // already loading: notified with the others
            }
        }
        sLoadingFor = playedId;

        String playlistId = video.getPlaylistId();
        if (playlistId != null && (playlistId.startsWith("RQ") || playlistId.isEmpty())) {
            playlistId = null; // phone (lounge) queue: not a YouTube Music list
        }
        final String listId = playlistId;

        Thread worker = new Thread(() -> {
            QueuePage page = YtMusicApi.getQueuePage(playedId, listId);
            synchronized (sTracks) {
                if (page != null && !page.tracks.isEmpty()) {
                    sTracks.clear();
                    sTracks.addAll(page.tracks);
                    sListId = page.playlistId != null ? page.playlistId : listId;
                    sContinuation = page.continuation;
                    if (sShuffle) {
                        int idx = indexOf(video);
                        int from = idx >= 0 ? idx + 1 : 0;
                        if (from < sTracks.size() - 1) {
                            Collections.shuffle(sTracks.subList(from, sTracks.size()));
                        }
                    }
                }
            }
            List<OnLoaded> callbacks;
            synchronized (sPendingCallbacks) {
                sLoadingFor = null;
                callbacks = new ArrayList<>(sPendingCallbacks);
                sPendingCallbacks.clear();
            }
            for (OnLoaded pending : callbacks) {
                sMainHandler.post(pending::onLoaded);
            }
        }, "SmartTube-MusicQueue");
        worker.setDaemon(true);
        worker.start();
    }

    private static void maybeLoadMore(int currentIndex, @Nullable OnLoaded callback) {
        final String token = sContinuation;
        if (token == null || token.isEmpty() || sLoadingMore) {
            return;
        }
        int remaining;
        synchronized (sTracks) {
            remaining = sTracks.size() - 1 - currentIndex;
        }
        if (remaining > CONTINUATION_THRESHOLD) {
            return;
        }
        sLoadingMore = true;
        Thread worker = new Thread(() -> {
            try {
                QueuePage next = YtMusicApi.getQueueContinuation(token);
                boolean added = false;
                if (next != null) {
                    synchronized (sTracks) {
                        Set<String> seen = new HashSet<>();
                        for (MusicTrack existing : sTracks) {
                            if (existing.videoId != null) {
                                seen.add(existing.videoId);
                            }
                        }
                        List<MusicTrack> fresh = new ArrayList<>();
                        for (MusicTrack t : next.tracks) {
                            if (t.videoId != null && seen.add(t.videoId)) {
                                fresh.add(t);
                            }
                        }
                        if (sShuffle && fresh.size() > 1) {
                            Collections.shuffle(fresh);
                        }
                        if (!fresh.isEmpty()) {
                            sTracks.addAll(fresh);
                            added = true;
                        }
                        sContinuation = next.continuation;
                    }
                }
                if (added && callback != null) {
                    sMainHandler.post(callback::onLoaded);
                }
            } finally {
                sLoadingMore = false;
            }
        }, "SmartTube-MusicQueueMore");
        worker.setDaemon(true);
        worker.start();
    }

    private static boolean isOtherList(Video video) {
        String playlistId = video.getPlaylistId();
        return playlistId != null && !playlistId.startsWith("RD") && !playlistId.startsWith("RQ") && !playlistId.equals(sListId);
    }

    /**
     * The YouTube Music tracks after the current one.
     */
    public static List<MusicTrack> getUpcoming(@Nullable Video current) {
        List<MusicTrack> result = new ArrayList<>();
        int index;
        synchronized (sTracks) {
            index = indexOf(current);
            if (index < 0) {
                return result; // the loaded list isn't the one of this track: it won't be played next
            }
            for (int i = index + 1; i < sTracks.size(); i++) {
                result.add(sTracks.get(i));
            }
        }
        maybeLoadMore(index, null);
        return result;
    }

    /**
     * Next music: the user's queue first, then the YouTube Music queue.
     */
    @Nullable
    public static Video getNext(@Nullable Video current) {
        if (current == null) {
            return null;
        }
        Video queued = Playlist.instance().getNext();
        if (queued != null) {
            return null; // the regular queue handling applies
        }
        int index;
        Video nextVideo = null;
        synchronized (sTracks) {
            index = indexOf(current);
            if (index >= 0 && index + 1 < sTracks.size()) {
                nextVideo = toVideo(sTracks.get(index + 1));
            } else if (sRepeatMode == REPEAT_ALL && !sTracks.isEmpty()) {
                nextVideo = toVideo(sTracks.get(0));
            }
        }
        if (index >= 0) {
            maybeLoadMore(index, null);
        }
        return nextVideo;
    }

    /**
     * Previous music in the YouTube Music queue (when user's Playlist queue doesn't have one).
     */
    @Nullable
    public static Video getPrevious(@Nullable Video current) {
        if (current == null) {
            return null;
        }
        if (Playlist.instance().getPrevious() != null) {
            return null; // regular queue handling applies
        }
        synchronized (sTracks) {
            int index = indexOf(current);
            if (index > 0) {
                return toVideo(sTracks.get(index - 1));
            } else if (sRepeatMode == REPEAT_ALL && sTracks.size() > 1) {
                return toVideo(sTracks.get(sTracks.size() - 1));
            }
        }
        return null;
    }

    /**
     * Inserts a track right after the currently playing item in the user's queue.
     */
    public static void playNext(@Nullable MusicTrack track) {
        if (track == null || track.videoId == null) {
            return;
        }
        Video video = toVideo(track);
        video.fromQueue = true;
        Playlist.instance().next(video);
    }

    /**
     * Appends a track to the end of the user's queue.
     */
    public static void enqueue(@Nullable MusicTrack track) {
        if (track == null || track.videoId == null) {
            return;
        }
        Video video = toVideo(track);
        video.fromQueue = true;
        Playlist.instance().add(video);
    }

    public static boolean moveUp(@Nullable Video current, @Nullable MusicTrack track) {
        if (track == null) {
            return false;
        }
        synchronized (sTracks) {
            int cur = indexOf(current);
            int idx = sTracks.indexOf(track);
            int minIdx = cur >= 0 ? cur + 1 : 0;
            if (idx > minIdx) {
                Collections.swap(sTracks, idx, idx - 1);
                return true;
            }
        }
        return false;
    }

    public static boolean moveDown(@Nullable Video current, @Nullable MusicTrack track) {
        if (track == null) {
            return false;
        }
        synchronized (sTracks) {
            int cur = indexOf(current);
            int idx = sTracks.indexOf(track);
            int minIdx = cur >= 0 ? cur + 1 : 0;
            if (idx >= minIdx && idx < sTracks.size() - 1) {
                Collections.swap(sTracks, idx, idx + 1);
                return true;
            }
        }
        return false;
    }

    /**
     * Pre-warms MusicInfo + Lyrics for the upcoming track so transitions are near-instant.
     */
    public static void preloadNext(@Nullable Video current) {
        if (current == null || !MusicHelper.isMusic(current)) {
            return;
        }
        Video next = Playlist.instance().getNext();
        if (next == null) {
            next = getNext(current);
        }
        if (next == null || next.videoId == null || next.videoId.equals(sPreloadedId)) {
            return;
        }
        sPreloadedId = next.videoId;
        final Video target = next;
        Thread worker = new Thread(() -> {
            try {
                YtMusicApi.getMusicInfoFast(target.videoId);
                LyricsService.prefetch(target);
            } catch (Exception ignored) {
            }
        }, "SmartTube-MusicPreload");
        worker.setDaemon(true);
        worker.start();
    }

    public static void remove(MusicTrack track) {
        sTracks.remove(track);
    }

    public static Video toVideo(MusicTrack track) {
        Video video = Video.from(track.videoId);
        video.title = track.title;
        video.author = track.artist;
        video.secondTitle = track.artist;
        if (track.thumbnailUrl != null) {
            video.cardImageUrl = track.thumbnailUrl;
        }
        if (sListId != null) {
            video.playlistId = sListId;
        }
        return video;
    }

    private static int indexOf(@Nullable Video video) {
        if (video == null) {
            return -1;
        }
        String playedId = MusicHelper.getPlayedId(video);
        synchronized (sTracks) {
            for (int i = 0; i < sTracks.size(); i++) {
                String id = sTracks.get(i).videoId;
                if (id.equals(video.videoId) || id.equals(playedId)) {
                    return i;
                }
            }
        }
        return -1;
    }
}
