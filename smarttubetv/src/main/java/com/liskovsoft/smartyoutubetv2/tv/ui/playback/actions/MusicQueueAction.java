package com.liskovsoft.smartyoutubetv2.tv.ui.playback.actions;

import android.content.Context;

import androidx.core.content.ContextCompat;
import androidx.leanback.widget.Action;

import com.liskovsoft.smartyoutubetv2.tv.R;

/**
 * Music player: opens the "Up next" panel
 */
public class MusicQueueAction extends Action {
    public MusicQueueAction(Context context) {
        super(R.id.action_music_queue);
        setIcon(ContextCompat.getDrawable(context, R.drawable.ic_gtv_up_next));
        setLabel1(context.getString(R.string.music_up_next));
    }
}
