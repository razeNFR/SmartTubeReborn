package com.liskovsoft.smartyoutubetv2.tv.ui.widgets.gtv;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.widget.ImageViewCompat;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.RequestOptions;
import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.SearchPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.AccountSelectionPresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;
import com.liskovsoft.smartyoutubetv2.tv.R;

/**
 * Google TV menu: profile (switch account) and search on top of the sections
 */
public final class GtvMenuTop {
    private GtvMenuTop() {}

    public interface OnFocusInside {
        void onFocusInside(boolean hasFocus);
    }

    public static View create(Context context) {
        return create(context, null, null, null);
    }

    /**
     * @param onProfileClicked called before the account switch
     */
    public static View create(Context context, Runnable onProfileClicked, OnFocusInside onFocusInside, Runnable onDownFromSearch) {
        float density = context.getResources().getDisplayMetrics().density;

        LinearLayout top = new LinearLayout(context);
        top.setId(R.id.gtv_menu_top);
        top.setOrientation(LinearLayout.VERTICAL);

        // Profile
        LinearLayout profile = new LinearLayout(context);
        profile.setId(R.id.gtv_menu_profile);
        profile.setOrientation(LinearLayout.HORIZONTAL);
        profile.setGravity(Gravity.CENTER_VERTICAL);
        profile.setFocusable(true);
        profile.setFocusableInTouchMode(true);
        profile.setBackgroundResource(R.drawable.gtv_menu_item_background);
        profile.setPadding((int) (10 * density), 0, (int) (16 * density), 0);
        profile.setOnClickListener(v -> {
            if (onProfileClicked != null) {
                onProfileClicked.run();
            }
            AccountSelectionPresenter.instance(context).nextAccountOrDialog();
        });

        ImageView avatar = new ImageView(context);
        avatar.setDuplicateParentStateEnabled(false);
        int avatarSize = (int) (34 * density);
        profile.addView(avatar, new LinearLayout.LayoutParams(avatarSize, avatarSize));

        LinearLayout names = new LinearLayout(context);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setDuplicateParentStateEnabled(true);
        TextView name = new TextView(context);
        name.setDuplicateParentStateEnabled(true);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        name.setTextColor(ContextCompat.getColorStateList(context, R.color.gtv_menu_main_content));
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        names.addView(name);
        TextView subtitle = new TextView(context);
        subtitle.setDuplicateParentStateEnabled(true);
        subtitle.setText(R.string.gtv_menu_switch_account);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        subtitle.setTextColor(ContextCompat.getColorStateList(context, R.color.gtv_menu_explore_content));
        names.addView(subtitle);
        LinearLayout.LayoutParams namesParams = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        namesParams.setMarginStart((int) (12 * density));
        profile.addView(names, namesParams);

        top.addView(profile, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (int) (54 * density)));

        // Search
        LinearLayout search = new LinearLayout(context);
        search.setId(R.id.gtv_menu_search);
        search.setOrientation(LinearLayout.HORIZONTAL);
        search.setGravity(Gravity.CENTER_VERTICAL);
        search.setFocusable(true);
        search.setFocusableInTouchMode(true);
        search.setBackgroundResource(R.drawable.gtv_menu_search_background);
        search.setPadding((int) (16 * density), 0, (int) (16 * density), 0);
        search.setOnClickListener(v -> SearchPresenter.instance(context).startSearch(null));

        ImageView searchIcon = new ImageView(context);
        searchIcon.setDuplicateParentStateEnabled(true);
        searchIcon.setImageResource(R.drawable.ic_gtv_search);
        ImageViewCompat.setImageTintList(searchIcon, ContextCompat.getColorStateList(context, R.color.gtv_menu_explore_content));
        int iconSize = (int) (20 * density);
        search.addView(searchIcon, new LinearLayout.LayoutParams(iconSize, iconSize));

        TextView searchText = new TextView(context);
        searchText.setDuplicateParentStateEnabled(true);
        searchText.setText(R.string.gtv_search_hint);
        searchText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        searchText.setTextColor(ContextCompat.getColorStateList(context, R.color.gtv_menu_explore_content));
        LinearLayout.LayoutParams searchTextParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        searchTextParams.setMarginStart((int) (14 * density));
        search.addView(searchText, searchTextParams);

        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (int) (44 * density));
        searchParams.topMargin = (int) (12 * density);
        searchParams.bottomMargin = (int) (14 * density);
        top.addView(search, searchParams);

        // Dpad inside the block (the list below is reached with the down key)
        profile.setNextFocusDownId(R.id.gtv_menu_search);
        search.setNextFocusUpId(R.id.gtv_menu_profile);
        profile.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                return true; // top of the menu
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    search.requestFocus();
                }
                return true;
            }
            return false;
        });
        search.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    profile.requestFocus();
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && onDownFromSearch != null) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    onDownFromSearch.run();
                }
                return true;
            }
            return false;
        });

        if (onFocusInside != null) {
            View.OnFocusChangeListener focusListener = (v, hasFocus) ->
                    onFocusInside.onFocusInside(profile.hasFocus() || search.hasFocus());
            profile.setOnFocusChangeListener(focusListener);
            search.setOnFocusChangeListener(focusListener);
        }

        update(top);

        return top;
    }

    /**
     * Shows the current account (name and picture)
     */
    public static void update(View top) {
        if (top == null) {
            return;
        }

        Context context = top.getContext();
        LinearLayout profile = top.findViewById(R.id.gtv_menu_profile);
        if (profile == null) {
            return;
        }

        ImageView avatar = (ImageView) profile.getChildAt(0);
        TextView name = (TextView) ((LinearLayout) profile.getChildAt(1)).getChildAt(0);

        Account account = MediaServiceManager.instance().getSelectedAccount();
        String accountName = account != null ? (account.getName() != null ? account.getName() : account.getEmail()) : null;
        name.setText(accountName != null ? accountName : context.getString(R.string.dialog_account_none));

        if (account != null && account.getAvatarImageUrl() != null) {
            avatar.setBackground(null);
            avatar.setPadding(0, 0, 0, 0);
            ImageViewCompat.setImageTintList(avatar, null);
            Glide.with(context).load(account.getAvatarImageUrl()).apply(RequestOptions.circleCropTransform()).into(avatar);
        } else {
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(ContextCompat.getColor(context, R.color.gtv_surface_variant));
            avatar.setImageResource(R.drawable.browse_title_account);
            avatar.setBackground(circle);
            int padding = (int) (6 * context.getResources().getDisplayMetrics().density);
            avatar.setPadding(padding, padding, padding, padding);
            ImageViewCompat.setImageTintList(avatar, ColorStateList.valueOf(ContextCompat.getColor(context, R.color.gtv_text_secondary)));
        }
    }
}
