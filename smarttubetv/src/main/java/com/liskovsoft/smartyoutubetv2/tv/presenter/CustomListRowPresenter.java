package com.liskovsoft.smartyoutubetv2.tv.presenter;

import androidx.leanback.widget.ListRowPresenter;
import androidx.leanback.widget.RowPresenter;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;

public class CustomListRowPresenter extends ListRowPresenter {
    public CustomListRowPresenter() {
        this(ViewUtil.FOCUS_ZOOM_FACTOR);
    }

    public CustomListRowPresenter(int focusZoomFactor) {
        super(focusZoomFactor, ViewUtil.FOCUS_DIMMER_ENABLED);
        setSelectEffectEnabled(ViewUtil.ROW_SELECT_EFFECT_ENABLED);
    }

    @Override
    protected void initializeRowViewHolder(RowPresenter.ViewHolder holder) {
        super.initializeRowViewHolder(holder);

        // Google TV: the cards scrolled to the left fade out before the rail (instead of a hard cut)
        if (ModernCardStyle.isEnabled(holder.view.getContext())) {
            ((ListRowPresenter.ViewHolder) holder).getGridView().setLeftEdgeErase(true);
        }
    }
}
