package com.liskovsoft.smartyoutubetv2.tv.presenter;

import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Pair;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.Gravity;
import androidx.core.content.ContextCompat;
import androidx.core.widget.TextViewCompat;
import androidx.core.view.ViewCompat;

import androidx.leanback.widget.Presenter;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.browse.video.GridFragmentHelper;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;

public class SearchFieldPresenter extends Presenter {
    private static final String TAG = SearchFieldPresenter.class.getSimpleName();
    private int mWidth;
    private int mHeight;
    private int mModernWidth;

    /**
     * Google TV: pill like the menu search field
     */
    public void setModernLayout(int widthPx) {
        mModernWidth = widthPx;
    }

    public static class SearchFieldCallback {
        private String mText;

        public void onTextChanged(String text) {
            mText = text;
        }

        public String getText() {
            return mText;
        }
    }

    @Override
    public ViewHolder onCreateViewHolder(ViewGroup parent) {
        updateDimensions(parent.getContext());

        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        View contentView = inflater.inflate(R.layout.search_field, parent, false);

        EditText editField = contentView.findViewById(R.id.simple_edit_value);
        if (mModernWidth > 0) {
            applyModernStyle(editField);
        } else {
            ViewUtil.setDimensions(editField, mWidth, -1); // don't do auto height
        }
        contentView.setOnFocusChangeListener((v, hasFocus) -> {
            Log.d(TAG, "On edit field focused");
            if (hasFocus) {
                editField.requestFocus();
            }
        });

        editField.setOnClickListener(v -> {
            Log.d(TAG, "On click");
            Helpers.showKeyboardAlt(v.getContext(), v);
        });

        return new ViewHolder(contentView);
    }

    private void applyModernStyle(EditText editField) {
        Context context = editField.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        int accent = com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle.getAccentColor(context);
        int accentDim = com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle.getAccentDimColor(context);

        android.graphics.drawable.GradientDrawable focusedBg = new android.graphics.drawable.GradientDrawable();
        focusedBg.setCornerRadius(22 * density);
        focusedBg.setColor(0xFF1A1E2B);
        focusedBg.setStroke(Math.max(2, (int) (2 * density)), accent);

        android.graphics.drawable.GradientDrawable unfocusedBg = new android.graphics.drawable.GradientDrawable();
        unfocusedBg.setCornerRadius(22 * density);
        unfocusedBg.setColor(0x18FFFFFF);
        unfocusedBg.setStroke(Math.max(1, (int) density), accentDim);

        android.graphics.drawable.StateListDrawable bgSelector = new android.graphics.drawable.StateListDrawable();
        bgSelector.addState(new int[] {android.R.attr.state_focused}, focusedBg);
        bgSelector.addState(new int[] {}, unfocusedBg);

        ColorStateList textColors = new ColorStateList(
                new int[][] {new int[] {android.R.attr.state_focused}, new int[] {}},
                new int[] {0xFFF3F4F6, 0xB3FFFFFF});
        ColorStateList iconColors = new ColorStateList(
                new int[][] {new int[] {android.R.attr.state_focused}, new int[] {}},
                new int[] {accent, 0xB3FFFFFF});

        ViewUtil.setDimensions(editField, mModernWidth, (int) (44 * density));
        editField.setBackground(bgSelector);
        ViewCompat.setBackgroundTintList(editField, null);
        editField.setTextColor(textColors);
        editField.setHintTextColor(textColors);
        editField.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        editField.setGravity(Gravity.CENTER_VERTICAL);
        editField.setPadding((int) (16 * density), 0, (int) (16 * density), 0);
        editField.setCompoundDrawablePadding((int) (12 * density));

        Drawable icon = ContextCompat.getDrawable(context, R.drawable.ic_gtv_search);
        if (icon != null) {
            int size = (int) (20 * density);
            icon.setBounds(0, 0, size, size);
            editField.setCompoundDrawablesRelative(icon, null, null, null);
            TextViewCompat.setCompoundDrawableTintList(editField, iconColors);
        }
    }

    @Override
    public void onBindViewHolder(ViewHolder viewHolder, Object item) {
        SearchFieldCallback callback = (SearchFieldCallback) item;
        EditText editField = viewHolder.view.findViewById(R.id.simple_edit_value);
        if (editField.getTag() != null) {
            editField.removeTextChangedListener((TextWatcher) editField.getTag());
        }
        editField.setText(callback.getText());
        TextWatcher watcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {

            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {

            }

            @Override
            public void afterTextChanged(Editable s) {
                callback.onTextChanged(s.toString());
            }
        };
        editField.addTextChangedListener(watcher);
        editField.setTag(watcher);
    }

    @Override
    public void onUnbindViewHolder(ViewHolder viewHolder) {

    }

    private void updateDimensions(Context context) {
        Pair<Integer, Integer> dimens = getCardDimensPx(context);

        mWidth = dimens.first;
        mHeight = dimens.second;
    }

    private Pair<Integer, Integer> getCardDimensPx(Context context) {
        return GridFragmentHelper.getCardDimensPx(
                context, R.dimen.channel_card_width,
                R.dimen.channel_card_height,
                MainUIData.instance(context).getVideoGridScale(),
                true);
    }
}
