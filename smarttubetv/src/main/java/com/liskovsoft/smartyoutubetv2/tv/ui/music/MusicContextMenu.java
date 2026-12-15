package com.liskovsoft.smartyoutubetv2.tv.ui.music;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.MusicQueue;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import com.liskovsoft.youtubeapi.music.YtMusicApi;
import com.liskovsoft.youtubeapi.music.YtMusicApi.MusicInfo;
import com.liskovsoft.youtubeapi.music.YtMusicApi.MusicTrack;
import com.liskovsoft.youtubeapi.music.YtMusicAuth;

import java.util.List;

/**
 * Google TV glass long-press context menu for any YouTube Music track,
 * using crisp monochrome Google TV vector icons (zero emojis).
 */
public final class MusicContextMenu {
    private static final Handler sMain = new Handler(Looper.getMainLooper());

    public interface OnLikeChanged {
        void onLikeChanged(boolean liked);
    }

    private MusicContextMenu() {
    }

    public static void show(Activity activity, MusicTrack track, @Nullable String fallbackCover,
                            @Nullable String fallbackArtist, @Nullable String fallbackArtistBrowseId,
                            @Nullable OnLikeChanged onLikeChanged) {
        if (activity == null || activity.isFinishing() || track == null || track.videoId == null) {
            return;
        }
        float d = activity.getResources().getDisplayMetrics().density;
        int accent = ModernCardStyle.getAccentColor(activity);

        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setDimAmount(0.65f);
        }

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(d, 20), dp(d, 20), dp(d, 20), dp(d, 16));
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setCornerRadius(dp(d, 20));
        cardBg.setColor(0xF5151923);
        cardBg.setStroke(Math.max(1, dp(d, 1.2f)), (accent & 0x00FFFFFF) | 0x44000000);
        card.setBackground(cardBg);

        // Header: cover + title + artist
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(d, 4), 0, dp(d, 4), dp(d, 14));

        ImageView thumb = new ImageView(activity);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable thumbBg = new GradientDrawable();
        thumbBg.setCornerRadius(dp(d, 8));
        thumbBg.setColor(0xFF232836);
        thumb.setBackground(thumbBg);
        if (Build.VERSION.SDK_INT >= 21) {
            thumb.setClipToOutline(true);
        }
        String cover = track.thumbnailUrl != null ? track.thumbnailUrl : fallbackCover;
        if (cover != null && !cover.startsWith("ytm://")) {
            Glide.with(activity).load(cover).into(thumb);
        }
        header.addView(thumb, new LinearLayout.LayoutParams(dp(d, 52), dp(d, 52)));

        LinearLayout headerText = new LinearLayout(activity);
        headerText.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        hlp.leftMargin = dp(d, 14);
        header.addView(headerText, hlp);

        TextView titleView = makeText(activity, track.title != null ? track.title : "", 16, Color.WHITE, true);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        headerText.addView(titleView);

        String artistLabel = !TextUtils.isEmpty(track.artist) ? track.artist : fallbackArtist;
        if (!TextUtils.isEmpty(artistLabel)) {
            TextView subView = makeText(activity, artistLabel, 13, 0xFF9AA0A6, false);
            subView.setSingleLine(true);
            subView.setEllipsize(TextUtils.TruncateAt.END);
            headerText.addView(subView);
        }
        card.addView(header);

        View div = new View(activity);
        div.setBackgroundColor(0x1FFFFFFF);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        divLp.bottomMargin = dp(d, 10);
        card.addView(div, divLp);

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        card.addView(scroll, new LinearLayout.LayoutParams(dp(d, 400), ViewGroup.LayoutParams.WRAP_CONTENT));

        View firstBtn = addAction(activity, list, d, accent, R.drawable.ic_gtv_up_next,
                activity.getString(R.string.music_ctx_play_next), () -> {
                    dialog.dismiss();
                    MusicQueue.playNext(track);
                    MessageHelpers.showMessage(activity, R.string.music_queue_added);
                });

        addAction(activity, list, d, accent, R.drawable.ic_gtv_queue_add,
                activity.getString(R.string.music_ctx_add_queue), () -> {
                    dialog.dismiss();
                    MusicQueue.enqueue(track);
                    MessageHelpers.showMessage(activity, R.string.music_ctx_queued);
                });

        addAction(activity, list, d, accent, R.drawable.ic_gtv_radio,
                activity.getString(R.string.music_ctx_start_radio), () -> {
                    dialog.dismiss();
                    Video radio = MusicQueue.toVideo(track);
                    radio.playlistId = "RDAMVM" + track.videoId;
                    if (radio.cardImageUrl == null && fallbackCover != null && !fallbackCover.startsWith("ytm://")) {
                        radio.cardImageUrl = fallbackCover;
                    }
                    PlaybackPresenter.instance(activity).openVideo(radio);
                });

        addAction(activity, list, d, accent,
                track.liked ? R.drawable.ic_gtv_heart_filled : R.drawable.ic_gtv_heart,
                activity.getString(track.liked ? R.string.music_ctx_unlike : R.string.music_ctx_like), () -> {
                    dialog.dismiss();
                    if (!YtMusicAuth.isSignedIn()) {
                        MessageHelpers.showMessage(activity, R.string.music_ctx_action_failed);
                        return;
                    }
                    final boolean targetLike = !track.liked;
                    Thread t = new Thread(() -> {
                        boolean ok = YtMusicApi.setTrackLike(track.videoId, targetLike);
                        sMain.post(() -> {
                            if (ok) {
                                track.liked = targetLike;
                                MessageHelpers.showMessage(activity, targetLike ? R.string.music_ctx_liked : R.string.music_ctx_unliked);
                                if (onLikeChanged != null) {
                                    onLikeChanged.onLikeChanged(targetLike);
                                }
                            } else {
                                MessageHelpers.showMessage(activity, R.string.music_ctx_action_failed);
                            }
                        });
                    }, "SmartTube-LikeTrack");
                    t.setDaemon(true);
                    t.start();
                });

        addAction(activity, list, d, accent, R.drawable.ic_gtv_playlist_add,
                activity.getString(R.string.music_ctx_add_playlist), () -> {
                    dialog.dismiss();
                    showPlaylistPicker(activity, track);
                });

        final String artistBid = !TextUtils.isEmpty(track.artistBrowseId) ? track.artistBrowseId : fallbackArtistBrowseId;
        if (!TextUtils.isEmpty(artistBid) || !TextUtils.isEmpty(artistLabel)) {
            addAction(activity, list, d, accent, R.drawable.ic_gtv_artist,
                    activity.getString(R.string.music_ctx_go_artist), () -> {
                        dialog.dismiss();
                        if (!TextUtils.isEmpty(artistBid)) {
                            MusicArtistActivity.start(activity, artistBid, artistLabel, cover);
                        } else {
                            resolveAndOpenArtist(activity, track, artistLabel, cover);
                        }
                    });
        }

        if (!TextUtils.isEmpty(track.albumBrowseId)) {
            addAction(activity, list, d, accent, R.drawable.ic_gtv_album,
                    activity.getString(R.string.music_ctx_go_album), () -> {
                        dialog.dismiss();
                        MusicCollectionActivity.start(activity, track.albumBrowseId,
                                !TextUtils.isEmpty(track.album) ? track.album : track.title, cover);
                    });
        }

        dialog.setContentView(card);
        dialog.show();
        if (firstBtn != null) {
            firstBtn.requestFocus();
        }
    }

    private static void resolveAndOpenArtist(Activity activity, MusicTrack track, @Nullable String artistName, @Nullable String cover) {
        Thread t = new Thread(() -> {
            MusicInfo info = YtMusicApi.getMusicInfo(track.videoId);
            String bid = info != null ? info.artistBrowseId : null;
            if (bid == null && !TextUtils.isEmpty(artistName)) {
                List<YtMusicApi.MusicSearchItem> artists = YtMusicApi.searchMusic(artistName, YtMusicApi.SEARCH_ARTISTS);
                if (!artists.isEmpty() && artists.get(0).browseId != null) {
                    bid = artists.get(0).browseId;
                }
            }
            final String resolvedId = bid;
            final String resolvedName = info != null && !TextUtils.isEmpty(info.artist) ? info.artist : artistName;
            sMain.post(() -> {
                if (activity.isFinishing()) return;
                if (resolvedId != null) {
                    MusicArtistActivity.start(activity, resolvedId, resolvedName, cover);
                } else {
                    MessageHelpers.showMessage(activity, R.string.music_load_failed);
                }
            });
        }, "SmartTube-ResolveArtist");
        t.setDaemon(true);
        t.start();
    }

    private static void showPlaylistPicker(Activity activity, MusicTrack track) {
        if (!YtMusicAuth.isSignedIn()) {
            MessageHelpers.showMessage(activity, R.string.music_ctx_no_playlists);
            return;
        }
        float d = activity.getResources().getDisplayMetrics().density;
        int accent = ModernCardStyle.getAccentColor(activity);

        Dialog picker = new Dialog(activity);
        picker.requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (picker.getWindow() != null) {
            picker.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            picker.getWindow().setDimAmount(0.65f);
        }

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(d, 20), dp(d, 20), dp(d, 20), dp(d, 16));
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setCornerRadius(dp(d, 20));
        cardBg.setColor(0xF5151923);
        cardBg.setStroke(Math.max(1, dp(d, 1.2f)), (accent & 0x00FFFFFF) | 0x44000000);
        card.setBackground(cardBg);

        TextView header = makeText(activity, activity.getString(R.string.music_ctx_choose_playlist), 18, Color.WHITE, true);
        header.setPadding(dp(d, 4), 0, dp(d, 4), dp(d, 12));
        card.addView(header);

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        card.addView(scroll, new LinearLayout.LayoutParams(dp(d, 420), dp(d, 360)));

        TextView loading = makeText(activity, activity.getString(R.string.music_loading), 14, 0xFF9AA0A6, false);
        loading.setPadding(dp(d, 8), dp(d, 12), dp(d, 8), dp(d, 12));
        list.addView(loading);

        picker.setContentView(card);
        picker.show();

        Thread t = new Thread(() -> {
            List<String[]> playlists = YtMusicApi.getLibraryPlaylists();
            sMain.post(() -> {
                if (activity.isFinishing() || !picker.isShowing()) {
                    return;
                }
                list.removeAllViews();
                View first = null;
                for (String[] pl : playlists) {
                    String title = pl[0];
                    String browseId = pl[2];
                    if (browseId == null || "VLLM".equals(browseId) || browseId.startsWith("MPREb_")) {
                        continue;
                    }
                    View btn = addAction(activity, list, d, accent, R.drawable.ic_gtv_playlist_add, title, () -> {
                        picker.dismiss();
                        Thread addThread = new Thread(() -> {
                            boolean ok = YtMusicApi.addTrackToPlaylist(browseId, track.videoId);
                            sMain.post(() -> {
                                if (ok) {
                                    MessageHelpers.showMessage(activity, activity.getString(R.string.music_ctx_playlist_added, title));
                                } else {
                                    MessageHelpers.showMessage(activity, R.string.music_ctx_action_failed);
                                }
                            });
                        }, "SmartTube-AddToPlaylist");
                        addThread.setDaemon(true);
                        addThread.start();
                    });
                    if (first == null) {
                        first = btn;
                    }
                }
                if (first == null) {
                    TextView empty = makeText(activity, activity.getString(R.string.music_ctx_no_playlists), 14, 0xFF9AA0A6, false);
                    empty.setPadding(dp(d, 8), dp(d, 12), dp(d, 8), dp(d, 12));
                    list.addView(empty);
                } else {
                    first.requestFocus();
                }
            });
        }, "SmartTube-LoadPlaylists");
        t.setDaemon(true);
        t.start();
    }

    private static View addAction(Context ctx, LinearLayout parent, float d, int accent,
                                  @DrawableRes int iconRes, String label, Runnable onClick) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setFocusableInTouchMode(true);
        row.setPadding(dp(d, 14), dp(d, 11), dp(d, 14), dp(d, 11));

        GradientDrawable focused = new GradientDrawable();
        focused.setCornerRadius(dp(d, 12));
        focused.setColor(0xFF23293A);
        focused.setStroke(Math.max(2, dp(d, 1.5f)), accent);

        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[] {android.R.attr.state_focused}, focused);
        bg.addState(new int[] {}, new ColorDrawable(Color.TRANSPARENT));
        row.setBackground(bg);

        ImageView icon = new ImageView(ctx);
        icon.setImageResource(iconRes);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setColorFilter(0xFFBDC1C6);
        int iconSz = dp(d, 20);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(iconSz, iconSz);
        iconLp.rightMargin = dp(d, 14);
        row.addView(icon, iconLp);

        TextView text = makeText(ctx, label, 15, 0xFFE8EAED, false);
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        row.setOnFocusChangeListener((v, hasFocus) -> {
            icon.setColorFilter(hasFocus ? accent : 0xFFBDC1C6);
            text.setTextColor(hasFocus ? Color.WHITE : 0xFFE8EAED);
            text.setTypeface(Typeface.create("sans-serif-medium", hasFocus ? Typeface.BOLD : Typeface.NORMAL));
        });
        row.setOnClickListener(v -> onClick.run());

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(d, 4);
        parent.addView(row, lp);
        return row;
    }

    private static TextView makeText(Context ctx, String text, int sp, int color, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        tv.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        return tv;
    }

    private static int dp(float d, float v) {
        return Math.round(v * d);
    }
}
