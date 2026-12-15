package com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs;

import android.content.Context;

import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.ChannelUploadsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.SearchPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.base.BasePresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;
import com.liskovsoft.smartyoutubetv2.common.utils.LoadingManager;

public class VideoActionPresenter extends BasePresenter<Void> {
    private static final String TAG = VideoActionPresenter.class.getSimpleName();

    private VideoActionPresenter(Context context) {
        super(context);
    }

    public static VideoActionPresenter instance(Context context) {
        return new VideoActionPresenter(context);
    }

    public void apply(Video item) {
        if (item == null) {
            return;
        }

        // Show playlist contents in channel instead of instant playback
        if ("YTM_LOGIN".equals(item.channelId)) {
            // "Sign in to YouTube Music" card: in-app Google sign-in
            android.content.Intent intent = new android.content.Intent();
            intent.setClassName(getContext(), "com.liskovsoft.smartyoutubetv2.tv.ui.music.YtMusicLoginActivity");
            if (!(getContext() instanceof android.app.Activity)) {
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            getContext().startActivity(intent);
        } else if ("YTM_SEARCH".equals(item.channelId)) {
            SearchPresenter.instance(getContext()).startSearch(null);
        } else if (isMusicArtist(item)) {
            openMusicArtist(item);
        } else if (isMusicCollection(item)) {
            // YouTube Music album / playlist / mix: its page (cover, buttons, tracks)
            openMusicCollection(item);
        } else if (item.hasVideo() && !item.isBadgePlaylistInChannel()) {
            PlaybackPresenter.instance(getContext()).openVideo(item);
        } else if (item.hasChannel() || (item.belongsToChannelUploads() && item.hasNestedItems())) {
            MediaServiceManager.chooseChannelPresenter(getContext(), item);
        } else if (item.hasPlaylist() || item.hasNestedItems()) {
            if (item.belongsToMusic()) {
                startFistPlaylistItem(item);
            } else {
                ChannelUploadsPresenter.instance(getContext()).openChannel(item);
            }
        } else if (item.isChapter) {
            PlaybackPresenter.instance(getContext()).setPosition(item.startTimeMs);
        } else if (item.searchQuery != null ) {
            SearchPresenter.instance(getContext()).onSearch(item.searchQuery);
        } else {
            MessageHelpers.showMessage(getContext(), "Video item doesn't contain needed data!");
        }
    }

    private static boolean isMusicArtist(Video item) {
        if (!item.belongsToMusic() || item.hasVideo()) {
            return false;
        }
        String ch = item.channelId;
        if (ch == null || (!ch.startsWith("UC") && !ch.startsWith("MPLAUC"))) {
            return false;
        }
        return item.playlistId == null || item.playlistId.isEmpty();
    }

    private void openMusicArtist(Video item) {
        android.content.Intent intent = new android.content.Intent();
        intent.setClassName(getContext(), "com.liskovsoft.smartyoutubetv2.tv.ui.music.MusicArtistActivity");
        intent.putExtra("browse_id", item.channelId);
        intent.putExtra("title", item.getTitle());
        intent.putExtra("thumbnail", item.getCardImageUrl());
        if (!(getContext() instanceof android.app.Activity)) {
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        try {
            getContext().startActivity(intent);
        } catch (Exception e) {
            MediaServiceManager.chooseChannelPresenter(getContext(), item);
        }
    }

    private void openMusicSearch() {
        android.content.Intent intent = new android.content.Intent();
        intent.setClassName(getContext(), "com.liskovsoft.smartyoutubetv2.tv.ui.music.MusicSearchActivity");
        if (!(getContext() instanceof android.app.Activity)) {
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        try {
            getContext().startActivity(intent);
        } catch (Exception ignored) {
        }
    }

    private static boolean isMusicCollection(Video item) {
        if (!item.belongsToMusic()) {
            return false;
        }
        String id = getMusicCollectionId(item);
        if (id == null) {
            return false;
        }
        if (id.startsWith("RDAMVM") || id.startsWith("RDAMPL") || id.startsWith("RDEM")) {
            return false; // radio started from a song: just play the song
        }
        if (item.hasVideo()) {
            // A song (Quick picks, single...) often carries its album id: play the song.
            // Only a real playlist/mix card with a first video opens the page.
            // (YouTube Music cards are all typed "playlist", songs included: only the list id tells)
            String playlistId = item.playlistId != null ? item.playlistId : "";
            return playlistId.startsWith("RDCLAK") || playlistId.startsWith("RDTMAK");
        }
        // No video: album, playlist, mix card (a single opens and plays at once)
        return true;
    }

    private static String getMusicCollectionId(Video item) {
        if (item.channelId != null && (item.channelId.startsWith("MPREb_") || item.channelId.startsWith("VL")
                || item.channelId.startsWith("FE"))) {
            return item.channelId;
        }
        return item.playlistId != null && !item.playlistId.isEmpty() ? item.playlistId : null;
    }

    private void openMusicCollection(Video item) {
        android.content.Intent intent = new android.content.Intent();
        intent.setClassName(getContext(), "com.liskovsoft.smartyoutubetv2.tv.ui.music.MusicCollectionActivity");
        intent.putExtra("browse_id", getMusicCollectionId(item));
        intent.putExtra("title", item.getTitle());
        intent.putExtra("thumbnail", item.getCardImageUrl());
        if (!(getContext() instanceof android.app.Activity)) {
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        try {
            getContext().startActivity(intent);
        } catch (Exception e) {
            startFistPlaylistItem(item);
        }
    }

    private void startFistPlaylistItem(Video item) {
        if ((item.channelId == null || item.channelId.startsWith("MPREb_")) && item.playlistId != null) {
            item.channelId = item.playlistId.startsWith("VL") ? item.playlistId : "VL" + item.playlistId;
        }
        LoadingManager.showLoading(getContext(), true);
        LoadingManager.showLoading(getContext(), true);
        ChannelUploadsPresenter.instance(getContext()).obtainGroup(item, mediaGroup -> {
            LoadingManager.showLoading(getContext(), false);
            if (!mediaGroup.isEmpty()) {
                Video firstTrack = Video.from(mediaGroup.getMediaItems().get(0));
                if (firstTrack != null) {
                    if (firstTrack.playlistId == null && item.playlistId != null) {
                        firstTrack.playlistId = item.playlistId;
                    }
                    firstTrack.setGroup(item.getGroup());
                    PlaybackPresenter.instance(getContext()).openVideo(firstTrack);
                }
            }
        },
        e -> LoadingManager.showLoading(getContext(), false),
        () -> LoadingManager.showLoading(getContext(), false));
    }
}
