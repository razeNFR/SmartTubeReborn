package com.liskovsoft.smartyoutubetv2.tv.ui.playback.other;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Playlist;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.MusicQueue;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import com.liskovsoft.youtubeapi.music.YtMusicApi.MusicTrack;

import java.util.ArrayList;
import java.util.List;

/**
 * Music player: "Up next" panel (Google TV glass aesthetic with pure monochrome vector icons).
 */
public final class GtvQueuePanel {
    private static final int MAX_YTM_ITEMS = 60;
    private final ViewGroup mRoot;
    private final Video mCurrent;
    private View mPanel;
    private View mPreviousFocus;
    private LinearLayout mList;

    public GtvQueuePanel(ViewGroup root, Video current) {
        mRoot = root;
        mCurrent = current;
    }

    public boolean isShown() {
        return mPanel != null;
    }

    public void show() {
        if (mPanel != null) {
            return;
        }

        Context context = mRoot.getContext();
        float density = context.getResources().getDisplayMetrics().density;

        mList = new LinearLayout(context);
        mList.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (12 * density);
        mList.setPadding(padding, padding, padding, padding);

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(false);
        scroll.setFocusable(true);
        scroll.setOnKeyListener(this::onKey);
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(20 * density);
        background.setColor(0xF5141720);
        background.setStroke(Math.max(1, (int) (1.2f * density)), ModernCardStyle.getAccentDimColor(context));
        scroll.setBackground(background);
        scroll.addView(mList);

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                (int) (468 * density), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END);
        params.rightMargin = (int) (28 * density);
        params.topMargin = (int) (28 * density);
        params.bottomMargin = (int) (28 * density);
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            scroll.setElevation(48 * density);
        }

        mPreviousFocus = mRoot.findFocus();
        mPanel = scroll;
        mRoot.addView(scroll, params);

        fill();

        MusicQueue.prepare(mCurrent, () -> {
            if (mPanel != null) {
                fill();
            }
        });
    }

    public void hide() {
        if (mPanel == null) {
            return;
        }

        mRoot.removeView(mPanel);
        mPanel = null;

        if (mPreviousFocus != null && androidx.core.view.ViewCompat.isAttachedToWindow(mPreviousFocus)) {
            mPreviousFocus.requestFocus();
        }
        mPreviousFocus = null;
    }

    private void fill() {
        Context context = mRoot.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        mList.removeAllViews();

        addHeader(context, context.getString(R.string.music_up_next), 22, density);
        addControlsBar(context, density);

        if (mCurrent != null && mCurrent.isRemote && mCurrent.remotePlaylistId != null) {
            addHeader(context, context.getString(R.string.music_queue_remote), 13, density);
        }

        View first = null;

        List<Video> queued = new ArrayList<>();
        List<Video> afterCurrent = Playlist.instance().getAllAfterCurrent();
        if (afterCurrent != null && Playlist.instance().getCurrent() != null) {
            queued.addAll(afterCurrent);
        }
        if (!queued.isEmpty()) {
            addHeader(context, context.getString(R.string.music_queue_yours), 15, density);
            for (int i = 0; i < queued.size(); i++) {
                final Video video = queued.get(i);
                final boolean canUp = i > 0;
                final boolean canDown = i < queued.size() - 1;
                View row = createRow(context, density, video.getTitle(), video.getAuthor(), null, video.getCardImageUrl(),
                        () -> play(video),
                        canUp ? () -> {
                            if (Playlist.instance().moveUp(video)) {
                                fill();
                            }
                        } : null,
                        canDown ? () -> {
                            if (Playlist.instance().moveDown(video)) {
                                fill();
                            }
                        } : null,
                        R.drawable.ic_gtv_close,
                        () -> {
                            Playlist.instance().remove(video);
                            fill();
                        });
                if (first == null) {
                    first = row;
                }
            }
        }

        List<MusicTrack> upcoming = MusicQueue.getUpcoming(mCurrent);
        if (!upcoming.isEmpty()) {
            addHeader(context, context.getString(R.string.music_queue_ytm), 15, density);
            int limit = Math.min(upcoming.size(), MAX_YTM_ITEMS);
            for (int i = 0; i < limit; i++) {
                final MusicTrack track = upcoming.get(i);
                final boolean canUp = i > 0;
                final boolean canDown = i < limit - 1;
                View row = createRow(context, density, track.title, track.artist, track.duration, track.thumbnailUrl,
                        () -> play(MusicQueue.toVideo(track)),
                        canUp ? () -> {
                            if (MusicQueue.moveUp(mCurrent, track)) {
                                fill();
                            }
                        } : null,
                        canDown ? () -> {
                            if (MusicQueue.moveDown(mCurrent, track)) {
                                fill();
                            }
                        } : null,
                        R.drawable.ic_gtv_up_next,
                        () -> {
                            Playlist.instance().next(MusicQueue.toVideo(track));
                            MusicQueue.remove(track);
                            MessageHelpers.showMessage(context, R.string.music_queue_added);
                            fill();
                        });
                if (first == null) {
                    first = row;
                }
            }
        }

        if (first == null) {
            addHeader(context, context.getString(queued.isEmpty() ? R.string.music_loading : R.string.music_queue_empty), 15, density);
            if (mPanel != null) {
                mPanel.requestFocus();
            }
        } else {
            first.requestFocus();
        }
    }

    private void addControlsBar(Context context, float density) {
        int accent = ModernCardStyle.getAccentColor(context);
        LinearLayout bar = new LinearLayout(context);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding((int) (6 * density), (int) (2 * density), (int) (6 * density), (int) (8 * density));

        boolean shuffleOn = MusicQueue.isShuffle();
        View shuffleBtn = createTogglePill(context, density, accent, R.drawable.ic_gtv_shuffle,
                context.getString(shuffleOn ? R.string.music_queue_shuffle_on : R.string.music_queue_shuffle_off),
                shuffleOn, () -> {
                    MusicQueue.setShuffle(!MusicQueue.isShuffle(), mCurrent);
                    fill();
                });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        slp.rightMargin = (int) (8 * density);
        bar.addView(shuffleBtn, slp);

        int repeatMode = MusicQueue.getRepeatMode();
        int repeatRes = repeatMode == MusicQueue.REPEAT_ONE
                ? R.string.music_queue_repeat_one
                : repeatMode == MusicQueue.REPEAT_ALL ? R.string.music_queue_repeat_all : R.string.music_queue_repeat_off;
        int repeatIcon = repeatMode == MusicQueue.REPEAT_ONE ? R.drawable.ic_gtv_repeat_one : R.drawable.ic_gtv_repeat;
        View repeatBtn = createTogglePill(context, density, accent, repeatIcon,
                context.getString(repeatRes),
                repeatMode != MusicQueue.REPEAT_OFF, () -> {
                    MusicQueue.cycleRepeatMode();
                    fill();
                });
        bar.addView(repeatBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mList.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private View createTogglePill(Context context, float density, int accent, @DrawableRes int iconRes,
                                  String text, boolean active, Runnable onClick) {
        LinearLayout pill = new LinearLayout(context);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER);
        pill.setFocusable(true);
        pill.setFocusableInTouchMode(true);
        pill.setPadding((int) (10 * density), (int) (8 * density), (int) (10 * density), (int) (8 * density));

        int baseFg = active ? accent : 0xFFE8EAED;

        ImageView icon = new ImageView(context);
        icon.setImageResource(iconRes);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setColorFilter(baseFg);
        int isz = (int) (16 * density);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(isz, isz);
        ilp.rightMargin = (int) (7 * density);
        pill.addView(icon, ilp);

        TextView label = new TextView(context);
        label.setText(text);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        label.setTypeface(Typeface.create("sans-serif-medium", active ? Typeface.BOLD : Typeface.NORMAL));
        label.setTextColor(baseFg);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        pill.addView(label);

        GradientDrawable normal = new GradientDrawable();
        normal.setCornerRadius(12 * density);
        normal.setColor(active ? ((accent & 0x00FFFFFF) | 0x26000000) : 0x1AFFFFFF);
        normal.setStroke(1, active ? accent : 0x26FFFFFF);

        GradientDrawable focused = new GradientDrawable();
        focused.setCornerRadius(12 * density);
        focused.setColor(accent);
        focused.setStroke(Math.max(2, (int) (1.5f * density)), 0xFFF1F3F4);

        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[] {android.R.attr.state_focused}, focused);
        bg.addState(new int[] {}, normal);
        pill.setBackground(bg);

        pill.setOnFocusChangeListener((v, hasFocus) -> {
            int fg = hasFocus ? 0xFF0B1A33 : baseFg;
            icon.setColorFilter(fg);
            label.setTextColor(fg);
        });
        pill.setOnClickListener(v -> onClick.run());
        pill.setOnKeyListener(this::onKey);
        return pill;
    }

    private void play(Video video) {
        hide();
        video.fromQueue = Playlist.instance().contains(video);
        PlaybackPresenter.instance(mRoot.getContext()).openVideo(video);
    }

    private void addHeader(Context context, String text, int sizeSp, float density) {
        TextView header = new TextView(context);
        header.setText(text);
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        header.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        header.setTextColor(sizeSp > 18 ? Color.WHITE : 0xFFAAB0BC);
        header.setPadding((int) (8 * density), (int) (10 * density), 0, (int) (6 * density));
        mList.addView(header);
    }

    private View createRow(Context context, float density, String title, String subtitle, String duration, String thumbUrl,
                           Runnable onClick, @Nullable Runnable onMoveUp, @Nullable Runnable onMoveDown,
                           @DrawableRes int actionIcon, Runnable onAction) {
        int accent = ModernCardStyle.getAccentColor(context);

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.HORIZONTAL);
        container.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setFocusableInTouchMode(true);
        row.setBackground(createFocusBackground(density, accent));
        int pad = (int) (8 * density);
        row.setPadding(pad, pad, pad, pad);

        ImageView thumb = new ImageView(context);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        int thumbSize = (int) (44 * density);
        row.addView(thumb, new LinearLayout.LayoutParams(thumbSize, thumbSize));
        if (thumbUrl != null) {
            Glide.with(context).load(thumbUrl).into(thumb);
        }

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textsParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        textsParams.setMarginStart((int) (10 * density));
        row.addView(texts, textsParams);

        TextView titleView = new TextView(context);
        titleView.setText(title != null ? title : "");
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        titleView.setTextColor(Color.WHITE);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(titleView);

        String sub = subtitle != null ? subtitle : "";
        if (duration != null && !duration.isEmpty()) {
            sub = sub.isEmpty() ? duration : sub + " · " + duration;
        }
        TextView subView = new TextView(context);
        subView.setText(sub);
        subView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        subView.setTextColor(0xFFAAB0BC);
        subView.setSingleLine(true);
        subView.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(subView);

        row.setOnFocusChangeListener((v, hasFocus) -> {
            titleView.setEllipsize(hasFocus ? TextUtils.TruncateAt.MARQUEE : TextUtils.TruncateAt.END);
            titleView.setMarqueeRepeatLimit(-1);
            titleView.setSelected(hasFocus);
        });
        row.setOnClickListener(v -> onClick.run());
        row.setOnKeyListener(this::onKey);
        container.addView(row, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        if (onMoveUp != null) {
            container.addView(createMiniIconButton(context, density, accent, R.drawable.ic_gtv_arrow_up, onMoveUp));
        }
        if (onMoveDown != null) {
            container.addView(createMiniIconButton(context, density, accent, R.drawable.ic_gtv_arrow_down, onMoveDown));
        }
        container.addView(createMiniIconButton(context, density, accent, actionIcon, onAction));

        mList.addView(container, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private View createMiniIconButton(Context context, float density, int accent, @DrawableRes int iconRes, Runnable onClick) {
        ImageView btn = new ImageView(context);
        btn.setImageResource(iconRes);
        btn.setColorFilter(0xFFBDC1C6);
        btn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(true);
        btn.setBackground(createFocusBackground(density, accent));
        int pad = (int) (8 * density);
        btn.setPadding(pad, pad, pad, pad);
        int sz = (int) (36 * density);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sz, sz);
        lp.setMarginStart((int) (3 * density));
        btn.setLayoutParams(lp);
        btn.setOnFocusChangeListener((v, hasFocus) -> btn.setColorFilter(hasFocus ? accent : 0xFFBDC1C6));
        btn.setOnClickListener(v -> onClick.run());
        btn.setOnKeyListener(this::onKey);
        return btn;
    }

    private static StateListDrawable createFocusBackground(float density, int accent) {
        GradientDrawable focused = new GradientDrawable();
        focused.setCornerRadius(12 * density);
        focused.setColor(0xFF23293A);
        focused.setStroke(Math.max(2, (int) (1.5f * density)), accent);

        StateListDrawable background = new StateListDrawable();
        background.addState(new int[] {android.R.attr.state_focused}, focused);
        background.addState(new int[] {}, new ColorDrawable(Color.TRANSPARENT));
        return background;
    }

    private boolean onKey(View v, int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                hide();
            }
            return true;
        }
        if (event.getAction() != KeyEvent.ACTION_DOWN) {
            return false;
        }
        int direction = keyCode == KeyEvent.KEYCODE_DPAD_UP ? View.FOCUS_UP : keyCode == KeyEvent.KEYCODE_DPAD_DOWN ? View.FOCUS_DOWN
                : keyCode == KeyEvent.KEYCODE_DPAD_LEFT ? View.FOCUS_LEFT : keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ? View.FOCUS_RIGHT : -1;
        if (direction != -1) {
            View next = v.focusSearch(direction);
            return next == null || !isInPanel(next);
        }
        return false;
    }

    private boolean isInPanel(View view) {
        for (View v = view; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
            if (v == mPanel) {
                return true;
            }
        }
        return false;
    }
}
