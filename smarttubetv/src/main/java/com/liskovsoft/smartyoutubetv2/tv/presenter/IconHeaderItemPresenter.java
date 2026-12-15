package com.liskovsoft.smartyoutubetv2.tv.presenter;

import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.leanback.widget.HeaderItem;
import androidx.leanback.widget.ListRow;
import androidx.leanback.widget.PageRow;
import androidx.leanback.widget.Presenter;
import androidx.leanback.widget.RowHeaderPresenter;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.music.GtvSidebarMiniPlayer;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;

public class IconHeaderItemPresenter extends RowHeaderPresenter {
    private static final String TAG = IconHeaderItemPresenter.class.getSimpleName();
    private float mUnselectedAlpha;
    private final int mResId;
    private final String mIconUrl;
    private Drawable mDefaultIcon;
    private boolean mIsModernStyle;

    public IconHeaderItemPresenter(int resId, String iconUrl) {
        mResId = resId;
        mIconUrl = iconUrl;
    }

    @Override
    public ViewHolder onCreateViewHolder(ViewGroup viewGroup) {
        mUnselectedAlpha = viewGroup.getResources()
                .getFraction(R.fraction.lb_browse_header_unselect_alpha, 1, 1);
        LayoutInflater inflater = (LayoutInflater) viewGroup.getContext()
                .getSystemService(Context.LAYOUT_INFLATER_SERVICE);
        mDefaultIcon = new ColorDrawable(ContextCompat.getColor(viewGroup.getContext(), R.color.lb_grey));

        // Google TV: pill items, no dimming (the focused item is on an accent pill)
        mIsModernStyle = ModernCardStyle.isEnabled(viewGroup.getContext());
        View view = inflater.inflate(mIsModernStyle ? R.layout.gtv_header_item : R.layout.icon_header_item, null);
        view.setAlpha(mIsModernStyle ? 1f : mUnselectedAlpha); // Initialize icons to be at half-opacity.
        if (mIsModernStyle) {
            // Full width items (the pill spans the whole menu, the group caption doesn't limit the width)
            view.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            // The container wraps its content: force the width of the menu
            int width = viewGroup.getResources().getDimensionPixelSize(R.dimen.lb_browse_headers_width)
                    - viewGroup.getResources().getDimensionPixelSize(R.dimen.gtv_menu_horizontal_padding) * 2
                    - viewGroup.getResources().getDimensionPixelSize(R.dimen.gtv_menu_item_end_gap);
            view.setMinimumWidth(width);
            View row = view.findViewById(R.id.gtv_menu_row);
            if (row != null) {
                row.setMinimumWidth(width);
            }
        }

        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(Presenter.ViewHolder viewHolder, Object item) {
        HeaderItem headerItem;

        if (item instanceof PageRow) {
            headerItem = ((PageRow) item).getHeaderItem();
        } else {
            headerItem = ((ListRow) item).getHeaderItem();
        }

        View rootView = viewHolder.view;
        rootView.setFocusable(true);

        ImageView iconView = rootView.findViewById(R.id.header_icon);
        if (iconView != null) {
            if (mIconUrl != null) {
                // Channel and playlist pictures keep their colors
                androidx.core.widget.ImageViewCompat.setImageTintList(iconView, null);
                Glide.with(rootView.getContext())
                        .load(mIconUrl)
                        .apply(ViewUtil.glideOptions().error(mDefaultIcon))
                        .listener(mErrorListener)
                        .into(iconView);

                //ViewUtil.makeMonochrome(iconView);
            } else {
                Drawable icon = mResId > 0 ? ContextCompat.getDrawable(rootView.getContext(), mResId) : mDefaultIcon;
                iconView.setImageDrawable(icon);
            }
        }

        TextView label = rootView.findViewById(R.id.header_label);
        if (label != null) {
            label.setText(headerItem.getName());
        }

        if (mIsModernStyle) {
            applyMenuRole(rootView, sRoleProvider != null ? sRoleProvider.getRole(headerItem.getId()) : ROLE_MAIN);
            bindMusicMiniPlayer(rootView, headerItem.getId());
        }
    }

    private static java.lang.ref.WeakReference<View> sMusicHeaderRoot;
    private static Runnable sOnMiniPlayerStateChanged;

    public static void setOnMiniPlayerStateChanged(@Nullable Runnable listener) {
        sOnMiniPlayerStateChanged = listener;
    }

    public static void refreshMusicMiniPlayer() {
        View root = sMusicHeaderRoot != null ? sMusicHeaderRoot.get() : null;
        if (root != null && androidx.core.view.ViewCompat.isAttachedToWindow(root)) {
            syncMusicMiniPlayer(root);
        }
    }

    private static void bindMusicMiniPlayer(View rootView, long headerId) {
        if (!(rootView instanceof android.widget.LinearLayout)) {
            return;
        }
        android.widget.LinearLayout container = (android.widget.LinearLayout) rootView;
        GtvSidebarMiniPlayer existing = container.findViewWithTag("gtv_sidebar_mini_player");

        if (headerId != MediaGroup.TYPE_MUSIC) {
            if (existing != null) {
                existing.stopPolling();
                existing.setVisibility(View.GONE);
            }
            applyMiniPlayerFocusMode(container, false);
            return;
        }

        sMusicHeaderRoot = new java.lang.ref.WeakReference<>(container);
        if (existing == null) {
            Context ctx = container.getContext();
            float d = ctx.getResources().getDisplayMetrics().density;
            existing = new GtvSidebarMiniPlayer(ctx);
            existing.setTag("gtv_sidebar_mini_player");
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Math.round(6 * d);
            lp.bottomMargin = Math.round(6 * d);
            container.addView(existing, lp);

            final android.widget.LinearLayout finalContainer = container;
            existing.setOnVisibilityChangedListener(active -> {
                applyMiniPlayerFocusMode(finalContainer, active);
                if (sOnMiniPlayerStateChanged != null) {
                    sOnMiniPlayerStateChanged.run();
                }
            });
            existing.setOnClosedByUser(() -> {
                applyMiniPlayerFocusMode(finalContainer, false);
                finalContainer.requestFocus();
                if (sOnMiniPlayerStateChanged != null) {
                    sOnMiniPlayerStateChanged.run();
                }
            });
        }
        syncMusicMiniPlayer(container);
    }

    private static void syncMusicMiniPlayer(View rootView) {
        if (!(rootView instanceof android.widget.LinearLayout)) {
            return;
        }
        android.widget.LinearLayout container = (android.widget.LinearLayout) rootView;
        GtvSidebarMiniPlayer mini = container.findViewWithTag("gtv_sidebar_mini_player");
        boolean active = mini != null && mini.refresh();
        applyMiniPlayerFocusMode(container, active);
    }

    private static void applyMiniPlayerFocusMode(android.widget.LinearLayout container, boolean miniActive) {
        View menuRow = container.findViewById(R.id.gtv_menu_row);
        if (menuRow == null) {
            return;
        }
        if (miniActive) {
            container.setFocusable(false);
            container.setFocusableInTouchMode(false);
            container.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            menuRow.setDuplicateParentStateEnabled(false);
            menuRow.setFocusable(true);
            menuRow.setFocusableInTouchMode(true);
            menuRow.setOnClickListener(v -> container.performClick());
            menuRow.setOnLongClickListener(v -> container.performLongClick());
        } else {
            menuRow.setFocusable(false);
            menuRow.setFocusableInTouchMode(false);
            menuRow.setOnClickListener(null);
            menuRow.setOnLongClickListener(null);
            menuRow.setDuplicateParentStateEnabled(true);
            container.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            container.setFocusable(true);
        }
    }

    // Google TV menu: main sections, "Explore" group (smaller), settings at the end
    public static final int ROLE_MAIN = 0;
    public static final int ROLE_EXPLORE = 1;
    public static final int ROLE_EXPLORE_FIRST = 2;
    public static final int ROLE_SETTINGS = 3;

    public interface RoleProvider {
        int getRole(long headerId);
    }

    private static RoleProvider sRoleProvider;

    public static void setRoleProvider(RoleProvider provider) {
        sRoleProvider = provider;
    }

    private static void applyMenuRole(View rootView, int role) {
        View caption = rootView.findViewById(R.id.gtv_menu_caption);
        View divider = rootView.findViewById(R.id.gtv_menu_divider);
        View row = rootView.findViewById(R.id.gtv_menu_row);
        ImageView icon = rootView.findViewById(R.id.header_icon);
        TextView label = rootView.findViewById(R.id.header_label);

        if (caption == null || divider == null || row == null || icon == null || label == null) {
            return;
        }

        Context context = rootView.getContext();
        boolean isMain = role == ROLE_MAIN;

        if (caption instanceof TextView) {
            ((TextView) caption).setText(R.string.gtv_menu_explore);
        }
        caption.setVisibility(role == ROLE_EXPLORE_FIRST ? View.VISIBLE : View.GONE);
        divider.setVisibility(role == ROLE_SETTINGS ? View.VISIBLE : View.GONE);

        ViewGroup.LayoutParams rowParams = row.getLayoutParams();
        rowParams.height = context.getResources().getDimensionPixelSize(isMain ? R.dimen.gtv_menu_main_item_height : R.dimen.gtv_menu_explore_item_height);
        row.setLayoutParams(rowParams);

        int iconSize = context.getResources().getDimensionPixelSize(isMain ? R.dimen.gtv_menu_main_icon_size : R.dimen.gtv_menu_explore_icon_size);
        ViewGroup.LayoutParams iconParams = icon.getLayoutParams();
        iconParams.width = iconSize;
        iconParams.height = iconSize;
        icon.setLayoutParams(iconParams);

        label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                context.getResources().getDimension(isMain ? R.dimen.gtv_menu_main_text_size : R.dimen.gtv_menu_explore_text_size));

        android.content.res.ColorStateList content = ContextCompat.getColorStateList(context,
                isMain ? R.color.gtv_menu_main_content : R.color.gtv_menu_explore_content);
        label.setTextColor(content);
        if (androidx.core.widget.ImageViewCompat.getImageTintList(icon) != null) {
            androidx.core.widget.ImageViewCompat.setImageTintList(icon, content);
        }
    }

    @Override
    public void onUnbindViewHolder(Presenter.ViewHolder viewHolder) {
        // NOP
    }

    // TODO: This is a temporary fix. Remove me when leanback onCreateViewHolder no longer sets the
    // mUnselectAlpha, and also assumes the xml inflation will return a RowHeaderView.
    @Override
    protected void onSelectLevelChanged(RowHeaderPresenter.ViewHolder holder) {
        if (mIsModernStyle) {
            holder.view.setAlpha(1f);
            return;
        }
        holder.view.setAlpha(mUnselectedAlpha + holder.getSelectLevel() *
                (1.0f - mUnselectedAlpha));
    }

    private final RequestListener<Drawable> mErrorListener = new RequestListener<Drawable>() {
        @Override
        public boolean onLoadFailed(@Nullable GlideException e, Object model, Target<Drawable> target, boolean isFirstResource) {
            Log.e(TAG, "Glide load failed: " + e);
            return false;
        }

        @Override
        public boolean onResourceReady(Drawable resource, Object model, Target<Drawable> target, DataSource dataSource, boolean isFirstResource) {
            return false;
        }
    };
}
