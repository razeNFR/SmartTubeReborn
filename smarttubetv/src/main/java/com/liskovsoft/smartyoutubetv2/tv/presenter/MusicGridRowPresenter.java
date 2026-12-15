package com.liskovsoft.smartyoutubetv2.tv.presenter;

import android.view.ViewGroup;

import androidx.leanback.widget.HeaderItem;
import androidx.leanback.widget.ListRow;
import androidx.leanback.widget.ListRowPresenter;
import androidx.leanback.widget.ObjectAdapter;
import androidx.leanback.widget.RowPresenter;

/**
 * YouTube Music grid shelf ("Quick picks"): several rows of titles that scroll column by column
 */
public class MusicGridRowPresenter extends CustomListRowPresenter {
    /**
     * A row shown as a grid
     */
    public static class MusicGridRow extends ListRow {
        public MusicGridRow(HeaderItem header, ObjectAdapter adapter) {
            super(header, adapter);
        }
    }

    public MusicGridRowPresenter(int focusZoomFactor, int numRows) {
        super(focusZoomFactor);
        setNumRows(numRows);
    }

    @Override
    protected void initializeRowViewHolder(RowPresenter.ViewHolder holder) {
        super.initializeRowViewHolder(holder);
        ((ListRowPresenter.ViewHolder) holder).getGridView().setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
