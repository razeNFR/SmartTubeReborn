package com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.headers;

import android.view.ViewGroup;
import android.widget.RelativeLayout;
import androidx.leanback.widget.FocusHighlightHelper;
import androidx.leanback.widget.VerticalGridView;
import android.os.Bundle;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.gtv.GtvMenuTop;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import android.view.KeyEvent;
import android.view.View;
import android.view.View.OnLayoutChangeListener;
import androidx.leanback.app.HeadersSupportFragment;
import androidx.leanback.widget.ItemBridgeAdapter;
import androidx.leanback.widget.Row;
import androidx.leanback.widget.RowHeaderPresenter;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.helpers.KeyHelpers;

public class ExtendedHeadersSupportFragment extends HeadersSupportFragment {
    public interface OnHeaderLongPressedListener {
        /**
         * Called when a header item has been long pressed.
         *
         * @param viewHolder Row ViewHolder object corresponding to the selected Header.
         * @param row Row object corresponding to the selected Header.
         */
        void onHeaderLongPressed(RowHeaderPresenter.ViewHolder viewHolder, Row row);
    }

    private OnHeaderLongPressedListener mOnHeaderLongPressedListener;
    private boolean mIsModernStyle;
    // Google TV: account switched from the profile item. The sections are reloaded (that moves the focus),
    // the focus goes back to the profile and the name/picture are updated.
    private static final long PROFILE_FOCUS_RESTORE_MS = 2_500; // the user stays on the profile during the reload
    private final MediaServiceManager.AccountChangeListener mAccountListener = account -> {
        View view = getView();
        if (view != null) {
            view.post(() -> {
                GtvMenuTop.update(view.findViewById(R.id.gtv_menu_top));
                restoreProfileFocus();
            });
        }
    };

    private void restoreProfileFocus() {
        View view = getView();
        View profile = view != null ? view.findViewById(R.id.gtv_menu_profile) : null;
        if (profile != null && profile.isShown() && !profile.hasFocus()) {
            profile.requestFocus();
        }
    }

    /**
     * While the profile or the search has the focus, the sections list can't take it
     * (it grabs the focus when the selected section is loaded or the list is rebuilt after an account switch).
     * Down from the search gives the focus back to the list.
     */
    private void setListFocusBlocked(boolean blocked) {
        VerticalGridView grid = getVerticalGridView();
        if (grid != null) {
            grid.setDescendantFocusability(blocked ? ViewGroup.FOCUS_BLOCK_DESCENDANTS : ViewGroup.FOCUS_AFTER_DESCENDANTS);
        }
    }

    private void onTopFocusChanged(boolean topHasFocus) {
        setListFocusBlocked(topHasFocus);
    }

    private void focusList() {
        setListFocusBlocked(false);
        VerticalGridView grid = getVerticalGridView();
        if (grid != null) {
            grid.requestFocus();
        }
    }

    @Override
    public void onDestroyView() {
        MediaServiceManager.instance().removeAccountListener(mAccountListener);
        super.onDestroyView();
    }

    public ExtendedHeadersSupportFragment() {
        Helpers.setField(this, "mAdapterListener", mCustomAdapterListener);
    }

    /**
     * Google TV: full height panel, profile and search on top, list aligned to the top
     */
    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        if (getContext() == null || !ModernCardStyle.isEnabled(getContext()) || !(view instanceof RelativeLayout) || getVerticalGridView() == null) {
            return;
        }

        mIsModernStyle = true;
        float density = getResources().getDisplayMetrics().density;
        RelativeLayout root = (RelativeLayout) view;

        root.setBackgroundResource(R.drawable.gtv_menu_panel);
        int horizontalPadding = getResources().getDimensionPixelSize(R.dimen.gtv_menu_horizontal_padding);
        root.setPadding(horizontalPadding, (int) (36 * density), horizontalPadding, (int) (16 * density));
        View fadeEdge = root.findViewById(R.id.fade_out_edge);
        if (fadeEdge != null) {
            fadeEdge.setVisibility(View.GONE);
        }

        View top = GtvMenuTop.create(getContext(), null, this::onTopFocusChanged, this::focusList);
        MediaServiceManager.instance().addAccountListener(mAccountListener);
        RelativeLayout.LayoutParams topParams = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topParams.addRule(RelativeLayout.ALIGN_PARENT_TOP);
        root.addView(top, topParams);

