package com.liskovsoft.smartyoutubetv2.tv.ui.browse.video;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.leanback.widget.FocusHighlight;
import androidx.leanback.widget.VerticalGridView;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.gtv.FadingVerticalGridView;
import android.widget.Toast;
import androidx.leanback.widget.OnItemViewSelectedListener;
import androidx.leanback.widget.Presenter;
import androidx.leanback.widget.Row;
import androidx.leanback.widget.RowPresenter;
import androidx.leanback.widget.VerticalGridPresenter;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.interfaces.VideoGroupPresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.TickleManager;
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.common.utils.LoadingManager;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.adapter.VideoGroupObjectAdapter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.CustomVerticalGridPresenter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.ShortsCardPresenter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.VideoCardPresenter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.base.OnItemLongPressedListener;
import com.liskovsoft.smartyoutubetv2.tv.ui.browse.interfaces.VideoSection;
import com.liskovsoft.smartyoutubetv2.tv.ui.common.LeanbackActivity;
import com.liskovsoft.smartyoutubetv2.tv.ui.common.UriBackgroundManager;
import com.liskovsoft.smartyoutubetv2.tv.ui.mod.fragments.GridFragment;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;

import java.util.ArrayList;
import java.util.List;

public class VideoGridFragment extends GridFragment implements VideoSection {
    private static final String TAG = VideoGridFragment.class.getSimpleName();
    private static final int RESTORE_MAX_SIZE = 10_000;
    private VideoGroupObjectAdapter mGridAdapter;
    private final List<VideoGroup> mPendingUpdates = new ArrayList<>();
    private UriBackgroundManager mBackgroundManager;
    private VideoGroupPresenter mMainPresenter;
    private VideoCardPresenter mCardPresenter;
    private int mSelectedItemIndex = -1;
    private Video mSelectedItem;
    private float mVideoGridScale;
    private final Runnable mRestoreTask = this::restorePosition;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (getActivity() == null) {
            throw new IllegalStateException("VideoGridFragment doesn't attached to the activity");
        }

        mMainPresenter = getMainPresenter();
        mCardPresenter = isShorts() ? new ShortsCardPresenter() : new VideoCardPresenter();
        mBackgroundManager = ((LeanbackActivity) getActivity()).getBackgroundManager();
        mVideoGridScale = MainUIData.instance(getActivity()).getVideoGridScale();

        setupAdapter();
        setupEventListeners();
        applyPendingUpdates();

