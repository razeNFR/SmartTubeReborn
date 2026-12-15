package com.liskovsoft.smartyoutubetv2.tv.ui.playback.actions;

import android.content.Context;

import androidx.core.content.ContextCompat;
import androidx.leanback.widget.Action;

import com.liskovsoft.smartyoutubetv2.tv.R;

/**
 * Google TV player: opens the panel with the less used buttons
 */
public class MoreAction extends Action {
    public MoreAction(Context context) {
        super(R.id.gtv_action_more);
        setIcon(ContextCompat.getDrawable(context, R.drawable.ic_gtv_more));
        setLabel1(context.getString(R.string.gtv_player_more));
    }
}