        VerticalGridView grid = getVerticalGridView();
        grid.setBackground(null);
        RelativeLayout.LayoutParams gridParams = (RelativeLayout.LayoutParams) grid.getLayoutParams();
        gridParams.width = ViewGroup.LayoutParams.MATCH_PARENT;
        gridParams.addRule(RelativeLayout.BELOW, R.id.gtv_menu_top);
        grid.setLayoutParams(gridParams);
        grid.setPadding(0, (int) (8 * density), 0, (int) (8 * density));
        grid.setVerticalSpacing((int) (2 * density));
        alignToTop();

        // No zoom on the focused item (the pill would overflow the panel)
        if (getBridgeAdapter() != null) {
            FocusHighlightHelper.setupHeaderItemFocusHighlight(getBridgeAdapter(), false);
        }
    }

    @Override
    public void onResume() {
        super.onResume();

        if (mIsModernStyle && getView() != null) {
            // The account might have changed
            GtvMenuTop.update(getView().findViewById(R.id.gtv_menu_top));
        }
    }

    /**
     * Google TV: the list starts at the top (the default centers the selected item)
     */
    @Override
    public void setAlignment(int windowAlignOffsetTop) {
        super.setAlignment(windowAlignOffsetTop);

        if (mIsModernStyle) {
            alignToTop();
        }
    }

    private void alignToTop() {
        VerticalGridView grid = getVerticalGridView();
        if (grid == null) {
            return;
        }
        grid.setItemAlignmentOffset(0);
        grid.setItemAlignmentOffsetPercent(VerticalGridView.ITEM_ALIGN_OFFSET_PERCENT_DISABLED);
        grid.setWindowAlignment(VerticalGridView.WINDOW_ALIGN_BOTH_EDGE);
        grid.setWindowAlignmentOffset(0);
        grid.setWindowAlignmentOffsetPercent(40);
    }

    public void setOnHeaderLongPressedListener(OnHeaderLongPressedListener listener) {
        mOnHeaderLongPressedListener = listener;
    }

    private final ItemBridgeAdapter.AdapterListener mCustomAdapterListener =
            new ItemBridgeAdapter.AdapterListener() {
                @Override
                public void onCreate(final ItemBridgeAdapter.ViewHolder viewHolder) {
                    ItemBridgeAdapter.Wrapper wrapper = (ItemBridgeAdapter.Wrapper) Helpers.getField(ExtendedHeadersSupportFragment.this, "mWrapper");
                    OnLayoutChangeListener layoutChangeListener = (OnLayoutChangeListener) Helpers.getField(ExtendedHeadersSupportFragment.this, "sLayoutChangeListener");

                    View headerView = viewHolder.getViewHolder().view;
                    headerView.setOnClickListener(v -> {
                        OnHeaderClickedListener onHeaderClickedListener =
                                (OnHeaderClickedListener) Helpers.getField(ExtendedHeadersSupportFragment.this, "mOnHeaderClickedListener");
                        if (onHeaderClickedListener != null) {
                            onHeaderClickedListener.onHeaderClicked(
                                    (RowHeaderPresenter.ViewHolder) viewHolder.getViewHolder(),
                                    (Row) viewHolder.getItem());
                        }
                    });

                    // NEW CODE
                    headerView.setOnLongClickListener(v -> {
                        if (mOnHeaderLongPressedListener != null) {
                            mOnHeaderLongPressedListener.onHeaderLongPressed(
                                    (RowHeaderPresenter.ViewHolder) viewHolder.getViewHolder(),
                                    (Row) viewHolder.getItem());
                            return true; // don't provoke single click event
                        }

                        return false; // work as usual
                    });

                    // NEW CODE
                    headerView.setOnKeyListener((v, keyCode, event) -> {
                        if (mOnHeaderLongPressedListener != null) {
                            if (KeyHelpers.isMenuKey(keyCode)) {
                                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                                    mOnHeaderLongPressedListener.onHeaderLongPressed(
                                            (RowHeaderPresenter.ViewHolder) viewHolder.getViewHolder(),
                                            (Row) viewHolder.getItem());
                                }
                            }
                        }

                        return false; // enable navigation events
                    });

                    if (wrapper != null) {
                        viewHolder.itemView.addOnLayoutChangeListener(layoutChangeListener);
                    } else {
                        headerView.addOnLayoutChangeListener(layoutChangeListener);
                    }
                }

            };
}
