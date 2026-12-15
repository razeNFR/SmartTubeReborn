package com.liskovsoft.smartyoutubetv2.tv.ui.music;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.fragment.app.FragmentActivity;
import androidx.leanback.widget.VerticalGridView;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.RequestOptions;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.gtv.GtvBackground;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import com.liskovsoft.youtubeapi.music.YtMusicApi;
import com.liskovsoft.youtubeapi.music.YtMusicApi.MusicSearchItem;
import com.liskovsoft.youtubeapi.music.YtMusicApi.MusicTrack;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Dedicated YouTube Music Search screen (WEB_REMIX search) with pure Google TV monochrome vector icons.
 */
public class MusicSearchActivity extends FragmentActivity {
    private static final int[] FILTER_TYPES = {
            YtMusicApi.SEARCH_ALL,
            YtMusicApi.SEARCH_SONGS,
            YtMusicApi.SEARCH_VIDEOS,
            YtMusicApi.SEARCH_ALBUMS,
            YtMusicApi.SEARCH_ARTISTS,
            YtMusicApi.SEARCH_PLAYLISTS
    };
    private static final int[] FILTER_LABELS = {
            R.string.music_search_tab_all,
            R.string.music_search_tab_songs,
            R.string.music_search_tab_videos,
            R.string.music_search_tab_albums,
            R.string.music_search_tab_artists,
            R.string.music_search_tab_playlists
    };

    private float mDensity;
    private int mAccent;
    private EditText mInput;
    private TextView[] mTabViews;
    private int mSelectedFilterIndex = 0;
    private VerticalGridView mResultsView;
    private TextView mStatus;
    private final List<MusicSearchItem> mItems = new ArrayList<>();
    private ResultsAdapter mAdapter;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final AtomicLong mSearchSeq = new AtomicLong(0);
    private Runnable mPendingSearch;

