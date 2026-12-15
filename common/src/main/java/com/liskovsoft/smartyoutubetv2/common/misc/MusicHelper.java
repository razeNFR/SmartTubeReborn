package com.liskovsoft.smartyoutubetv2.common.misc;

import android.content.Context;

import androidx.annotation.Nullable;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.youtubeapi.music.YtMusicApi;
import com.liskovsoft.youtubeapi.music.YtMusicApi.MusicInfo;
import com.liskovsoft.youtubeapi.music.YtMusicAuth;

import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Tells whether a video is music, from YouTube Music's own classification (not from the title).<br/>
 * Song (ATV): music, cover art display.<br/>
 * Official video (OMV): music, its song version is played instead (unless the user asked for the video).<br/>
 * User video (UGC): music only if filed under the Music category, shown as a video.<br/>
 * Anything else (podcasts included): a normal video.
 */
public final class MusicHelper {
    private static final String PREFS_NAME = "music_prefs";
    private static final String KEY_LYRICS_ENABLED = "lyrics_enabled";
    private static final String KEY_MINI_PLAYER_ENABLED = "mini_player_enabled";
    private static volatile boolean sMainTaskAlive;
    /**
     * Videos for which the user asked for the official video instead of the song version (this session)
     */
    private static final Set<String> sVideoModeIds = Collections.synchronizedSet(new HashSet<>());

    private MusicHelper() {
    }

    @Nullable
    public static MusicInfo getInfo(@Nullable Video video) {
        return video != null ? YtMusicApi.getCachedInfo(video.videoId) : null;
    }

    /**
     * Network call. Run off the main thread.
     */
    @Nullable
    public static MusicInfo loadInfo(@Nullable Video video) {
        if (video == null || video.videoId == null || video.isLive || video.isUpcoming || video.isShorts) {
            return null;
        }
        return YtMusicApi.getMusicInfo(video.videoId);
    }

    /**
     * Fast startup check: detects songs (ATV) and official music videos (OMV + audio swap)
     * without blocking normal UGC videos on a second sequential player request.
     */
    @Nullable
    public static MusicInfo loadInfoFast(@Nullable Video video) {
        if (video == null || video.videoId == null || video.isLive || video.isUpcoming || video.isShorts) {
            return null;
        }
        return YtMusicApi.getMusicInfoFast(video.videoId);
    }

    public static boolean isPendingUgcCategory(@Nullable Video video) {
        MusicInfo info = getInfo(video);
        return info != null && info.categoryPending;
    }

    public static boolean isMusic(@Nullable Video video) {
        if (video == null) {
            return false;
        }
        MusicInfo info = getInfo(video);
        if (info != null) {
            return info.isMusic;
        }
        // Not classified yet (no network): only near certain signs
        return isTopicChannel(video) || (video.getGroup() != null && video.getGroup().getType() == MediaGroup.TYPE_MUSIC && !isPodcastLike(video));
    }

    /**
     * Cover art display (TizenTube like): a song, or an official video played as its song version
     */
    public static boolean isAudioStage(@Nullable Video video) {
        if (video == null) {
            return false;
        }
        MusicInfo info = getInfo(video);
        if (info != null) {
            return info.isMusic && (info.isSong() || isAudioSwapped(video));
        }
        return isTopicChannel(video);
    }

    /**
     * An official video played as its song version
     */
    public static boolean isAudioSwapped(@Nullable Video video) {
        if (video == null) {
            return false;
        }
        MusicInfo info = getInfo(video);
        return info != null && info.isMusic && info.isOfficialVideo() && info.hasAudioVersion() && !isVideoMode(video.videoId);
    }

    /**
     * The id of the stream really played (the song version of an official video)
     */
    public static String getPlayedId(@Nullable Video video) {
        if (video == null) {
            return null;
        }
        MusicInfo info = getInfo(video);
        return isAudioSwapped(video) && info != null ? info.audioVideoId : video.videoId;
    }

    /**
     * Track id reported to YouTube Music history: always prefers the official song (ATV) id over the clip (OMV) id,
     * even if the user toggled to video mode, so Google logs an audio track listen instead of a music video view.
     */
    @Nullable
    public static String getMusicHistoryId(@Nullable Video video) {
        if (video == null) {
            return null;
        }
        MusicInfo info = getInfo(video);
        return info != null && info.hasAudioVersion() ? info.audioVideoId : video.videoId;
    }

    @Nullable
    public static String getActiveMusicSlot() {
        return YtMusicAuth.getActiveSessionKey();
    }

    public static boolean canToggleVideoMode(@Nullable Video video) {
        MusicInfo info = getInfo(video);
        return info != null && info.isMusic && info.isOfficialVideo() && info.hasAudioVersion();
    }

    public static boolean isVideoMode(@Nullable String videoId) {
        return videoId != null && sVideoModeIds.contains(videoId);
    }

    public static void setVideoMode(@Nullable String videoId, boolean videoMode) {
        if (videoId == null) {
            return;
        }
        if (videoMode) {
            sVideoModeIds.add(videoId);
        } else {
            sVideoModeIds.remove(videoId);
        }
    }

    public static String getTitle(@Nullable Video video) {
        MusicInfo info = getInfo(video);
        if (info != null && info.title != null && !info.title.isEmpty()) {
            return info.isOfficialVideo() || TYPE_UGC(info) ? YtMusicApi.cleanTitle(info.title, info.artist) : info.title;
        }
        return video != null && video.getTitle() != null ? video.getTitle() : "";
    }

    public static String getArtist(@Nullable Video video) {
        MusicInfo info = getInfo(video);
        if (info != null && info.artist != null && !info.artist.isEmpty()) {
            return YtMusicApi.cleanArtist(info.artist);
        }
        return video != null && video.getAuthor() != null ? YtMusicApi.cleanArtist(video.getAuthor()) : "";
    }

    private static boolean TYPE_UGC(MusicInfo info) {
        return YtMusicApi.TYPE_USER_VIDEO.equals(info.type);
    }

    private static boolean isTopicChannel(Video video) {
        String author = video.getAuthor() != null ? video.getAuthor().toLowerCase(Locale.ROOT) : "";
        String secondTitle = video.getSecondTitle() != null ? video.getSecondTitle().toString().toLowerCase(Locale.ROOT) : "";
        return author.endsWith("- topic") || secondTitle.contains("- topic");
    }

    private static boolean isPodcastLike(Video video) {
        String secondTitle = video.getSecondTitle() != null ? video.getSecondTitle().toString().toLowerCase(Locale.ROOT) : "";
        return secondTitle.contains("podcast") || secondTitle.contains("épisode") || secondTitle.contains("episode");
    }

    // region Lyrics switch (remembered, music only)

    public static boolean isLyricsEnabled(Context context) {
        return context != null && context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_LYRICS_ENABLED, false);
    }

    public static void setLyricsEnabled(Context context, boolean enabled) {
        if (context != null) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_LYRICS_ENABLED, enabled).apply();
        }
    }

    public static boolean isMiniPlayerEnabled(Context context) {
        return context != null && context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_MINI_PLAYER_ENABLED, true);
    }

    public static void setMiniPlayerEnabled(Context context, boolean enabled) {
        if (context != null) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_MINI_PLAYER_ENABLED, enabled).apply();
        }
    }

    public static void setMainTaskAlive(boolean alive) {
        sMainTaskAlive = alive;
    }

    public static boolean isMainTaskAlive() {
        return sMainTaskAlive;
    }

    // endregion
}
