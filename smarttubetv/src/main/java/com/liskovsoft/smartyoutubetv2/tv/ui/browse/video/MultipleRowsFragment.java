package com.liskovsoft.smartyoutubetv2.tv.ui.browse.video;

import com.liskovsoft.smartyoutubetv2.tv.presenter.MusicGridRowPresenter;
import android.os.Bundle;
import android.widget.Toast;
import androidx.annotation.Nullable;
import androidx.leanback.app.RowsSupportFragment;
import androidx.leanback.widget.ArrayObjectAdapter;
import androidx.leanback.widget.ClassPresenterSelector;
import androidx.leanback.widget.HeaderItem;
import androidx.leanback.widget.ListRow;
import androidx.leanback.widget.ListRowPresenter;
import androidx.leanback.widget.FocusHighlight;
import androidx.leanback.widget.OnItemViewSelectedListener;
import androidx.leanback.widget.Presenter;
import androidx.leanback.widget.Row;
import androidx.leanback.widget.RowPresenter;
import androidx.leanback.widget.RowPresenter.ViewHolder;
import androidx.recyclerview.widget.RecyclerView;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.interfaces.VideoGroupPresenter;
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.tv.adapter.VideoGroupObjectAdapter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.ChannelHeaderPresenter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.GtvRowHeaderPresenter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.ChannelHeaderPresenter.ChannelHeaderCallback;
import com.liskovsoft.smartyoutubetv2.tv.presenter.MusicCardPresenter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.MusicQuickPickCardPresenter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.base.LongClickPresenter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.MusicMoodHeaderPresenter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.MusicMoodHeaderPresenter.MusicMoodRow;
import com.liskovsoft.smartyoutubetv2.tv.presenter.MusicSignInBannerPresenter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.MusicSignInBannerPresenter.MusicSignInBannerRow;
import com.liskovsoft.smartyoutubetv2.tv.presenter.ShortsCardPresenter;
import com.liskovsoft.youtubeapi.music.YtMusicAuth;
import com.liskovsoft.youtubeapi.service.YouTubeContentService;
import com.liskovsoft.youtubeapi.service.YouTubeSignInService;
import com.liskovsoft.smartyoutubetv2.tv.presenter.VideoCardPresenter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.CustomListRowPresenter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.base.OnItemLongPressedListener;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.browse.BrowseFragment;
import com.liskovsoft.smartyoutubetv2.tv.ui.browse.interfaces.VideoSection;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.gtv.GtvHeroView;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import com.liskovsoft.smartyoutubetv2.tv.ui.common.LeanbackActivity;
import com.liskovsoft.smartyoutubetv2.tv.ui.common.UriBackgroundManager;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public abstract class MultipleRowsFragment extends RowsSupportFragment implements VideoSection {
    private static final float ROWS_TOP_GTV = GtvHeroView.ROWS_TOP;
    private static final int ROWS_CLIP_MARGIN_DP = 48;
    private int mOriginPaddingLeft = -1;
    private static final String TAG = MultipleRowsFragment.class.getSimpleName();
    private UriBackgroundManager mBackgroundManager;
    private ArrayObjectAdapter mRowsAdapter;
    private ListRowPresenter mRowPresenter;
    private Map<Integer, VideoGroupObjectAdapter> mVideoGroupAdapters;
    private final List<VideoGroup> mPendingUpdates = new ArrayList<>();
    private VideoGroupPresenter mMainPresenter;
    private VideoCardPresenter mCardPresenter;
    private ShortsCardPresenter mShortsPresenter;
    private MusicCardPresenter mMusicPresenter;
    private MusicQuickPickCardPresenter mMusicQuickPickPresenter;
    private MusicMoodRow mMusicMoodRow;
    private MusicSignInBannerRow mMusicSignInBannerRow;
    private boolean mIsMusicMode;
    private int mSelectedRowIndex = -1;
    private ChannelHeaderCallback mChannelHeaderCallback;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        
        mMainPresenter = getMainPresenter();
        mCardPresenter = new VideoCardPresenter();
        mShortsPresenter = new ShortsCardPresenter();
        mMusicPresenter = new MusicCardPresenter();
        mMusicQuickPickPresenter = new MusicQuickPickCardPresenter();
        mBackgroundManager = ((LeanbackActivity) getActivity()).getBackgroundManager();

        setupAdapter();
        setupEventListeners();
        applyPendingUpdates();
    }

    /**
     * Google TV: the selected row sits below the big presentation of the focused video
     */
    public void setMusicMode(boolean musicMode) {
        if (mIsMusicMode != musicMode) {
            mIsMusicMode = musicMode;
            setAlignment(0);
        }
    }

    @Override
    public void setAlignment(int windowAlignOffsetFromTop) {
        boolean isModern = getContext() != null && getParentFragment() instanceof BrowseFragment && ModernCardStyle.isEnabled(getContext());
        boolean isMusic = mIsMusicMode || mMusicMoodRow != null;

        if (isModern) {
            if (isMusic) {
                windowAlignOffsetFromTop = (int) (getResources().getDisplayMetrics().density * 130);
            } else {
                windowAlignOffsetFromTop = (int) (getResources().getDisplayMetrics().heightPixels * ROWS_TOP_GTV);
            }
        }

        super.setAlignment(windowAlignOffsetFromTop);

        // The rows above the selected one are hidden (they would cover the big presentation)
        if (isModern && getVerticalGridView() != null) {
            int topEdge = isMusic
                    ? (int) (getResources().getDisplayMetrics().density * 24)
                    : windowAlignOffsetFromTop - (int) (getResources().getDisplayMetrics().density * ROWS_CLIP_MARGIN_DP);
            if (mOriginPaddingLeft == -1) {
                mOriginPaddingLeft = getVerticalGridView().getPaddingLeft();
            }
            // Room for the icon rail on the left
            int paddingLeft = mOriginPaddingLeft + getResources().getDimensionPixelSize(R.dimen.gtv_rail_width);
            // No bottom padding: the next row peeks at the bottom of the screen
            getVerticalGridView().setPadding(paddingLeft, Math.max(topEdge, 0),
                    getVerticalGridView().getPaddingRight(), 0);
            getVerticalGridView().setClipToPadding(!isMusic);
        }
    }

    protected void addHeader(ChannelHeaderCallback callback) {
        mChannelHeaderCallback = callback;
    }

    protected abstract VideoGroupPresenter getMainPresenter();

    private void applyPendingUpdates() {
        // prevent modification within update method
        List<VideoGroup> copyArray = new ArrayList<>(mPendingUpdates);

        mPendingUpdates.clear();

        for (VideoGroup group : copyArray) {
            update(group);
        }
    }

    private void setupAdapter() {
        if (mVideoGroupAdapters == null) {
            mVideoGroupAdapters = new HashMap<>();
        }

        if (mRowsAdapter == null) {
            // Google TV: lighter zoom, the focused card doesn't touch its neighbours
            mRowPresenter = ModernCardStyle.isEnabled(getContext()) ?
                    new CustomListRowPresenter(FocusHighlight.ZOOM_FACTOR_XSMALL) : new CustomListRowPresenter();
            if (ModernCardStyle.isEnabled(getContext())) {
                mRowPresenter.setHeaderPresenter(new GtvRowHeaderPresenter());
            }
            mRowPresenter.enableChildRoundedCorners(getMainUIData().isUiTweakEnabled(MainUIData.UI_TWEAK_ROUNDED_CORNERS));

            ClassPresenterSelector presenterSelector = new ClassPresenterSelector();
            presenterSelector.addClassPresenter(ListRow.class, mRowPresenter);
            presenterSelector.addClassPresenter(ChannelHeaderCallback.class, new ChannelHeaderPresenter());
            presenterSelector.addClassPresenter(MusicMoodRow.class, new MusicMoodHeaderPresenter());
            presenterSelector.addClassPresenter(MusicSignInBannerRow.class, new MusicSignInBannerPresenter());
            // YouTube Music "Quick picks": 4 rows that scroll column by column
            MusicGridRowPresenter gridPresenter = new MusicGridRowPresenter(FocusHighlight.ZOOM_FACTOR_XSMALL, 4);
            if (ModernCardStyle.isEnabled(getContext())) {
                gridPresenter.setHeaderPresenter(new GtvRowHeaderPresenter());
            }
            presenterSelector.addClassPresenter(MusicGridRowPresenter.MusicGridRow.class, gridPresenter);

            mRowsAdapter = new ArrayObjectAdapter(presenterSelector);
            setAdapter(mRowsAdapter);
        }
    }

    private void setupEventListeners() {
        setOnItemViewClickedListener(new ItemViewClickedListener());
        setOnItemViewSelectedListener(new ItemViewSelectedListener());
        mCardPresenter.setOnItemViewLongPressedListener(new ItemViewLongPressedListener());
        mShortsPresenter.setOnItemViewLongPressedListener(new ItemViewLongPressedListener());
        mMusicPresenter.setOnItemViewLongPressedListener(new ItemViewLongPressedListener());
        mMusicQuickPickPresenter.setOnItemViewLongPressedListener(new ItemViewLongPressedListener());
    }

    @Override
    public void clear() {
        if (mRowsAdapter != null) {
            mRowsAdapter.clear();
            mMusicMoodRow = null;
            mMusicSignInBannerRow = null;
            if (mChannelHeaderCallback != null) {
                mRowsAdapter.add(mChannelHeaderCallback);
            } else if (mIsMusicMode) {
                ensureMusicHeaderRows();
            }
        }

        if (mVideoGroupAdapters != null) {
            mVideoGroupAdapters.clear();
        }

        // Reset the position (bug appeared after fragment been reused)
        int defaultPos = (mChannelHeaderCallback != null ? 1 : 0) + (mMusicMoodRow != null ? 1 : 0);
        setPosition(defaultPos);
    }

    private void removeByIndex(int idx) {
        if (mRowsAdapter != null && mRowsAdapter.size() > idx) {
            ListRow row = (ListRow) mRowsAdapter.get(idx);
            mRowsAdapter.remove(row);
            VideoGroupObjectAdapter group = (VideoGroupObjectAdapter) row.getAdapter();
            mVideoGroupAdapters.values().remove(group);
        }
    }

    private void removeById(int id) {
        if (mRowsAdapter != null) {
            VideoGroupObjectAdapter needed = mVideoGroupAdapters.get(id);
            for (int i = 0; i < mRowsAdapter.size(); i++) {
                Object row = mRowsAdapter.get(i);

                if (row instanceof ListRow) {
                    VideoGroupObjectAdapter adapter = (VideoGroupObjectAdapter) ((ListRow) row).getAdapter();
                    if (adapter == needed) {
                        mRowsAdapter.remove(row);
                        mVideoGroupAdapters.remove(id);
                    }
                }
            }
        }
    }

    private int findPositionById(int id) {
        if (mRowsAdapter != null) {
            VideoGroupObjectAdapter needed = mVideoGroupAdapters.get(id);
            for (int i = 0; i < mRowsAdapter.size(); i++) {
                Object row = mRowsAdapter.get(i);

                if (row instanceof ListRow) {
                    VideoGroupObjectAdapter adapter = (VideoGroupObjectAdapter) ((ListRow) row).getAdapter();
                    if (adapter == needed) {
                        return i;
                    }
                }
            }
        }

        return -1;
    }

    private boolean isComputingLayout(VideoGroup group) {
        int action = group.getAction();

        // Attempt to fix: IllegalStateException: Cannot call this method while RecyclerView is computing a layout or scrolling
        if ((action == VideoGroup.ACTION_SYNC || action == VideoGroup.ACTION_REPLACE) && getVerticalGridView() != null) {
            if (getVerticalGridView().isComputingLayout()) {
                return true;
            }
            int position = findPositionById(group.getId());
            if (position != -1) {
                RecyclerView.ViewHolder viewHolder = getVerticalGridView().findViewHolderForAdapterPosition(position);
                if (viewHolder != null) {
                    Object nestedRecyclerView = Helpers.getField(viewHolder, "mNestedRecyclerView");
                    if (nestedRecyclerView instanceof WeakReference) {
                        Object recyclerView = ((WeakReference<?>) nestedRecyclerView).get();
                        return recyclerView instanceof RecyclerView && ((RecyclerView) recyclerView).isComputingLayout();
                    }
                }
            }
        }

        return false;
    }

    @Override
    public boolean isEmpty() {
        if (mRowsAdapter == null) {
            return mPendingUpdates.isEmpty();
        }

        return mRowsAdapter.size() == 0;
    }

    @Override
    public void update(VideoGroup group) {
        if (isComputingLayout(group)) {
            return;
        }

        if (mVideoGroupAdapters == null) {
            mPendingUpdates.add(group);
            return;
        }

        // Correct position depending on the search bar or music mood bar presence
        if (group.getType() == MediaGroup.TYPE_MUSIC && !mIsMusicMode) {
            setMusicMode(true);
        }
        if (group.getPosition() != -1 && (mChannelHeaderCallback != null || mMusicMoodRow != null || group.getType() == MediaGroup.TYPE_MUSIC)) {
            group.setPosition(group.getPosition() + 1);
        }

        int action = group.getAction();

        if (action == VideoGroup.ACTION_REPLACE) {
            if (group.getPosition() == -1) {
                clear();
            } else if (group.isEmpty()) {
                removeById(group.getId());
                return;
            } else {
                VideoGroupObjectAdapter existing = mVideoGroupAdapters.get(group.getId());
                if (existing != null) {
                    freeze(true);
                    existing.replaceAll(group);
                    freeze(false);
                    return;
                }
            }
        } else if (action == VideoGroup.ACTION_REMOVE) {
            VideoGroupObjectAdapter adapter = mVideoGroupAdapters.get(group.getId());
            if (adapter != null) {
                adapter.remove(group);
                if (adapter.isEmpty()) {
                    removeById(group.getId());
                }
            }
            return;
        } else if (action == VideoGroup.ACTION_SYNC) {
            freeze(true);
            for (VideoGroupObjectAdapter adapter : mVideoGroupAdapters.values()) {
                adapter.sync(group);
            }
            freeze(false);
            return;
        }

        if (group.isEmpty()) {
            return;
        }

        VideoGroupObjectAdapter existingAdapter = GridFragmentHelper.findRelatedAdapter(mVideoGroupAdapters, group, this::freeze);

        if (existingAdapter == null) {
            HeaderItem rowHeader = new HeaderItem(group.getTitle());
            int videoGroupId = group.getId(); // Create unique int from category.

            if (group.getType() == MediaGroup.TYPE_MUSIC && mChannelHeaderCallback == null) {
                ensureMusicHeaderRows();
            }
            LongClickPresenter cardPresenter = group.isShorts() ? mShortsPresenter : mCardPresenter;
            boolean isMusicGrid = shouldUseMusicGrid(group);
            if (isMusicGrid) {
                cardPresenter = mMusicQuickPickPresenter;
            } else if (!group.isShorts() && group.getType() == MediaGroup.TYPE_MUSIC) {
                String rowTitle = group.getTitle() != null ? group.getTitle().toLowerCase(java.util.Locale.ROOT) : "";
                if (!rowTitle.contains("clip") && !rowTitle.contains("music video")
                        && !rowTitle.contains("vidéos musicales") && !rowTitle.contains("videos musicales")
                        && !rowTitle.contains("official video") && !rowTitle.contains("live performance")
                        && !rowTitle.contains("performances live")) {
                    cardPresenter = mMusicPresenter;
                }
            }
            VideoGroupObjectAdapter videoGroupAdapter = new VideoGroupObjectAdapter(group, cardPresenter);

            mVideoGroupAdapters.put(videoGroupId, videoGroupAdapter);

            ListRow row = isMusicGrid ? new MusicGridRowPresenter.MusicGridRow(rowHeader, videoGroupAdapter) : new ListRow(rowHeader, videoGroupAdapter);

            int headerOffset = (mChannelHeaderCallback != null ? 1 : 0)
                    + (mMusicMoodRow != null ? 1 : 0)
                    + (mMusicSignInBannerRow != null ? 1 : 0);
            if (group.getPosition() == -1 || headerOffset + group.getPosition() > mRowsAdapter.size()) {
                mRowsAdapter.add(row);
            } else {
                mRowsAdapter.add(headerOffset + group.getPosition(), row);
            }
        } else {
            Log.d(TAG, "Continue row %s %s", group.getTitle(), System.currentTimeMillis());

            freeze(true);

            existingAdapter.add(group); // continue

            freeze(false);
        }

        restorePosition();
    }

    private void ensureMusicHeaderRows() {
        if (mRowsAdapter == null || mChannelHeaderCallback != null) {
            return;
        }
        if (mMusicMoodRow == null) {
            mMusicMoodRow = new MusicMoodRow();
            mRowsAdapter.add(0, mMusicMoodRow);
            if (mSelectedRowIndex <= 0) {
                mSelectedRowIndex = 1;
            }
        }
        int desiredMode = resolveMusicSignInBannerMode();
        if (desiredMode >= 0) {
            if (mMusicSignInBannerRow == null) {
                mMusicSignInBannerRow = new MusicSignInBannerRow(desiredMode);
                mRowsAdapter.add(Math.min(1, mRowsAdapter.size()), mMusicSignInBannerRow);
            } else if (mMusicSignInBannerRow.mode != desiredMode) {
                int idx = mRowsAdapter.indexOf(mMusicSignInBannerRow);
                mMusicSignInBannerRow = new MusicSignInBannerRow(desiredMode);
                if (idx >= 0) {
                    mRowsAdapter.replace(idx, mMusicSignInBannerRow);
                } else {
                    mRowsAdapter.add(Math.min(1, mRowsAdapter.size()), mMusicSignInBannerRow);
                }
            }
        } else if (mMusicSignInBannerRow != null) {
            mRowsAdapter.remove(mMusicSignInBannerRow);
            mMusicSignInBannerRow = null;
        }
    }

    private static int resolveMusicSignInBannerMode() {
        boolean hasGoogleAccount = YouTubeSignInService.instance().getSelectedAccount() != null;
        if (!hasGoogleAccount) {
            return MusicSignInBannerPresenter.MODE_YOUTUBE_ACCOUNT;
        }
        if (!YtMusicAuth.isSignedIn()) {
            return MusicSignInBannerPresenter.MODE_YTMUSIC;
        }
        if (YouTubeContentService.isMusicHomeNeedsLogin()) {
            return MusicSignInBannerPresenter.MODE_YTMUSIC_EXPIRED;
        }
        return -1;
    }

    /**
     * LiMusic-inspired 4-row compact grid selector:
     * Uses the 4-row track grid for Quick Picks / Song Mixes / Listen Again / Covers and any Music shelf
     * where at least 75% of items are playable songs (leaving albums, playlists, artists, charts, new releases,
     * and music video clips as horizontal cards).
     */
    private static boolean shouldUseMusicGrid(VideoGroup group) {
        if (group == null || group.isShorts() || group.getType() != MediaGroup.TYPE_MUSIC) {
            return false;
        }
        if (group.getMediaGroup() != null && group.getMediaGroup().getItemsPerColumn() > 1) {
            return true;
        }
        if (group.getSize() < 4) {
            return false;
        }
        String rowTitle = group.getTitle() != null ? group.getTitle().toLowerCase(java.util.Locale.ROOT) : "";
        if (rowTitle.contains("clip") || rowTitle.contains("music video")
                || rowTitle.contains("vidéos musicales") || rowTitle.contains("videos musicales")
                || rowTitle.contains("official video") || rowTitle.contains("live performance")
                || rowTitle.contains("performances live")
                || rowTitle.contains("playlists") || rowTitle.contains("albums")
                || rowTitle.contains("artistes") || rowTitle.contains("artists")
                || rowTitle.contains("classements") || rowTitle.contains("charts")
                || rowTitle.contains("nouveaut") || rowTitle.contains("new release")) {
            return false;
        }
        if (rowTitle.contains("réécouter") || rowTitle.contains("listen again")
                || rowTitle.contains("sélection rapide") || rowTitle.contains("sélections rapides")
                || rowTitle.contains("quick picks") || rowTitle.contains("mix de titres")
                || rowTitle.contains("song mixes") || rowTitle.contains("speed dial")
                || rowTitle.contains("reprises") || rowTitle.contains("covers")
                || rowTitle.contains("tendance") || rowTitle.contains("trending")) {
            return true;
        }
        int total = group.getSize();
        int songCount = 0;
        for (Video v : group.getVideos()) {
            if (v != null && v.hasVideo()) {
                String pid = v.playlistId != null ? v.playlistId : "";
                boolean isMixCard = pid.startsWith("RDCLAK") || pid.startsWith("RDTMAK");
                if (!isMixCard) {
                    songCount++;
                }
            }
        }
        return songCount * 100 >= total * 75;
    }

    private void restorePosition() {
        setPosition(mSelectedRowIndex);

        // Maybe we don't need to load next group since all rows already fetched?
    }

    @Override
    public int getPosition() {
        return getSelectedPosition();
    }

    @Override
    public void setPosition(int index) {
        if (index < 0) {
            return;
        }

        if (mRowsAdapter != null && index < mRowsAdapter.size()) {
            setSelectedPosition(index, false);
            mSelectedRowIndex = -1;
        } else {
            mSelectedRowIndex = index;
        }
    }

    @Override
    public void selectItem(Video item) {
        // NOP
    }

    /**
     * Disable scrolling on partially updated rows. This prevent cards from misbehaving.
     */
    private void freeze(boolean freeze) {
        // Disable scrolling on partially updated rows. This prevent controls from misbehaving.
        if (mRowPresenter != null) {
            ViewHolder vh = getRowViewHolder(getSelectedPosition());
            if (vh instanceof ListRowPresenter.ViewHolder) {
                mRowPresenter.freeze(vh, freeze);
            }
        }
    }

    private MainUIData getMainUIData() {
        return MainUIData.instance(getContext());
    }

    private final class ItemViewLongPressedListener implements OnItemLongPressedListener {
        @Override
        public void onItemLongPressed(Presenter.ViewHolder itemViewHolder, Object item) {

            if (item instanceof Video) {
                mMainPresenter.onVideoItemLongClicked((Video) item);
            } else {
                Toast.makeText(getActivity(), item.toString(), Toast.LENGTH_SHORT).show();
            }
        }
    }

    private final class ItemViewClickedListener implements androidx.leanback.widget.OnItemViewClickedListener {
        @Override
        public void onItemClicked(Presenter.ViewHolder itemViewHolder, Object item,
                                  RowPresenter.ViewHolder rowViewHolder, Row row) {

            if (item instanceof Video) {
                mMainPresenter.onVideoItemClicked((Video) item);
            } else {
                Toast.makeText(getActivity(), item.toString(), Toast.LENGTH_SHORT).show();
            }
        }
    }

    private final class ItemViewSelectedListener implements OnItemViewSelectedListener {
        @Override
        public void onItemSelected(Presenter.ViewHolder itemViewHolder, Object item,
                                   RowPresenter.ViewHolder rowViewHolder, Row row) {
            if (item instanceof Video) {
                mBackgroundManager.setBackgroundFrom((Video) item);

                mMainPresenter.onVideoItemSelected((Video) item);

                if (getParentFragment() instanceof BrowseFragment) {
                    ((BrowseFragment) getParentFragment()).onVideoFocused((Video) item);
                }

                checkScrollEnd((Video)item);
            }
        }

        private void checkScrollEnd(Video item) {
            for (VideoGroupObjectAdapter adapter : mVideoGroupAdapters.values()) {
                int index = adapter.indexOf(item);

                if (index != -1) {
                    int size = adapter.size();
                    if (index > (size - ViewUtil.ROW_SCROLL_CONTINUE_NUM)) {
                        mMainPresenter.onScrollEnd((Video) adapter.get(size - 1));
                    }
                    break;
                }
            }
        }
    }
}
