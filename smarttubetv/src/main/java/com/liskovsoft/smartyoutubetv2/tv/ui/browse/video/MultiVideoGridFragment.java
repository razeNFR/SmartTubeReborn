package com.liskovsoft.smartyoutubetv2.tv.ui.browse.video;

import android.os.Bundle;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.leanback.widget.FocusHighlight;
import com.bumptech.glide.Glide;
import com.bumptech.glide.request.RequestOptions;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.gtv.FadingVerticalGridView;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.leanback.widget.ClassPresenterSelector;
import androidx.leanback.widget.OnItemViewClickedListener;
import androidx.leanback.widget.OnItemViewSelectedListener;
import androidx.leanback.widget.Presenter;
import androidx.leanback.widget.Row;
import androidx.leanback.widget.RowPresenter;
import androidx.leanback.widget.VerticalGridPresenter;
import androidx.leanback.widget.VerticalGridView;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.interfaces.VideoGroupPresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.TickleManager;
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.adapter.HeaderVideoGroupObjectAdapter;
import com.liskovsoft.smartyoutubetv2.tv.adapter.VideoGroupObjectAdapter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.ChannelCardPresenter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.CustomVerticalGridPresenter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.SearchFieldPresenter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.SearchFieldPresenter.SearchFieldCallback;
import com.liskovsoft.smartyoutubetv2.tv.presenter.VideoCardPresenter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.base.LongClickPresenter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.base.OnItemLongPressedListener;
import com.liskovsoft.smartyoutubetv2.tv.ui.browse.interfaces.VideoSection;
import com.liskovsoft.smartyoutubetv2.tv.ui.common.LeanbackActivity;
import com.liskovsoft.smartyoutubetv2.tv.ui.common.UriBackgroundManager;
import com.liskovsoft.smartyoutubetv2.tv.ui.mod.fragments.MultiGridFragment;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;

import java.util.ArrayList;
import java.util.List;

public class MultiVideoGridFragment extends MultiGridFragment implements VideoSection {
    private static final String TAG = MultiVideoGridFragment.class.getSimpleName();
    private HeaderVideoGroupObjectAdapter mGridAdapter1;
    private VideoGroupObjectAdapter mGridAdapter2;
    private final List<VideoGroup> mPendingUpdates1 = new ArrayList<>();
    private final List<VideoGroup> mPendingUpdates2 = new ArrayList<>();
    private UriBackgroundManager mBackgroundManager;
    private VideoGroupPresenter mMainPresenter;
    private LongClickPresenter mCardPresenter1;
    private LongClickPresenter mCardPresenter2;
    private int mSelectedItemIndex1 = -1;
    private int mSelectedItemIndex2 = -1;
    private Video mSelectedItem1;
    private float mVideoGridScale;
    private final Runnable mRestore1Task = this::restorePosition1;
    private boolean mIsModern;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        mMainPresenter = getMainPresenter();
        mIsModern = getContext() != null && ModernCardStyle.isEnabled(getContext());
        mCardPresenter1 = new ChannelCardPresenter();
        mCardPresenter2 = new VideoCardPresenter();
        mBackgroundManager = ((LeanbackActivity) getActivity()).getBackgroundManager();
        mVideoGridScale = MainUIData.instance(getActivity()).getVideoGridScale();

        setupAdapter();
        setupEventListeners();
        applyPendingUpdates();