        if (getMainFragmentAdapter().getFragmentHost() != null) {
            getMainFragmentAdapter().getFragmentHost().notifyDataReady(getMainFragmentAdapter());
        }
    }

    protected VideoGroupPresenter getMainPresenter() {
        return BrowsePresenter.instance(getContext());
    }

    private void setupEventListeners() {
        setOnItemViewClickedListener(new ItemViewClickedListener());
        setOnItemViewSelectedListener(new ItemViewSelectedListener());
        mCardPresenter.setOnItemViewLongPressedListener(new ItemViewLongPressedListener());
    }

    private void applyPendingUpdates() {
        // prevent modification within update method
        List<VideoGroup> copyArray = new ArrayList<>(mPendingUpdates);

        mPendingUpdates.clear();

        for (VideoGroup group : copyArray) {
            update(group);
        }
    }

    private void setupAdapter() {
        boolean isModern = getContext() != null && ModernCardStyle.isEnabled(getContext());
        // Google TV: lighter zoom, the focused card doesn't touch its neighbours
        VerticalGridPresenter presenter = isModern ?
                new CustomVerticalGridPresenter(R.layout.gtv_vertical_grid, R.id.browse_grid, FocusHighlight.ZOOM_FACTOR_XSMALL) : new CustomVerticalGridPresenter();
        if (isModern) {
            // Google TV: a fixed number of columns that fill exactly the space between the rail and the right edge
            int columns = isShorts() ? GTV_SHORTS_COLUMNS : GTV_COLUMNS;
            presenter.setNumberOfColumns(columns);
            mCardPresenter.setGridLayout(columns, getGtvGridWidthPx(), dpToPx(GTV_HORIZONTAL_SPACING_DP));
        } else {
            presenter.setNumberOfColumns(
                    GridFragmentHelper.getMaxColsNum(getContext(), isShorts() ? R.dimen.shorts_card_width : R.dimen.card_width, mVideoGridScale)
            );
        }
        presenter.enableChildRoundedCorners(getMainUIData().isUiTweakEnabled(MainUIData.UI_TWEAK_ROUNDED_CORNERS));
        setGridPresenter(presenter);

        if (mGridAdapter == null) {
            mGridAdapter = new VideoGroupObjectAdapter(mCardPresenter);
            setAdapter(mGridAdapter);
        }
    }

    // region Google TV layout

    private static final int GTV_COLUMNS = 3;
    private static final int GTV_SHORTS_COLUMNS = 5;
    // Room for the zoomed focused card and its ring (the grid clips what is outside its bounds)
    private static final int GTV_FOCUS_ROOM_DP = 16;
    private static final int GTV_FADE_OVER_ITEMS_DP = 12; // the fade also covers the top of the items scrolled under the title
    private static final int GTV_HORIZONTAL_SPACING_DP = 16;
    private static final int GTV_VERTICAL_SPACING_DP = 20;
    private static final int GTV_START_MARGIN_DP = 48; // after the rail
    private static final int GTV_END_MARGIN_DP = 40;
    private static final float GTV_GRID_TOP = 0.22f; // under the section title
    private TextView mSectionTitle;
    private TextView mSectionSubtitle;
    private String mPendingTitle;
    private String mPendingSubtitle;
    private int mPendingIconResId;

    private int dpToPx(int dp) {
        return (int) (dp * getResources().getDisplayMetrics().density);
    }

    protected boolean hasBrowseRail() {
        return true;
    }

    protected float getGtvTopFraction() {
        return GTV_GRID_TOP;
    }

    private int getGtvStartPx() {
        int rail = hasBrowseRail() ? getResources().getDimensionPixelSize(R.dimen.gtv_rail_width) : 0;
        return rail + dpToPx(GTV_START_MARGIN_DP);
    }

    private int getGtvGridWidthPx() {
        return getResources().getDisplayMetrics().widthPixels - getGtvStartPx() - dpToPx(GTV_END_MARGIN_DP);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        if (getContext() == null || !ModernCardStyle.isEnabled(getContext()) || !(view instanceof ViewGroup) || getBrowseGrid() == null) {
            return;
        }

        int topPx = (int) (getResources().getDisplayMetrics().heightPixels * getGtvTopFraction());

        // Same grid and navigation, only the placement changes: aligned after the rail, under the section title
        VerticalGridView grid = getBrowseGrid();
        int room = dpToPx(GTV_FOCUS_ROOM_DP);
        // The grid starts under the title: the rows going up disappear at its top edge (like on the home page).
        // Inside, a small padding keeps the zoomed focused card and its ring entirely visible.
        FrameLayout.LayoutParams gridParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP | Gravity.START);
        gridParams.topMargin = topPx - room;
        gridParams.leftMargin = getGtvStartPx() - room;
        gridParams.rightMargin = dpToPx(GTV_END_MARGIN_DP) - room;
        grid.setLayoutParams(gridParams);
        grid.setPadding(room, room, room, room);
        grid.setHorizontalSpacing(dpToPx(GTV_HORIZONTAL_SPACING_DP));
        grid.setVerticalSpacing(dpToPx(GTV_VERTICAL_SPACING_DP));
        grid.setClipToPadding(false);

        // Soft edge where the rows disappear under the title (above the room of the zoomed focused card)
        if (grid instanceof FadingVerticalGridView) {
            ((FadingVerticalGridView) grid).setTopFadeHeight(room + dpToPx(GTV_FADE_OVER_ITEMS_DP));
        }

        addSectionHeader((ViewGroup) view);
    }

    private void addSectionHeader(ViewGroup root) {
        Context context = root.getContext();
        float density = getResources().getDisplayMetrics().density;
        int heightPx = getResources().getDisplayMetrics().heightPixels;

        mSectionTitle = new TextView(context);
        mSectionTitle.setTextColor(ContextCompat.getColor(context, R.color.gtv_text_primary));
        mSectionTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        mSectionTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        mSectionTitle.setCompoundDrawablePadding((int) (12 * density));
        mSectionTitle.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout.LayoutParams titleParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        titleParams.leftMargin = getGtvStartPx();
        titleParams.topMargin = (int) (heightPx * 0.07f);
        root.addView(mSectionTitle, titleParams);

        mSectionSubtitle = new TextView(context);
        mSectionSubtitle.setTextColor(ContextCompat.getColor(context, R.color.gtv_text_secondary));
        mSectionSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        FrameLayout.LayoutParams subtitleParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        subtitleParams.leftMargin = getGtvStartPx();
        subtitleParams.topMargin = (int) (heightPx * 0.145f);
        root.addView(mSectionSubtitle, subtitleParams);

        applySectionInfo();
    }

    /**
     * Google TV: title (with icon) and short description of the section
     */
    public void setSectionInfo(String title, int iconResId, String subtitle) {
        mPendingTitle = title;
        mPendingIconResId = iconResId;
        mPendingSubtitle = subtitle;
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

        mSectionSubtitle.setText(mPendingSubtitle);
        mSectionSubtitle.setVisibility(TextUtils.isEmpty(mPendingSubtitle) ? View.GONE : View.VISIBLE);
    }

    // endregion

    @Override
    public int getPosition() {
        return getSelectedPosition();
    }

    @Override
    public void setPosition(int index) {
        if (index < 0) {
            return;
        }

        mSelectedItemIndex = index;
        mSelectedItem = null;

        if (mGridAdapter != null && index < mGridAdapter.size()) {
            setSelectedPosition(index);
            mSelectedItemIndex = -1;
        }
    }

    @Override
    public void selectItem(Video item) {
        if (item == null) {
            return;
        }

        mSelectedItem = item;
        mSelectedItemIndex = -1;

        if (mGridAdapter != null) {
            int index = mGridAdapter.indexOfAlt(item);

            if (index != -1) {
                setSelectedPosition(index);
                mSelectedItem = null;
            }
        }
    }

    @Override
    public void update(VideoGroup group) {
        int action = group.getAction();

        // Attempt to fix: IllegalStateException: Cannot call this method while RecyclerView is computing a layout or scrolling
        if ((action == VideoGroup.ACTION_SYNC || action == VideoGroup.ACTION_REPLACE) && getBrowseGrid() != null && getBrowseGrid().isComputingLayout()) {
            return;
        }

        // Smooth remove animation
        if (action == VideoGroup.ACTION_REMOVE || action == VideoGroup.ACTION_REMOVE_AUTHOR) {
            updateInt(group);
            return;
        }

        freeze(true);

        updateInt(group);

        freeze(false);
    }

    private void updateInt(VideoGroup group) {
        if (mGridAdapter == null) {
            mPendingUpdates.add(group);
            return;
        }

        int action = group.getAction();

        if (action == VideoGroup.ACTION_REPLACE) {
            clear();
        } else if (action == VideoGroup.ACTION_REMOVE) {
            mGridAdapter.remove(group);
            return;
        } else if (action == VideoGroup.ACTION_REMOVE_AUTHOR) {
            mGridAdapter.removeAuthor(group);
            return;
        } else if (action == VideoGroup.ACTION_SYNC) {
            mGridAdapter.sync(group);
            return;
        }

        if (group.isEmpty()) {
            return;
        }

        mGridAdapter.add(group);

        restorePosition();
    }

    private void restorePosition() {
        setPosition(mSelectedItemIndex);
        selectItem(mSelectedItem);

        if ((mSelectedItemIndex == -1 && mSelectedItem == null) || mGridAdapter == null || mGridAdapter.size() > RESTORE_MAX_SIZE) {
            LoadingManager.showLoading(getContext(), false);
            return;
        }

        // Item not found? Lookup item in next group.
        if (mMainPresenter.hasPendingActions()) {
            TickleManager.instance().runTask(mRestoreTask, 500);
        } else {
            mMainPresenter.onScrollEnd((Video) mGridAdapter.get(mGridAdapter.size() - 1));
        }

        // Run after all rx handlers
        Utils.post(() -> LoadingManager.showLoading(getContext(), true));
    }

    /**
     * Disable scrolling on partially updated grid. This shouldn't fix card position bug on Android 4.4.
     */
    private void freeze(boolean freeze) {
        if (getBrowseGrid() != null) {
            getBrowseGrid().setScrollEnabled(!freeze);
            getBrowseGrid().setAnimateChildLayout(!freeze);
        }
    }

    @Override
    public void clear() {
        if (mGridAdapter != null) {
            // Fix: Invalid item position -1(-1). Item count:84 androidx.leanback.widget.VerticalGridView
            freeze(true);

            mGridAdapter.clear();
        }
    }

    @Override
    public boolean isEmpty() {
        if (mGridAdapter == null) {
            return mPendingUpdates.isEmpty();
        }

        return mGridAdapter.isEmpty();
    }

    protected boolean isShorts() {
        return false;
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

                checkScrollEnd((Video) item);
            }
        }

        private void checkScrollEnd(Video item) {
            int size = mGridAdapter.size();
            int index = mGridAdapter.indexOf(item);

            if (index > (size - (isShorts() ? ViewUtil.GRID_SCROLL_CONTINUE_NUM * 2 : ViewUtil.GRID_SCROLL_CONTINUE_NUM))) {
                mMainPresenter.onScrollEnd((Video) mGridAdapter.get(size - 1));
            }
        }
    }
}
