package com.liskovsoft.smartyoutubetv2.tv.ui.browse.settings;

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
import androidx.leanback.widget.ArrayObjectAdapter;
import androidx.leanback.widget.FocusHighlight;
import androidx.leanback.widget.OnItemViewClickedListener;
import androidx.leanback.widget.Presenter;
import androidx.leanback.widget.Row;
import androidx.leanback.widget.RowPresenter;
import androidx.leanback.widget.VerticalGridPresenter;
import androidx.leanback.widget.VerticalGridView;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SettingsGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SettingsItem;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.prefs.GeneralData;
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.common.utils.SimpleEditDialog;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.presenter.CustomVerticalGridPresenter;
import com.liskovsoft.smartyoutubetv2.tv.presenter.SettingsCardPresenter;
import com.liskovsoft.smartyoutubetv2.tv.ui.browse.interfaces.SettingsSection;
import com.liskovsoft.smartyoutubetv2.tv.ui.common.LeanbackActivity;
import com.liskovsoft.smartyoutubetv2.tv.ui.common.UriBackgroundManager;
import com.liskovsoft.smartyoutubetv2.tv.ui.mod.fragments.GridFragment;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.gtv.FadingVerticalGridView;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;

import java.util.ArrayList;
import java.util.List;

public class SettingsGridFragment extends GridFragment implements SettingsSection {
    private static final String TAG = SettingsGridFragment.class.getSimpleName();
    private static final int GTV_COLUMNS = 2;
    private static final int GTV_FOCUS_ROOM_DP = 16;
    private static final int GTV_FADE_OVER_ITEMS_DP = 12;
    private static final int GTV_HORIZONTAL_SPACING_DP = 16;
    private static final int GTV_VERTICAL_SPACING_DP = 12;
    private static final int GTV_START_MARGIN_DP = 48;
    private static final int GTV_END_MARGIN_DP = 48;
    private static final float GTV_GRID_TOP = 0.21f;

    private ArrayObjectAdapter mSettingsAdapter;
    private SettingsCardPresenter mCardPresenter;
    private BrowsePresenter mMainPresenter;
    private UriBackgroundManager mBackgroundManager;
    private final List<SettingsGroup> mPendingUpdates = new ArrayList<>();

    private TextView mSectionTitle;
    private TextView mSectionSubtitle;
    private String mPendingTitle;
    private String mPendingSubtitle;
    private int mPendingIconResId;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        mMainPresenter = BrowsePresenter.instance(getContext());
        mBackgroundManager = ((LeanbackActivity) getActivity()).getBackgroundManager();

        setupAdapter();
        setupEventListeners();
        applyPendingUpdates();

        if (getMainFragmentAdapter().getFragmentHost() != null) {
            getMainFragmentAdapter().getFragmentHost().notifyDataReady(getMainFragmentAdapter());
        }
    }

    @Override
    protected void showOrHideTitle() {
        // NOP. Always show Browse fragment title
    }

    private int dpToPx(int dp) {
        return (int) (dp * getResources().getDisplayMetrics().density);
    }

    private int getGtvStartPx() {
        boolean isModern = getContext() != null && ModernCardStyle.isEnabled(getContext());
        int railWidth = isModern ? getResources().getDimensionPixelSize(R.dimen.gtv_rail_width) : 0;
        return railWidth + dpToPx(GTV_START_MARGIN_DP);
    }

    private int getGtvGridWidthPx() {
        return getResources().getDisplayMetrics().widthPixels - getGtvStartPx() - dpToPx(GTV_END_MARGIN_DP);
    }

    private void applyPendingUpdates() {
        for (SettingsGroup group : mPendingUpdates) {
            update(group);
        }

        mPendingUpdates.clear();
    }

    private void setupEventListeners() {
        setOnItemViewClickedListener(new ItemViewClickedListener());
    }

    private void setupAdapter() {
        mCardPresenter = new SettingsCardPresenter();
        mCardPresenter.setGridLayout(GTV_COLUMNS, getGtvGridWidthPx(), dpToPx(GTV_HORIZONTAL_SPACING_DP));

        VerticalGridPresenter presenter = new CustomVerticalGridPresenter(
                R.layout.gtv_vertical_grid, R.id.browse_grid, FocusHighlight.ZOOM_FACTOR_XSMALL);
        presenter.enableChildRoundedCorners(false);
        presenter.setNumberOfColumns(GTV_COLUMNS);
        setGridPresenter(presenter);

        if (mSettingsAdapter == null) {
            mSettingsAdapter = new ArrayObjectAdapter(mCardPresenter);
            setAdapter(mSettingsAdapter);
        }
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        if (getContext() == null || !(view instanceof ViewGroup) || getBrowseGrid() == null) {
            return;
        }

        int topPx = (int) (getResources().getDisplayMetrics().heightPixels * GTV_GRID_TOP);
        VerticalGridView grid = getBrowseGrid();
        int room = dpToPx(GTV_FOCUS_ROOM_DP);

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

        if (TextUtils.isEmpty(mPendingTitle)) {
            mPendingTitle = context.getString(R.string.header_settings);
            mPendingIconResId = R.drawable.icon_settings;
            mPendingSubtitle = context.getString(R.string.gtv_section_settings);
        }

        applySectionInfo();
    }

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
            DrawableCompat.setTint(icon, com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle.getAccentColor(getContext()));
            icon.setBounds(0, 0, size, size);
        }
        mSectionTitle.setCompoundDrawablesRelative(icon, null, null, null);

        mSectionSubtitle.setText(mPendingSubtitle);
        mSectionSubtitle.setVisibility(TextUtils.isEmpty(mPendingSubtitle) ? View.GONE : View.VISIBLE);
    }

    @Override
    public void clear() {
        if (mSettingsAdapter != null) {
            mSettingsAdapter.clear();
        }
    }

    @Override
    public boolean isEmpty() {
        if (mSettingsAdapter == null) {
            return mPendingUpdates.isEmpty();
        }

        return mSettingsAdapter.size() == 0;
    }

    @Override
    public void update(SettingsGroup group) {
        if (mSettingsAdapter == null) {
            mPendingUpdates.add(group);
            return;
        }

        // Always clear (continuation not supported)
        clear();

        if (group != null) {
            for (SettingsItem item : group.getItems()) {
                mSettingsAdapter.add(item);
            }
        }
    }

    private MainUIData getMainUIData() {
        return MainUIData.instance(getContext());
    }

    private GeneralData getGeneralData() {
        return GeneralData.instance(getContext());
    }

    private final class ItemViewClickedListener implements OnItemViewClickedListener {
        @Override
        public void onItemClicked(Presenter.ViewHolder itemViewHolder, Object item,
                                  RowPresenter.ViewHolder rowViewHolder, Row row) {

            if (item instanceof SettingsItem) {
                String password = getGeneralData().getSettingsPassword();

                if (password == null) {
                    ((SettingsItem) item).onClick.run();
                } else {
                    SimpleEditDialog.showPassword(
                            getContext(),
                            getContext().getString(R.string.enter_settings_password),
                            null,
                            newValue -> {
                                if (Utils.passwordMatch(password, newValue)) {
                                    ((SettingsItem) item).onClick.run();
                                    return true;
                                }
                                return false;
                            });
                }
            }
        }
    }
}