        if (getMainFragmentAdapter().getFragmentHost() != null) {
            getMainFragmentAdapter().getFragmentHost().notifyDataReady(getMainFragmentAdapter());
        }
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        if (mIsModern) {
            setupModernLayout(view);
        } else {
            removePadding();
        }
    }

    @Override
    protected boolean isFixedLayout() {
        return mIsModern;
    }

    @Override
    public int getPosition() {
        return getSelectedPosition1();
    }

    @Override
    public void setPosition(int index) {
        if (index < 0) {
            return;
        }

        mSelectedItemIndex1 = index;

        if (mGridAdapter1 != null && index < mGridAdapter1.size()) {
            setSelectedPosition1(index);
            mSelectedItemIndex1 = -1;
        }
    }

    @Override
    public void selectItem(Video item) {
        if (item == null) {
            return;
        }

        mSelectedItem1 = item;

        if (mGridAdapter1 != null) {
            int index = mGridAdapter1.indexOfAlt(item);

            if (index != -1) {
                setSelectedPosition1(index);
                mSelectedItem1 = null;
            }
        }
    }

    @Override
    public void update(VideoGroup group) {
        if (group.getPosition() == 0) {
            addSearchHeader();

            // Smooth remove animation
            if (group.getAction() == VideoGroup.ACTION_REMOVE) {
                updateGroup1(group);
                return;
            }

            freeze1(true);
            updateGroup1(group);
            freeze1(false);
            updateChannelsCount();
        } else if (group.getPosition() == 1) {
            int action = group.getAction();

            // Attempt to fix: IllegalStateException: Cannot call this method while RecyclerView is computing a layout or scrolling
            if ((action == VideoGroup.ACTION_SYNC || action == VideoGroup.ACTION_REPLACE) && getBrowseGrid2() != null && getBrowseGrid2().isComputingLayout()) {
                return;
            }

            // Smooth remove animation
            if (action == VideoGroup.ACTION_REMOVE) {
                updateGroup2(group);
                return;
            }

            freeze2(true);
            updateGroup2(group);
            freeze2(false);
        }
    }

    /**
     * https://stackoverflow.com/questions/9685658/add-padding-on-view-programmatically
     */
    private void removePadding() {
        VerticalGridView browseGrid = getBrowseGrid1();

        if (browseGrid != null) {
            // Don't remove padding at all. This could cause weird card zooming.
            browseGrid.setPadding(browseGrid.getPaddingLeft(), browseGrid.getPaddingTop(), browseGrid.getPaddingRight() / 3, browseGrid.getPaddingBottom());
        }

        browseGrid = getBrowseGrid2();

        if (browseGrid != null) {
            // Don't remove padding at all. This could cause weird card zooming.
            browseGrid.setPadding(browseGrid.getPaddingLeft() / 3, browseGrid.getPaddingTop(), browseGrid.getPaddingRight(), browseGrid.getPaddingBottom());
        }
    }

    protected VideoGroupPresenter getMainPresenter() {
        return BrowsePresenter.instance(getContext());
    }

    private void setupEventListeners() {
        // We'll use attribute on Video item to differentiate between grids
        setOnItemViewClickedListener1(new ItemViewClickedListener1());
        setOnItemViewSelectedListener1(new ItemViewSelectedListener1());
        setOnItemViewClickedListener2(new ItemViewClickedListener2());
        setOnItemViewSelectedListener2(new ItemViewSelectedListener2());
        mCardPresenter1.setOnItemViewLongPressedListener(new ItemViewLongPressedListener());
        mCardPresenter2.setOnItemViewLongPressedListener(new ItemViewLongPressedListener());
    }

    private void applyPendingUpdates() {
        applyPendingUpdates1();
        applyPendingUpdates2();
    }

    private void applyPendingUpdates1() {
        // prevent modification within update method
        List<VideoGroup> copyArray = new ArrayList<>(mPendingUpdates1);

        mPendingUpdates1.clear();

        for (VideoGroup group : copyArray) {
            update(group);
        }
    }

    private void applyPendingUpdates2() {
        // prevent modification within update method
        List<VideoGroup> copyArray = new ArrayList<>(mPendingUpdates2);

        mPendingUpdates2.clear();

        for (VideoGroup group : copyArray) {
            update(group);
        }
    }

    private void setupAdapter() {
        SearchFieldPresenter searchPresenter = new SearchFieldPresenter();

        // Left vertical list of channels
        VerticalGridPresenter presenter1 = mIsModern ?
                new CustomVerticalGridPresenter(R.layout.lb_vertical_grid1, R.id.browse_grid1, FocusHighlight.ZOOM_FACTOR_NONE) :
                new CustomVerticalGridPresenter(R.layout.lb_vertical_grid1, R.id.browse_grid1);
        presenter1.enableChildRoundedCorners(getMainUIData().isUiTweakEnabled(MainUIData.UI_TWEAK_ROUNDED_CORNERS));
        presenter1.setNumberOfColumns(1);

        // Right grid of channel's content
        VerticalGridPresenter presenter2 = mIsModern ?
                new CustomVerticalGridPresenter(R.layout.lb_vertical_grid2, R.id.browse_grid2, FocusHighlight.ZOOM_FACTOR_XSMALL) :
                new CustomVerticalGridPresenter(R.layout.lb_vertical_grid2, R.id.browse_grid2);
        presenter2.enableChildRoundedCorners(getMainUIData().isUiTweakEnabled(MainUIData.UI_TWEAK_ROUNDED_CORNERS));
        if (mIsModern) {
            // Google TV: fixed list width, 2 columns (big thumbnails) filling exactly the rest of the screen
            presenter2.setNumberOfColumns(GTV_COLUMNS);
            ((VideoCardPresenter) mCardPresenter2).setGridLayout(GTV_COLUMNS, getGtvGridWidthPx(), dpToPx(GTV_HORIZONTAL_SPACING_DP));
            ((ChannelCardPresenter) mCardPresenter1).setModernLayout(dpToPx(GTV_LIST_WIDTH_DP));
            searchPresenter.setModernLayout(dpToPx(GTV_LIST_WIDTH_DP));
        } else {
            int maxColsNum = GridFragmentHelper.getMaxColsNum(getContext(), R.dimen.card_width, mVideoGridScale);
            presenter2.setNumberOfColumns(Math.max(maxColsNum, 1) - 1);
        }

        setGridPresenter1(presenter1);
        setGridPresenter2(presenter2);

        if (mGridAdapter1 == null) {
            ClassPresenterSelector presenterSelector = new ClassPresenterSelector();
            presenterSelector.addClassPresenter(Video.class, mCardPresenter1);
            presenterSelector.addClassPresenter(SearchFieldCallback.class, searchPresenter);

            mGridAdapter1 = new HeaderVideoGroupObjectAdapter(presenterSelector);
            setAdapter1(mGridAdapter1);
        }

        if (mGridAdapter2 == null) {
            mGridAdapter2 = new VideoGroupObjectAdapter(mCardPresenter2);
            setAdapter2(mGridAdapter2);
        }
    }

    private void updateGroup1(VideoGroup group) {
        if (mGridAdapter1 == null) {
            mPendingUpdates1.add(group);
            return;
        }

        int action = group.getAction();

        // Clear both because second grid is dependable on first one
        if (action == VideoGroup.ACTION_REPLACE) {
            clear1();
            clear2();
        } else if (action == VideoGroup.ACTION_REMOVE) {
            mGridAdapter1.remove(group);
            return;
        } else if (action == VideoGroup.ACTION_SYNC) {
            mGridAdapter1.sync(group);
            return;
        }

        if (group.isEmpty()) {
            return;
        }

        mGridAdapter1.add(group);

        restorePosition1();
    }

    private void updateGroup2(VideoGroup group) {
        if (mGridAdapter2 == null) {
            mPendingUpdates2.add(group);
            return;
        }

        int action = group.getAction();
        
        if (action == VideoGroup.ACTION_REPLACE) {
            clear2();
        } else if (action == VideoGroup.ACTION_REMOVE) {
            // Remove not supported
            return;
        } else if (action == VideoGroup.ACTION_SYNC) {
            mGridAdapter2.sync(group);
            return;
        }

        if (group.isEmpty()) {
            return;
        }

        mGridAdapter2.add(group);

        // TODO: Do we need to restore position on second group?
        //restorePosition2();
    }

    private void restorePosition1() {
        setPosition(mSelectedItemIndex1);
        selectItem(mSelectedItem1);

        // Item not found? Lookup in next group.
        if (mSelectedItemIndex1 != -1) {
            if (mMainPresenter.hasPendingActions()) {
                TickleManager.instance().runTask(mRestore1Task, 500);
            } else {
                mMainPresenter.onScrollEnd((Video) mGridAdapter1.get(mGridAdapter1.size() - 1));
            }
        }
    }

    @Override
    public void clear() {
        clear1();
        clear2();
    }

    private void clear1() {
        if (mGridAdapter1 != null) {
            mGridAdapter1.setHeader(null);
            mGridAdapter1.clear();
        }
    }

    private void clear2() {
        if (mGridAdapter2 != null) {
            mGridAdapter2.clear();
        }
    }

    private void addSearchHeader() {
        if (mGridAdapter1 == null || mGridAdapter1.getHeader() != null || !getMainUIData().isChannelsFilterEnabled()) {
            return;
        }

        setPosition(1);

        mGridAdapter1.setHeader(new SearchFieldCallback() {
            @Override
            public void onTextChanged(String text) {
                super.onTextChanged(text);
                mGridAdapter1.filter(text);
            }
        });
    }

    // region Google TV layout

    private static final int GTV_COLUMNS = 2;
    private static final int GTV_LIST_WIDTH_DP = 200;
    private static final int GTV_LIST_GAP_DP = 24; // between the list and the videos
    private static final int GTV_LIST_ROOM_DP = 6;
    // Room for the zoomed focused card and its ring (the grid clips what is outside its bounds)
    private static final int GTV_FOCUS_ROOM_DP = 16;
    private static final int GTV_FADE_OVER_ITEMS_DP = 12; // the fade also covers the top of the items scrolled under the title
    private static final int GTV_HORIZONTAL_SPACING_DP = 16;
    private static final int GTV_VERTICAL_SPACING_DP = 20;
    private static final int GTV_START_MARGIN_DP = 32; // after the rail
    private static final int GTV_END_MARGIN_DP = 40;
    private static final float GTV_GRID_TOP = 0.22f; // under the headers
    private static final float GTV_DIMMED_ALPHA = 0.45f;
    private TextView mSectionTitle;
    private TextView mSectionSubtitle;
    private View mChannelHeader;
    private ImageView mChannelAvatar;
    private TextView mChannelName;
    private TextView mChannelNewVideos;
    private TextView mChannelHint;
    private String mPendingTitle;
    private int mPendingIconResId;
    private Video mHeaderChannel;
    private final ViewTreeObserver.OnGlobalFocusChangeListener mFocusListener = (oldFocus, newFocus) -> updateListState();

    private int dpToPx(int dp) {
        return (int) (dp * getResources().getDisplayMetrics().density);
    }

    private int getGtvListStartPx() {
        return getResources().getDimensionPixelSize(R.dimen.gtv_rail_width) + dpToPx(GTV_START_MARGIN_DP);
    }

    private int getGtvGridStartPx() {
        return getGtvListStartPx() + dpToPx(GTV_LIST_WIDTH_DP) + dpToPx(GTV_LIST_GAP_DP);
    }

    private int getGtvGridWidthPx() {
        return getResources().getDisplayMetrics().widthPixels - getGtvGridStartPx() - dpToPx(GTV_END_MARGIN_DP);
    }

    /**
     * Google TV: channels list on the left (doesn't move), channel's header and videos on the right
     */
    private void setupModernLayout(View view) {
        VerticalGridView grid1 = getBrowseGrid1();
        VerticalGridView grid2 = getBrowseGrid2();

        if (!(view instanceof ViewGroup) || grid1 == null || grid2 == null) {
            return;
        }

        ViewGroup root = (ViewGroup) view;
        int topPx = (int) (getResources().getDisplayMetrics().heightPixels * GTV_GRID_TOP);

        // The grids start under the headers: the items going up disappear at their top edge.
        // Inside, a padding keeps the focused item (pill, zoomed card and its ring) entirely visible.
        int listRoom = dpToPx(GTV_LIST_ROOM_DP);
        FrameLayout.LayoutParams params1 = new FrameLayout.LayoutParams(
                dpToPx(GTV_LIST_WIDTH_DP) + listRoom * 2, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP | Gravity.START);
        params1.topMargin = topPx - listRoom;
        params1.leftMargin = getGtvListStartPx() - listRoom;
        grid1.setLayoutParams(params1);
        grid1.setPadding(listRoom, listRoom, listRoom, listRoom);
        grid1.setVerticalSpacing(dpToPx(4));
        grid1.setClipToPadding(false);

        int room = dpToPx(GTV_FOCUS_ROOM_DP);
        FrameLayout.LayoutParams params2 = new FrameLayout.LayoutParams(
                getGtvGridWidthPx() + room * 2, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP | Gravity.START);
        params2.topMargin = topPx - room;
        params2.leftMargin = getGtvGridStartPx() - room;
        grid2.setLayoutParams(params2);
        grid2.setPadding(room, room, room, room);
        grid2.setHorizontalSpacing(dpToPx(GTV_HORIZONTAL_SPACING_DP));
        grid2.setVerticalSpacing(dpToPx(GTV_VERTICAL_SPACING_DP));
        grid2.setClipToPadding(false);

        // Soft edge where the items disappear under the headers (above the room of the zoomed focused card)
        if (grid1 instanceof FadingVerticalGridView) {
            ((FadingVerticalGridView) grid1).setTopFadeHeight(listRoom);
        }
        if (grid2 instanceof FadingVerticalGridView) {
            ((FadingVerticalGridView) grid2).setTopFadeHeight(room + dpToPx(GTV_FADE_OVER_ITEMS_DP));
        }

        addSectionHeader(root);
        addChannelHeader(root);

        // The opened channel stays marked when the focus leaves the list
        grid1.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> updateListState());
        view.getViewTreeObserver().addOnGlobalFocusChangeListener(mFocusListener);
    }

    @Override
    public void onDestroyView() {
        if (getView() != null) {
            getView().getViewTreeObserver().removeOnGlobalFocusChangeListener(mFocusListener);
        }
        super.onDestroyView();
        mSectionTitle = null;
        mSectionSubtitle = null;
        mChannelHeader = null;
        mChannelHint = null;
    }

    private void addSectionHeader(ViewGroup root) {
        Context context = root.getContext();
        int heightPx = getResources().getDisplayMetrics().heightPixels;

        mSectionTitle = new TextView(context);
        mSectionTitle.setTextColor(ContextCompat.getColor(context, R.color.gtv_text_primary));
        mSectionTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        mSectionTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        mSectionTitle.setCompoundDrawablePadding(dpToPx(12));
        mSectionTitle.setGravity(Gravity.CENTER_VERTICAL);
        mSectionTitle.setSingleLine(true);
        FrameLayout.LayoutParams titleParams = new FrameLayout.LayoutParams(
                dpToPx(GTV_LIST_WIDTH_DP), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        titleParams.leftMargin = getGtvListStartPx();
        titleParams.topMargin = (int) (heightPx * 0.07f);
        root.addView(mSectionTitle, titleParams);

        mSectionSubtitle = new TextView(context);
        mSectionSubtitle.setTextColor(ContextCompat.getColor(context, R.color.gtv_text_secondary));
        mSectionSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        mSectionSubtitle.setSingleLine(true);
        mSectionSubtitle.setEllipsize(TextUtils.TruncateAt.END);
        FrameLayout.LayoutParams subtitleParams = new FrameLayout.LayoutParams(
                dpToPx(GTV_LIST_WIDTH_DP), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        subtitleParams.leftMargin = getGtvListStartPx();
        subtitleParams.topMargin = (int) (heightPx * 0.145f);
        root.addView(mSectionSubtitle, subtitleParams);

        applySectionInfo();
        updateChannelsCount();
    }

    private void addChannelHeader(ViewGroup root) {
        Context context = root.getContext();
        int heightPx = getResources().getDisplayMetrics().heightPixels;

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setVisibility(View.INVISIBLE);

        mChannelAvatar = new ImageView(context);
        mChannelAvatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        header.addView(mChannelAvatar, new LinearLayout.LayoutParams(dpToPx(52), dpToPx(52)));

        LinearLayout text = new LinearLayout(context);
        text.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        textParams.setMarginStart(dpToPx(16));
        header.addView(text, textParams);

        mChannelName = new TextView(context);
        mChannelName.setTextColor(ContextCompat.getColor(context, R.color.gtv_text_primary));
        mChannelName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        mChannelName.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        mChannelName.setSingleLine(true);
        mChannelName.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(mChannelName);

        LinearLayout tags = new LinearLayout(context);
        tags.setOrientation(LinearLayout.HORIZONTAL);
        tags.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams tagsParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tagsParams.topMargin = dpToPx(4);
        text.addView(tags, tagsParams);

        mChannelNewVideos = new TextView(context);
        mChannelNewVideos.setText(R.string.gtv_channel_new_videos);
        mChannelNewVideos.setTextColor(ModernCardStyle.getAccentColor(context));
        mChannelNewVideos.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        mChannelNewVideos.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        mChannelNewVideos.setBackgroundResource(R.drawable.gtv_pill_accent);
        mChannelNewVideos.setPadding(dpToPx(10), dpToPx(3), dpToPx(10), dpToPx(3));
        LinearLayout.LayoutParams newParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        newParams.setMarginEnd(dpToPx(12));
        tags.addView(mChannelNewVideos, newParams);

        mChannelHint = new TextView(context);
        mChannelHint.setText(R.string.gtv_channel_open_hint);
        mChannelHint.setTextColor(ContextCompat.getColor(context, R.color.gtv_text_secondary));
        mChannelHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tags.addView(mChannelHint);

        FrameLayout.LayoutParams headerParams = new FrameLayout.LayoutParams(
                getGtvGridWidthPx(), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        headerParams.leftMargin = getGtvGridStartPx();
        headerParams.topMargin = (int) (heightPx * 0.07f);
        root.addView(header, headerParams);
        mChannelHeader = header;

        if (mHeaderChannel != null) {
            updateChannelHeader(mHeaderChannel);
        }
    }

    private void updateChannelHeader(Video channel) {
        mHeaderChannel = channel;

        if (mChannelHeader == null || getContext() == null) {
            return;
        }

        mChannelHeader.setVisibility(View.VISIBLE);
        mChannelName.setText(channel.getTitle());
        mChannelNewVideos.setVisibility(channel.hasNewContent ? View.VISIBLE : View.GONE);
        Glide.with(getContext())
                .load(channel.cardImageUrl)
                .apply(ViewUtil.glideOptions())
                .apply(RequestOptions.circleCropTransform())
                .into(mChannelAvatar);
        updateListState();
    }

    /**
     * Google TV: title (with icon) of the section
     */
    public void setSectionInfo(String title, int iconResId) {
        mPendingTitle = title;
        mPendingIconResId = iconResId;
        applySectionInfo();
    }

    private void applySectionInfo() {
        if (mSectionTitle == null || getContext() == null) {
            return;
        }

        mSectionTitle.setText(mPendingTitle);
        Drawable icon = mPendingIconResId > 0 ? ContextCompat.getDrawable(getContext(), mPendingIconResId) : null;
        if (icon != null) {
            int size = dpToPx(26);
            icon = DrawableCompat.wrap(icon.mutate());
            DrawableCompat.setTint(icon, ModernCardStyle.getAccentColor(getContext()));
            icon.setBounds(0, 0, size, size);
        }
        mSectionTitle.setCompoundDrawablesRelative(icon, null, null, null);
    }

    private void updateChannelsCount() {
        if (mSectionSubtitle == null || mGridAdapter1 == null) {
            return;
        }

        int count = 0;
        int newCount = 0;
        for (int i = 0; i < mGridAdapter1.size(); i++) {
            Object item = mGridAdapter1.get(i);
            if (item instanceof Video) {
                count++;
                if (((Video) item).hasNewContent) {
                    newCount++;
                }
            }
        }

        mSectionSubtitle.setText(count == 0 ? null : newCount > 0 ?
                getString(R.string.gtv_channels_count_new, count, newCount) : getString(R.string.gtv_channels_count, count));
    }

    /**
     * Focus in the list: all the channels are lit, the focused one is a white pill.<br/>
     * Focus elsewhere: the list is dimmed, the opened channel keeps a grey pill.
     */
    private void updateListState() {
        VerticalGridView grid1 = getBrowseGrid1();

        if (!mIsModern || grid1 == null) {
            return;
        }

        boolean listFocused = grid1.hasFocus();
        int selected = grid1.getSelectedPosition();
        boolean selectedIsChannel = mGridAdapter1 != null && selected >= 0 && selected < mGridAdapter1.size()
                && mGridAdapter1.get(selected) instanceof Video;

        for (int i = 0; i < grid1.getChildCount(); i++) {
            View child = grid1.getChildAt(i);
            boolean isOpened = selectedIsChannel && grid1.getChildAdapterPosition(child) == selected;
            child.setActivated(!listFocused && isOpened);
            child.setAlpha(listFocused || isOpened ? 1f : GTV_DIMMED_ALPHA);
        }

        float headerAlpha = listFocused ? 1f : GTV_DIMMED_ALPHA;
        if (mSectionTitle != null) {
            mSectionTitle.setAlpha(headerAlpha);
            mSectionSubtitle.setAlpha(headerAlpha);
        }

        if (mChannelHint != null) {
            mChannelHint.setVisibility(listFocused ? View.VISIBLE : View.GONE);
        }
    }

    // endregion


    @Override
    public boolean isEmpty() {
        return isEmpty1() && isEmpty2();
    }

    private boolean isEmpty1() {
        if (mGridAdapter1 == null) {
            return mPendingUpdates1.isEmpty();
        }

        return mGridAdapter1.isEmpty();
    }

    private boolean isEmpty2() {
        if (mGridAdapter2 == null) {
            return mPendingUpdates2.isEmpty();
        }

        return mGridAdapter2.isEmpty();
    }

    /**
     * Disable scrolling on partially updated grid. This prevent cards from misbehaving.
     */
    private void freeze1(boolean freeze) {
        if (getBrowseGrid1() != null) {
            getBrowseGrid1().setScrollEnabled(!freeze);
            getBrowseGrid1().setAnimateChildLayout(!freeze);
        }
    }

    /**
     * Disable scrolling on partially updated grid. This prevent cards from misbehaving.
     */
    private void freeze2(boolean freeze) {
        if (getBrowseGrid2() != null) {
            getBrowseGrid2().setScrollEnabled(!freeze);
            getBrowseGrid2().setAnimateChildLayout(!freeze);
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

    private final class ItemViewClickedListener2 implements androidx.leanback.widget.OnItemViewClickedListener {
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

    private final class ItemViewClickedListener1 implements OnItemViewClickedListener {
        @Override
        public void onItemClicked(Presenter.ViewHolder itemViewHolder, Object item,
                                   RowPresenter.ViewHolder rowViewHolder, Row row) {
            if (item instanceof Video) {
                mMainPresenter.onVideoItemClicked((Video) item);
            }
        }
    }

    private final class ItemViewSelectedListener1 implements OnItemViewSelectedListener {
        @Override
        public void onItemSelected(Presenter.ViewHolder itemViewHolder, Object item,
                                   RowPresenter.ViewHolder rowViewHolder, Row row) {
            if (item instanceof Video) {
                mMainPresenter.onVideoItemSelected((Video) item);
                updateChannelHeader((Video) item);

                // Not working: Exception: Cannot call this method while RecyclerView is computing a layout
                // Change unwatched state (remove red mark).
                // Possible this isn't what you want. Red mark improve navigation inside the channel list.
                //((Video) item).hasNewContent = false;
                //mGridAdapter1.notifyItemRangeChanged(mGridAdapter1.indexOf((Video) item), 1);
            }
        }
    }

    private final class ItemViewSelectedListener2 implements OnItemViewSelectedListener {
        @Override
        public void onItemSelected(Presenter.ViewHolder itemViewHolder, Object item,
                                   RowPresenter.ViewHolder rowViewHolder, Row row) {
            if (item instanceof Video) {
                mBackgroundManager.setBackgroundFrom((Video) item);

                checkScrollEnd((Video) item);
            }
        }

        private void checkScrollEnd(Video item) {
            VideoGroupObjectAdapter adapter = mGridAdapter2;

            int size = adapter.size();
            int index = adapter.indexOf(item);

            if (index > (size - ViewUtil.GRID_SCROLL_CONTINUE_NUM)) {
                mMainPresenter.onScrollEnd((Video) adapter.get(size - 1));
            }
        }
    }
}