    public static void start(Context context) {
        if (context == null) {
            return;
        }
        Intent intent = new Intent(context, MusicSearchActivity.class);
        if (!(context instanceof android.app.Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mDensity = getResources().getDisplayMetrics().density;
        mAccent = ModernCardStyle.getAccentColor(this);
        com.liskovsoft.smartyoutubetv2.common.misc.MusicHelper.setMainTaskAlive(true);
        setContentView(buildLayout());
        mInput.requestFocus();
    }

    @Override
    protected void onDestroy() {
        if (mPendingSearch != null) {
            mHandler.removeCallbacks(mPendingSearch);
        }
        mSearchSeq.incrementAndGet();
        super.onDestroy();
    }

    private View buildLayout() {
        FrameLayout root = new FrameLayout(this);
        root.setBackground(GtvBackground.create(this));

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(56), dp(34), dp(56), dp(24));
        root.addView(container, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Header title with monochrome search vector
        LinearLayout headingRow = new LinearLayout(this);
        headingRow.setOrientation(LinearLayout.HORIZONTAL);
        headingRow.setGravity(Gravity.CENTER_VERTICAL);
        headingRow.setPadding(0, 0, 0, dp(16));

        ImageView headIcon = new ImageView(this);
        headIcon.setImageResource(R.drawable.ic_gtv_search);
        headIcon.setColorFilter(mAccent);
        LinearLayout.LayoutParams hiLp = new LinearLayout.LayoutParams(dp(24), dp(24));
        hiLp.rightMargin = dp(12);
        headingRow.addView(headIcon, hiLp);

        TextView heading = makeText(22, Color.WHITE, true);
        heading.setText(R.string.music_search_chip);
        headingRow.addView(heading);
        container.addView(headingRow);

        // Search input bar
        LinearLayout searchBar = new LinearLayout(this);
        searchBar.setOrientation(LinearLayout.HORIZONTAL);
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setPadding(dp(16), dp(6), dp(10), dp(6));
        GradientDrawable barBg = new GradientDrawable();
        barBg.setCornerRadius(dp(16));
        barBg.setColor(0xFF1B1E26);
        barBg.setStroke(dp(1.5f), 0x33FFFFFF);
        searchBar.setBackground(barBg);

        ImageView barIcon = new ImageView(this);
        barIcon.setImageResource(R.drawable.ic_gtv_search);
        barIcon.setColorFilter(0xFF9AA0A6);
        LinearLayout.LayoutParams biLp = new LinearLayout.LayoutParams(dp(20), dp(20));
        biLp.rightMargin = dp(12);
        searchBar.addView(barIcon, biLp);

        mInput = new EditText(this);
        mInput.setHint(R.string.music_search_hint);
        mInput.setHintTextColor(0xFF7D8590);
        mInput.setTextColor(Color.WHITE);
        mInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        mInput.setSingleLine(true);
        mInput.setBackground(null);
        mInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        mInput.setOnFocusChangeListener((v, hasFocus) -> {
            barBg.setStroke(dp(hasFocus ? 2f : 1.2f), hasFocus ? mAccent : 0x33FFFFFF);
            barIcon.setColorFilter(hasFocus ? mAccent : 0xFF9AA0A6);
            searchBar.setBackground(barBg);
        });
        mInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                triggerSearchNow();
                return true;
            }
            return false;
        });
        mInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                scheduleDebouncedSearch();
            }
        });
        searchBar.addView(mInput, new LinearLayout.LayoutParams(0, dp(42), 1f));

        ImageView clearBtn = new ImageView(this);
        clearBtn.setImageResource(R.drawable.ic_gtv_close);
        clearBtn.setColorFilter(0xFFBDC1C6);
        clearBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        clearBtn.setFocusable(true);
        clearBtn.setFocusableInTouchMode(true);
        clearBtn.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable clrFocus = new GradientDrawable();
        clrFocus.setCornerRadius(dp(10));
        clrFocus.setColor(mAccent);
        StateListDrawable clrBg = new StateListDrawable();
        clrBg.addState(new int[] {android.R.attr.state_focused}, clrFocus);
        clrBg.addState(new int[] {}, new ColorDrawable(Color.TRANSPARENT));
        clearBtn.setBackground(clrBg);
        clearBtn.setOnFocusChangeListener((v, hasFocus) -> clearBtn.setColorFilter(hasFocus ? 0xFF0B1A33 : 0xFFBDC1C6));
        clearBtn.setOnClickListener(v -> {
            mInput.setText("");
            mInput.requestFocus();
        });
        searchBar.addView(clearBtn, new LinearLayout.LayoutParams(dp(38), dp(38)));

        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.bottomMargin = dp(14);
        container.addView(searchBar, barLp);

        // Filter Chips row
        HorizontalScrollView tabsScroll = new HorizontalScrollView(this);
        tabsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tabsRow = new LinearLayout(this);
        tabsRow.setOrientation(LinearLayout.HORIZONTAL);
        tabsScroll.addView(tabsRow);

        mTabViews = new TextView[FILTER_TYPES.length];
        for (int i = 0; i < FILTER_TYPES.length; i++) {
            final int idx = i;
            TextView tab = makeText(13, Color.WHITE, false);
            tab.setText(FILTER_LABELS[i]);
            tab.setGravity(Gravity.CENTER);
            tab.setFocusable(true);
            tab.setFocusableInTouchMode(true);
            tab.setPadding(dp(16), dp(7), dp(16), dp(7));
            mTabViews[i] = tab;
            styleTab(tab, idx == mSelectedFilterIndex, false);
            tab.setOnFocusChangeListener((v, hasFocus) -> restyleTabs());
            tab.setOnClickListener(v -> {
                mSelectedFilterIndex = idx;
                restyleTabs();
                triggerSearchNow();
            });
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
            tlp.rightMargin = dp(10);
            tabsRow.addView(tab, tlp);
        }
        LinearLayout.LayoutParams tabsLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabsLp.bottomMargin = dp(16);
        container.addView(tabsScroll, tabsLp);

        // Results + Status area
        FrameLayout content = new FrameLayout(this);
        container.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        mResultsView = new VerticalGridView(this);
        mResultsView.setNumColumns(1);
        mResultsView.setClipToPadding(false);
        mResultsView.setPadding(0, dp(4), 0, dp(32));
        mResultsView.setWindowAlignment(VerticalGridView.WINDOW_ALIGN_BOTH_EDGE);
        mResultsView.setWindowAlignmentOffsetPercent(28f);
        mAdapter = new ResultsAdapter(mItems);
        mResultsView.setAdapter(mAdapter);
        content.addView(mResultsView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mStatus = makeText(15, 0xFF9AA0A6, false);
        mStatus.setText(R.string.music_search_empty);
        mStatus.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams stLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.gravity = Gravity.CENTER;
        content.addView(mStatus, stLp);

        return root;
    }

    private void restyleTabs() {
        for (int i = 0; i < mTabViews.length; i++) {
            styleTab(mTabViews[i], i == mSelectedFilterIndex, mTabViews[i].isFocused());
        }
    }

    private void styleTab(TextView tab, boolean selected, boolean focused) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(9));
        if (focused) {
            bg.setColor(mAccent);
            tab.setTextColor(0xFF0B1A33);
            tab.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        } else if (selected) {
            bg.setColor(Color.WHITE);
            tab.setTextColor(0xFF0B0E14);
            tab.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        } else {
            bg.setColor(0x1FFFFFFF);
            bg.setStroke(1, 0x1AFFFFFF);
            tab.setTextColor(0xE6FFFFFF);
            tab.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
        tab.setBackground(bg);
    }

    private void scheduleDebouncedSearch() {
        if (mPendingSearch != null) {
            mHandler.removeCallbacks(mPendingSearch);
        }
        String q = mInput.getText() != null ? mInput.getText().toString().trim() : "";
        if (q.isEmpty()) {
            mSearchSeq.incrementAndGet();
            mItems.clear();
            mAdapter.notifyDataSetChanged();
            mStatus.setText(R.string.music_search_empty);
            mStatus.setVisibility(View.VISIBLE);
            return;
        }
        mPendingSearch = this::triggerSearchNow;
        mHandler.postDelayed(mPendingSearch, 380);
    }

    private void triggerSearchNow() {
        if (mPendingSearch != null) {
            mHandler.removeCallbacks(mPendingSearch);
        }
        String query = mInput.getText() != null ? mInput.getText().toString().trim() : "";
        if (query.isEmpty()) {
            return;
        }
        final long seq = mSearchSeq.incrementAndGet();
        final int filter = FILTER_TYPES[mSelectedFilterIndex];
        mStatus.setText(R.string.music_loading);
        mStatus.setVisibility(View.VISIBLE);

        Thread worker = new Thread(() -> {
            List<MusicSearchItem> results = YtMusicApi.searchMusic(query, filter);
            runOnUiThread(() -> {
                if (seq != mSearchSeq.get() || isFinishing()) {
                    return;
                }
                mItems.clear();
                mItems.addAll(results);
                mAdapter.notifyDataSetChanged();
                if (mItems.isEmpty()) {
                    mStatus.setText(R.string.music_search_no_results);
                    mStatus.setVisibility(View.VISIBLE);
                } else {
                    mStatus.setVisibility(View.GONE);
                }
            });
        }, "SmartTube-MusicSearch");
        worker.setDaemon(true);
        worker.start();
    }

    private void onItemClick(MusicSearchItem item) {
        if (item.kind == MusicSearchItem.KIND_ARTIST && !TextUtils.isEmpty(item.browseId)) {
            MusicArtistActivity.start(this, item.browseId, item.title, item.thumbnailUrl);
        } else if ((item.kind == MusicSearchItem.KIND_ALBUM || item.kind == MusicSearchItem.KIND_PLAYLIST)
                && !TextUtils.isEmpty(item.browseId)) {
            MusicCollectionActivity.start(this, item.browseId, item.title, item.thumbnailUrl);
        } else if (!TextUtils.isEmpty(item.videoId)) {
            Video v = Video.from(item.videoId);
            v.title = item.title;
            v.author = !TextUtils.isEmpty(item.artist) ? item.artist : item.subtitle;
            v.secondTitle = item.subtitle;
            v.cardImageUrl = item.thumbnailUrl;
            if (!TextUtils.isEmpty(item.playlistId)) {
                v.playlistId = item.playlistId;
            }
            PlaybackPresenter.instance(this).openVideo(v);
        }
    }

    private void onItemLongClick(MusicSearchItem item) {
        if (TextUtils.isEmpty(item.videoId)) {
            return;
        }
        MusicTrack track = new MusicTrack();
        track.videoId = item.videoId;
        track.title = item.title;
        track.artist = item.artist;
        track.album = item.album;
        track.duration = item.duration;
        track.thumbnailUrl = item.thumbnailUrl;
        track.artistBrowseId = item.artistBrowseId;
        track.albumBrowseId = item.albumBrowseId;
        MusicContextMenu.show(this, track, item.thumbnailUrl, item.artist, item.artistBrowseId, null);
    }

    private String kindLabel(int kind) {
        switch (kind) {
            case MusicSearchItem.KIND_VIDEO: return getString(R.string.music_kind_video);
            case MusicSearchItem.KIND_ALBUM: return getString(R.string.music_kind_album);
            case MusicSearchItem.KIND_ARTIST: return getString(R.string.music_kind_artist);
            case MusicSearchItem.KIND_PLAYLIST: return getString(R.string.music_kind_playlist);
            default: return getString(R.string.music_kind_song);
        }
    }

    private TextView makeText(int sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        tv.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        return tv;
    }

    private int dp(float v) {
        return Math.round(v * mDensity);
    }

    private final class ResultsAdapter extends RecyclerView.Adapter<ResultsAdapter.Holder> {
        private final List<MusicSearchItem> mList;

        ResultsAdapter(List<MusicSearchItem> list) {
            mList = list;
        }

        final class Holder extends RecyclerView.ViewHolder {
            final ImageView thumb;
            final TextView title;
            final TextView subtitle;
            final TextView badge;

            Holder(LinearLayout row, ImageView thumb, TextView title, TextView subtitle, TextView badge) {
                super(row);
                this.thumb = thumb;
                this.title = title;
                this.subtitle = subtitle;
                this.badge = badge;
            }
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LinearLayout row = new LinearLayout(MusicSearchActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setFocusable(true);
            row.setFocusableInTouchMode(true);
            row.setPadding(dp(14), dp(10), dp(16), dp(10));
            GradientDrawable focused = new GradientDrawable();
            focused.setCornerRadius(dp(12));
            focused.setColor(0xFF23293A);
            focused.setStroke(Math.max(2, dp(1.5f)), mAccent);
            StateListDrawable bg = new StateListDrawable();
            bg.addState(new int[] {android.R.attr.state_focused}, focused);
            bg.addState(new int[] {}, new ColorDrawable(Color.TRANSPARENT));
            row.setBackground(bg);
            row.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            ImageView thumb = new ImageView(MusicSearchActivity.this);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable thumbBg = new GradientDrawable();
            thumbBg.setCornerRadius(dp(8));
            thumbBg.setColor(0xFF1B1E26);
            thumb.setBackground(thumbBg);
            if (Build.VERSION.SDK_INT >= 21) {
                thumb.setClipToOutline(true);
            }
            row.addView(thumb, new LinearLayout.LayoutParams(dp(48), dp(48)));

            LinearLayout texts = new LinearLayout(MusicSearchActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tlp.leftMargin = dp(16);
            row.addView(texts, tlp);

            TextView title = makeText(16, Color.WHITE, true);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(title);

            TextView subtitle = makeText(13, 0xFF9AA0A6, false);
            subtitle.setSingleLine(true);
            subtitle.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(subtitle);

            TextView badge = makeText(11, 0xFFBDC1C6, true);
            badge.setPadding(dp(10), dp(4), dp(10), dp(4));
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setCornerRadius(dp(8));
            badgeBg.setColor(0x22FFFFFF);
            badge.setBackground(badgeBg);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.leftMargin = dp(12);
            row.addView(badge, blp);

            row.setOnFocusChangeListener((v, hasFocus) -> {
                title.setEllipsize(hasFocus ? TextUtils.TruncateAt.MARQUEE : TextUtils.TruncateAt.END);
                title.setMarqueeRepeatLimit(-1);
                title.setSelected(hasFocus);
            });

            return new Holder(row, thumb, title, subtitle, badge);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            MusicSearchItem item = mList.get(position);
            holder.title.setText(item.title);
            holder.subtitle.setText(!TextUtils.isEmpty(item.subtitle) ? item.subtitle : "");
            holder.subtitle.setVisibility(TextUtils.isEmpty(item.subtitle) ? View.GONE : View.VISIBLE);
            holder.badge.setText(kindLabel(item.kind));

            if (!TextUtils.isEmpty(item.thumbnailUrl)) {
                if (item.kind == MusicSearchItem.KIND_ARTIST) {
                    Glide.with(MusicSearchActivity.this).load(item.thumbnailUrl)
                            .apply(RequestOptions.circleCropTransform()).into(holder.thumb);
                } else {
                    Glide.with(MusicSearchActivity.this).load(item.thumbnailUrl).into(holder.thumb);
                }
            } else {
                Glide.with(MusicSearchActivity.this).clear(holder.thumb);
            }

            holder.itemView.setOnClickListener(v -> {
                int pos = holder.getAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) {
                    onItemClick(mList.get(pos));
                }
            });
            holder.itemView.setOnLongClickListener(v -> {
                int pos = holder.getAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) {
                    onItemLongClick(mList.get(pos));
                    return true;
                }
                return false;
            });
        }

        @Override
        public int getItemCount() {
            return mList.size();
        }
    }
}
