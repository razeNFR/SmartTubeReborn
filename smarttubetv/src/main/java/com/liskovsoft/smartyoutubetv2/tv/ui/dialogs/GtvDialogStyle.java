package com.liskovsoft.smartyoutubetv2.tv.ui.dialogs;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build.VERSION;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.RadioButton;
import android.widget.Switch;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;

/**
 * SmartTube Reborn modern dialogs (settings, long press menus, player options).
 * Applied once on the dialog root: floating glassmorphism panel, accent-bordered focus pills,
 * single-switch rendering, check marks, and smooth slide-in transitions.
 */
public final class GtvDialogStyle {
    private static final int PANEL_MARGIN_DP = 24;
    private static final int PANEL_RADIUS_DP = 22;
    private static final int ITEM_INSET_H_DP = 10;
    private static final int ITEM_INSET_V_DP = 3;
    private static final int ITEM_PADDING_H_DP = 20;
    private static final int PANEL_COLOR = 0xF4141720;
    private static final int PANEL_COLOR_TRANSPARENT = 0xCC141720; // over the playing video
    private static final int FOCUSED_PILL_BG = 0xFF23293A;
    private static final int STYLED_TAG = R.id.gtv_dialog_styled;

    private GtvDialogStyle() {}

    public static void apply(View root, boolean isTransparent) {
        if (root == null) {
            return;
        }

        stylePanel(root, isTransparent);

        // Coalesced layout styling + clean detach cleanup
        final Runnable stylePass = () -> {
            if (androidx.core.view.ViewCompat.isAttachedToWindow(root)) {
                styleTree(root);
            }
        };
        final ViewTreeObserver.OnGlobalLayoutListener layoutListener = () -> {
            root.removeCallbacks(stylePass);
            root.post(stylePass);
        };
        root.getViewTreeObserver().addOnGlobalLayoutListener(layoutListener);

        // Long texts scroll on the focused item
        final ViewTreeObserver.OnGlobalFocusChangeListener focusListener = (oldFocus, newFocus) -> {
            setFocusedLook(oldFocus, false);
            setFocusedLook(newFocus, true);
        };
        if (androidx.core.view.ViewCompat.isAttachedToWindow(root)) {
            root.getViewTreeObserver().addOnGlobalFocusChangeListener(focusListener);
        }
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                ViewTreeObserver vto = v.getViewTreeObserver();
                if (vto.isAlive()) {
                    vto.removeOnGlobalFocusChangeListener(focusListener);
                    vto.addOnGlobalFocusChangeListener(focusListener);
                    vto.removeOnGlobalLayoutListener(layoutListener);
                    vto.addOnGlobalLayoutListener(layoutListener);
                }
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                v.removeCallbacks(stylePass);
                ViewTreeObserver vto = v.getViewTreeObserver();
                if (vto.isAlive()) {
                    vto.removeOnGlobalFocusChangeListener(focusListener);
                    vto.removeOnGlobalLayoutListener(layoutListener);
                }
            }
        });
    }

    private static void stylePanel(View root, boolean isTransparent) {
        View panel = root.findViewById(R.id.settings_preference_fragment_container);
        if (panel == null) {
            return;
        }

        Context context = root.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        int accentDim = ModernCardStyle.getAccentDimColor(context);

        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(PANEL_RADIUS_DP * density);
        background.setColor(isTransparent ? PANEL_COLOR_TRANSPARENT : PANEL_COLOR);
        background.setStroke(Math.max(1, (int) (1.2f * density)), accentDim);
        panel.setBackground(background);

        if (panel.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) panel.getLayoutParams();
            int margin = (int) (PANEL_MARGIN_DP * density);
            params.setMargins(margin, margin, margin, margin);
            panel.setLayoutParams(params);
        }

        if (VERSION.SDK_INT >= 21) {
            float radius = PANEL_RADIUS_DP * density;
            panel.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                }
            });
            panel.setClipToOutline(true);
            panel.setElevation(20 * density);
        }
    }

    private static void styleTree(View view) {
        if (view.getId() == R.id.main_frame && view.getTag(STYLED_TAG) == null) {
            view.setTag(STYLED_TAG, true);
            view.setBackgroundColor(Color.TRANSPARENT);
            ViewGroup.LayoutParams lp = view.getLayoutParams();
            if (lp != null) {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                view.setLayoutParams(lp);
            }
        }

        if (view.getId() == R.id.decor_title_container && view.getTag(STYLED_TAG) == null) {
            view.setTag(STYLED_TAG, true);
            styleTitle(view);
        }

        if (view instanceof RecyclerView) {
            if (view.getTag(STYLED_TAG) != null) {
                return; // already attached OnChildAttachStateChangeListener: skip subtree traversal!
            }
            view.setTag(STYLED_TAG, true);
            RecyclerView list = (RecyclerView) view;
            list.setBackgroundColor(Color.TRANSPARENT);

            for (int i = 0; i < list.getChildCount(); i++) {
                styleItem(list.getChildAt(i));
            }
            list.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
                @Override
                public void onChildViewAttachedToWindow(View child) {
                    styleItem(child);
                }

                @Override
                public void onChildViewDetachedFromWindow(View child) {
                    // NOP
                }
            });
            return;
        }

        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                styleTree(group.getChildAt(i));
            }
        }
    }

    private static void styleTitle(View container) {
        Context context = container.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        container.setBackgroundColor(Color.TRANSPARENT);
        if (VERSION.SDK_INT >= 21) {
            container.setElevation(0);
        }

        // Thin accent-tinted separator under the title
        GradientDrawable line = new GradientDrawable();
        line.setColor(ModernCardStyle.getAccentDimColor(context));
        LayerDrawable separator = new LayerDrawable(new Drawable[] {new ColorDrawable(Color.TRANSPARENT), line});
        separator.setLayerInset(1, (int) (20 * density), 0, (int) (20 * density), 0);
        if (VERSION.SDK_INT >= 23) {
            separator.setLayerHeight(1, (int) density);
            separator.setLayerGravity(1, Gravity.BOTTOM);
            container.setBackground(separator);
        }

        TextView title = container.findViewById(R.id.decor_title);
        if (title != null) {
            title.setTextColor(ContextCompat.getColor(context, R.color.gtv_text_primary));
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        }
    }

    private static void styleItem(View item) {
        if (item == null || item.getTag(STYLED_TAG) != null) {
            return;
        }
        Context context = item.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        TextView title = item.findViewById(android.R.id.title);

        // Custom items (comments, chat) keep their own look and colors (never marked as styled)
        if (title == null) {
            return;
        }
        item.setTag(STYLED_TAG, true);

        int accent = ModernCardStyle.getAccentColor(context);

        // Category header (not focusable): small accent caption
        if (!item.isFocusable()) {
            title.setTextColor(accent);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            title.setAllCaps(false);
            return;
        }

        // Sleek dark-elevated pill with accent border on focus
        int insetH = (int) (ITEM_INSET_H_DP * density);
        int insetV = (int) (ITEM_INSET_V_DP * density);
        GradientDrawable pill = new GradientDrawable();
        pill.setCornerRadius(14 * density);
        pill.setColor(FOCUSED_PILL_BG);
        pill.setStroke(Math.max(2, (int) (1.6f * density)), accent);

        StateListDrawable background = new StateListDrawable();
        background.addState(new int[] {android.R.attr.state_focused}, new InsetDrawable(pill, insetH, insetV, insetH, insetV));
        background.addState(new int[] {}, new ColorDrawable(Color.TRANSPARENT));
        item.setBackground(background);
        int padding = (int) (ITEM_PADDING_H_DP * density);
        item.setPaddingRelative(padding, item.getPaddingTop(), padding, item.getPaddingBottom());

        ColorStateList primary = new ColorStateList(
                new int[][] {new int[] {android.R.attr.state_focused}, new int[] {}},
                new int[] {Color.WHITE, ContextCompat.getColor(context, R.color.gtv_text_primary)});
        ColorStateList secondary = new ColorStateList(
                new int[][] {new int[] {android.R.attr.state_focused}, new int[] {}},
                new int[] {accent, ContextCompat.getColor(context, R.color.gtv_text_secondary)});
        styleContent(item, primary, secondary);
        setFocusedLook(item, item.hasFocus());
    }

    private static void styleContent(View view, ColorStateList primary, ColorStateList secondary) {
        if (!(view instanceof ViewGroup)) {
            return;
        }
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof CompoundButton) {
                styleCompound((CompoundButton) child);
            } else if (child instanceof TextView) {
                TextView text = (TextView) child;
                boolean isTitle = child.getId() == android.R.id.title;
                text.setTextColor(isTitle ? primary : secondary);
                if (isTitle) {
                    text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                    text.setSingleLine(true);
                    text.setEllipsize(TextUtils.TruncateAt.END);
                }
            } else if (child instanceof ImageView && child.getId() == android.R.id.icon) {
                ImageViewCompat.setImageTintList((ImageView) child, secondary);
            }

            styleContent(child, primary, secondary);
        }
    }

    /**
     * Single choice: check mark. Multiple choice / switch: rounded switch.
     */
    private static void styleCompound(CompoundButton button) {
        Context context = button.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        int accent = ModernCardStyle.getAccentColor(context);
        StateListDrawable drawable = new StateListDrawable();

        // Fix duplicate switch bug: android.widget.Switch draws its own track + thumb in addition to CompoundButton's buttonDrawable
        if (button instanceof Switch) {
            Switch sw = (Switch) button;
            sw.setTrackDrawable(null);
            sw.setThumbDrawable(null);
            if (VERSION.SDK_INT >= 21) {
                sw.setShowText(false);
            }
        }

        if (button instanceof RadioButton) {
            Drawable check = ContextCompat.getDrawable(context, R.drawable.ic_gtv_check);
            int size = (int) (22 * density);
            if (check != null) {
                check = androidx.core.graphics.drawable.DrawableCompat.wrap(check.mutate());
                androidx.core.graphics.drawable.DrawableCompat.setTint(check, accent);
                drawable.addState(new int[] {android.R.attr.state_checked}, sized(check, size));
            }
            drawable.addState(new int[] {}, sized(new ColorDrawable(Color.TRANSPARENT), size));
        } else {
            drawable.addState(new int[] {android.R.attr.state_checked}, createSwitch(density, accent, true));
            drawable.addState(new int[] {}, createSwitch(density, 0xFF495060, false));
        }

        button.setButtonDrawable(drawable);
        if (VERSION.SDK_INT >= 21) {
            button.setButtonTintList(null);
        }
        button.setBackground(null);
    }

    private static Drawable sized(Drawable drawable, int size) {
        LayerDrawable layer = new LayerDrawable(new Drawable[] {drawable});
        if (VERSION.SDK_INT >= 23) {
            layer.setLayerSize(0, size, size);
        }
        return layer;
    }

    private static Drawable createSwitch(float density, int trackColor, boolean on) {
        int width = (int) (36 * density);
        int height = (int) (20 * density);
        int thumb = (int) (16 * density);
        int gap = (int) (2 * density);

        GradientDrawable track = new GradientDrawable();
        track.setCornerRadius(height / 2f);
        track.setColor(trackColor);
        track.setSize(width, height);

        GradientDrawable knob = new GradientDrawable();
        knob.setShape(GradientDrawable.OVAL);
        knob.setColor(on ? Color.WHITE : 0xFFD2D8E6);
        knob.setSize(thumb, thumb);

        LayerDrawable layer = new LayerDrawable(new Drawable[] {track, knob});
        if (VERSION.SDK_INT >= 23) {
            layer.setLayerSize(0, width, height);
            layer.setLayerSize(1, thumb, thumb);
            layer.setLayerGravity(1, (on ? Gravity.END : Gravity.START) | Gravity.CENTER_VERTICAL);
            layer.setLayerInset(1, gap, gap, gap, gap);
        }
        return layer;
    }

    /**
     * Bright white primary text and accent secondary text on the focused pill, long title scrolling.
     * NOTE: set on focus change (duplicateParentState doesn't work on views styled after being added)
     */
    private static void setFocusedLook(View item, boolean focused) {
        if (item == null || item.getTag(STYLED_TAG) == null) {
            return;
        }
        Context context = item.getContext();
        int accent = ModernCardStyle.getAccentColor(context);
        int primary = focused ? Color.WHITE : ContextCompat.getColor(context, R.color.gtv_text_primary);
        int secondary = focused ? accent : ContextCompat.getColor(context, R.color.gtv_text_secondary);
        applyColors(item, primary, secondary);

        TextView title = item.findViewById(android.R.id.title);
        if (title != null) {
            title.setEllipsize(focused ? TextUtils.TruncateAt.MARQUEE : TextUtils.TruncateAt.END);
            title.setMarqueeRepeatLimit(-1);
            title.setSelected(focused);
        }
    }

    private static void applyColors(View view, int primary, int secondary) {
        if (!(view instanceof ViewGroup)) {
            return;
        }
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof CompoundButton) {
                continue;
            }
            if (child instanceof TextView) {
                ((TextView) child).setTextColor(child.getId() == android.R.id.title ? primary : secondary);
            } else if (child instanceof ImageView && child.getId() == android.R.id.icon) {
                ImageViewCompat.setImageTintList((ImageView) child, ColorStateList.valueOf(secondary));
            }
            applyColors(child, primary, secondary);
        }
    }
}
