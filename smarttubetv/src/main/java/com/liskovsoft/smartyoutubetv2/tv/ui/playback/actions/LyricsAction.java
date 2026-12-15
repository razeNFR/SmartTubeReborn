package com.liskovsoft.smartyoutubetv2.tv.ui.playback.actions;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.leanback.widget.PlaybackControlsRow.MultiAction;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;

/**
 * SmartTube Reborn: True ON/OFF Toggle Action for Floating Karaoke Lyrics (YouTube Music style).
 */
public class LyricsAction extends MultiAction {
    public static final int INDEX_OFF = 0;
    public static final int INDEX_ON = 1;

    public LyricsAction(Context context) {
        super(R.id.action_lyrics);

        Drawable baseOff = ContextCompat.getDrawable(context, R.drawable.ic_gtv_lyrics);
        Drawable baseOn = ContextCompat.getDrawable(context, R.drawable.ic_gtv_lyrics);

        Drawable[] drawables = new Drawable[2];
        if (baseOff != null) {
            Drawable offDrawable = DrawableCompat.wrap(baseOff.mutate());
            DrawableCompat.setTint(offDrawable, Color.WHITE);
            drawables[INDEX_OFF] = offDrawable;
        }
        if (baseOn != null) {
            Drawable onDrawable = DrawableCompat.wrap(baseOn.mutate());
            DrawableCompat.setTint(onDrawable, ModernCardStyle.getAccentColor(context));
            drawables[INDEX_ON] = onDrawable;
        }
        setDrawables(drawables);

        String[] labels = new String[2];
        labels[INDEX_OFF] = "Paroles : Désactivées";
        labels[INDEX_ON] = "Paroles : Activées";
        setLabels(labels);

        setIndex(INDEX_OFF);
    }
}
