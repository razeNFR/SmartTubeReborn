package com.liskovsoft.smartyoutubetv2.tv.ui.playback.actions;

import android.content.Context;
import android.graphics.drawable.Drawable;

import androidx.core.content.ContextCompat;
import androidx.leanback.widget.PlaybackControlsRow.MultiAction;

import com.liskovsoft.smartyoutubetv2.tv.R;

/**
 * Music player: song version <-> official video (like YouTube Music's "Song / Video" switch)
 */
public class MusicVideoToggleAction extends MultiAction {
    public static final int INDEX_SONG = 0;
    public static final int INDEX_VIDEO = 1;

    public MusicVideoToggleAction(Context context) {
        super(R.id.action_music_video_toggle);

        Drawable[] drawables = new Drawable[2];
        drawables[INDEX_SONG] = ContextCompat.getDrawable(context, R.drawable.ic_gtv_song);
        drawables[INDEX_VIDEO] = ContextCompat.getDrawable(context, R.drawable.ic_gtv_music_video);
        setDrawables(drawables);

        String[] labels = new String[2];
        labels[INDEX_SONG] = context.getString(R.string.music_mode_song);
        labels[INDEX_VIDEO] = context.getString(R.string.music_mode_video);
        setLabels(labels);

        setIndex(INDEX_SONG);
    }
}
