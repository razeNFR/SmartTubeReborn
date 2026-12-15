/*
 * Copyright (C) 2014 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */
package com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.playerglue.tooltips;

import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import androidx.leanback.R;
import androidx.leanback.widget.Action;
import androidx.leanback.widget.PlaybackControlsRow;
import androidx.leanback.widget.Presenter;
import androidx.leanback.widget.PresenterSelector;
import com.liskovsoft.smartyoutubetv2.tv.ui.playback.actions.PaddingAction;
import com.liskovsoft.smartyoutubetv2.tv.ui.playback.actions.GroupGapAction;
import com.liskovsoft.smartyoutubetv2.tv.ui.playback.actions.MoreAction;

/**
 * Displays primary and secondary controls for a {@link PlaybackControlsRow}.
 *
 * Binds to items of type {@link Action}.
 */
public class ControlButtonPresenterSelector extends PresenterSelector {
    private final ControlButtonPresenter mPrimaryPresenter =
            new ControlButtonPresenter(R.layout.lb_control_button_primary);
    private final ControlButtonPresenter mSecondaryPresenter =
            new ControlButtonPresenter(R.layout.lb_control_button_secondary);
    private final Presenter[] mPresenters = new Presenter[]{mPrimaryPresenter};

    public ControlButtonPresenterSelector(boolean tooltipsEnabled) {
        mPrimaryPresenter.tooltipsEnabled = mSecondaryPresenter.tooltipsEnabled = tooltipsEnabled;
    }

    /**
     * Returns the presenter for primary controls.
     */
    public Presenter getPrimaryPresenter() {
        return mPrimaryPresenter;
    }

    /**
     * Returns the presenter for secondary controls.
     */
    public Presenter getSecondaryPresenter() {
        return mSecondaryPresenter;
    }

    /**
     * Always returns the presenter for primary controls.
     */
    @Override
    public Presenter getPresenter(Object item) {
        return mPrimaryPresenter;
    }

    @Override
    public Presenter[] getPresenters() {
        return mPresenters;
    }

    static class ActionViewHolder extends Presenter.ViewHolder {
        ImageView mIcon;
        TextView mLabel;
        View mFocusableView;
        boolean mIsModern;
        boolean mIsPicture; // e.g. channel avatar: never tinted
        boolean mIsPlayPause;
        int mModernStyleKey = -1; // avoids rebuilding StateListDrawable on repeated binds

        public ActionViewHolder(View view) {
            super(view);
            mIcon = (ImageView) view.findViewById(R.id.icon);
            mLabel = (TextView) view.findViewById(R.id.label);
            mFocusableView = view.findViewById(R.id.button);
        }
    }

    private static final int MODERN_BUTTON_DP = 44;
    private static final int MODERN_PLAY_BUTTON_DP = 50;
    private static final int MODERN_ICON_DP = 22;
    private static final int MODERN_PLAY_ICON_DP = 26;
    private static final int MODERN_BUTTON_GAP_DP = 5;
    private static final int MODERN_GROUP_GAP_DP = 10;
    private static final int MODERN_FOCUSED_ICON_COLOR = 0xFF0E1016;

    public static class ControlButtonPresenter extends Presenter {
        private int mLayoutResourceId;
        private boolean tooltipsEnabled;

        ControlButtonPresenter(int layoutResourceId) {
            mLayoutResourceId = layoutResourceId;
        }

        @Override
        public ViewHolder onCreateViewHolder(ViewGroup parent) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(mLayoutResourceId, parent, false);
            ActionViewHolder vh = new ActionViewHolder(v);
            if (ModernCardStyle.isEnabled(parent.getContext())) {
                applyModernStyle(vh);
            }
            return vh;
        }

        /**
         * Cinema Apple TV / YouTube TV 2026 player buttons:
         * crisp translucent circles at rest, solid pure-white tactile circle with dark icon & soft scale on focus.
         */
        private static void applyModernStyle(ActionViewHolder vh) {
            float density = vh.view.getResources().getDisplayMetrics().density;
            int gap = (int) (MODERN_BUTTON_GAP_DP * density);
            vh.view.setPadding(gap, 0, gap, 0);
            vh.mIsModern = true;
            if (vh.mLabel != null) {
                vh.mLabel.setVisibility(View.GONE);
            }
            if (vh.mFocusableView.getLayoutParams() instanceof android.widget.FrameLayout.LayoutParams) {
                ((android.widget.FrameLayout.LayoutParams) vh.mFocusableView.getLayoutParams()).gravity = android.view.Gravity.CENTER;
            }
            if (vh.mIcon.getLayoutParams() instanceof android.widget.FrameLayout.LayoutParams) {
                ((android.widget.FrameLayout.LayoutParams) vh.mIcon.getLayoutParams()).gravity = android.view.Gravity.CENTER;
            }
            if (vh.mFocusableView instanceof ImageView) {
                ((ImageView) vh.mFocusableView).setScaleType(ImageView.ScaleType.FIT_XY);
            }
            final android.view.animation.DecelerateInterpolator interp = new android.view.animation.DecelerateInterpolator();
            // Lifecycle-bound global focus listener: added on attach, removed on detach (zero leaks!)
            final android.view.ViewTreeObserver.OnGlobalFocusChangeListener focusListener = (oldFocus, newFocus) -> {
                if (newFocus == vh.mFocusableView) {
                    if (!vh.mIsPicture) {
                        vh.mIcon.setColorFilter(MODERN_FOCUSED_ICON_COLOR, PorterDuff.Mode.SRC_IN);
                    }
                    vh.view.animate().scaleX(1.12f).scaleY(1.12f).setDuration(110).setInterpolator(interp).start();
                    if (android.os.Build.VERSION.SDK_INT >= 21) {
                        vh.view.setElevation(8f * density);
                    }
                } else if (oldFocus == vh.mFocusableView) {
                    if (!vh.mIsPicture) {
                        vh.mIcon.clearColorFilter();
                    }
                    vh.view.animate().scaleX(1.0f).scaleY(1.0f).setDuration(110).setInterpolator(interp).start();
                    if (android.os.Build.VERSION.SDK_INT >= 21) {
                        vh.view.setElevation(0f);
                    }
                }
            };
            vh.mFocusableView.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) {
                    android.view.ViewTreeObserver vto = v.getViewTreeObserver();
                    if (vto.isAlive()) {
                        vto.removeOnGlobalFocusChangeListener(focusListener);
                        vto.addOnGlobalFocusChangeListener(focusListener);
                    }
                }

                @Override
                public void onViewDetachedFromWindow(View v) {
                    android.view.ViewTreeObserver vto = v.getViewTreeObserver();
                    if (vto.isAlive()) {
                        vto.removeOnGlobalFocusChangeListener(focusListener);
                    }
                }
            });
        }

        private static void updateModernButtonBackground(ActionViewHolder vh, boolean isMore) {
            if (!(vh.mFocusableView instanceof ImageView)) {
                return;
            }
            int styleKey = (vh.mIsPlayPause ? 1 : 0) | (isMore ? 2 : 0) | (vh.mIsPicture ? 4 : 0);
            if (vh.mModernStyleKey != styleKey) {
                vh.mModernStyleKey = styleKey;
                float density = vh.view.getResources().getDisplayMetrics().density;

                GradientDrawable focused = new GradientDrawable();
                focused.setShape(GradientDrawable.OVAL);
                if (vh.mIsPicture) {
                    focused.setColor(0x28FFFFFF);
                    focused.setStroke(Math.max(2, Math.round(2.5f * density)), Color.WHITE);
                } else {
                    focused.setColor(Color.WHITE);
                }

                GradientDrawable unfocused = new GradientDrawable();
                unfocused.setShape(GradientDrawable.OVAL);
                if (vh.mIsPlayPause) {
                    unfocused.setColor(0x30FFFFFF);
                } else if (isMore) {
                    unfocused.setColor(0x22FFFFFF);
                } else {
                    unfocused.setColor(0x18FFFFFF);
                }

                StateListDrawable selector = new StateListDrawable();
                selector.addState(new int[] {android.R.attr.state_focused}, focused);
                selector.addState(new int[] {}, unfocused);
                ((ImageView) vh.mFocusableView).setImageDrawable(selector);
            }

            if (vh.mFocusableView.hasFocus()) {
                if (!vh.mIsPicture) {
                    vh.mIcon.setColorFilter(MODERN_FOCUSED_ICON_COLOR, PorterDuff.Mode.SRC_IN);
                }
                vh.view.setScaleX(1.12f);
                vh.view.setScaleY(1.12f);
            } else {
                if (!vh.mIsPicture) {
                    vh.mIcon.clearColorFilter();
                }
                vh.view.setScaleX(1.0f);
                vh.view.setScaleY(1.0f);
            }
        }

        private static void setModernSize(ActionViewHolder vh) {
            float density = vh.view.getResources().getDisplayMetrics().density;
            int button = (int) ((vh.mIsPlayPause ? MODERN_PLAY_BUTTON_DP : MODERN_BUTTON_DP) * density);
            int icon = (int) ((vh.mIsPlayPause ? MODERN_PLAY_ICON_DP : MODERN_ICON_DP) * density);
            setSize(vh.mFocusableView, button);
            setSize(vh.mIcon, vh.mIsPicture ? button - (int) (6 * density) : icon);
        }

        private static void setSize(View view, int size) {
            ViewGroup.LayoutParams params = view.getLayoutParams();
            if (params.width != size || params.height != size) {
                params.width = size;
                params.height = size;
                view.setLayoutParams(params);
            }
        }

        // Used inside: com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.playerglue.tweaks.ControlBarPresenter.ViewHolder.bindControlToAction()
        // Restore focus: com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.playerglue.tweaks.ControlBar.onRequestFocusInDescendants()
        @Override
        public void onBindViewHolder(ViewHolder viewHolder, Object item) {
            Action action = (Action) item;
            ActionViewHolder vh = (ActionViewHolder) viewHolder;

            vh.mIcon.setImageDrawable(action.getIcon());
            if (vh.mIsModern) {
                // Gap between two groups: invisible, expands with weight=1 to spread groups across full width
                boolean isGap = action instanceof GroupGapAction;
                vh.view.setVisibility(isGap ? View.INVISIBLE : View.VISIBLE);
                vh.mFocusableView.setFocusable(!isGap);
                if (isGap) {
                    float density = vh.view.getResources().getDisplayMetrics().density;
                    setSize(vh.mFocusableView, (int) (MODERN_GROUP_GAP_DP * density));
                    float gapWeight = 1.0f;
                    long actionId = action.getId();
                    if (actionId == com.liskovsoft.smartyoutubetv2.tv.R.id.gtv_action_gap_1) {
                        gapWeight = 0.85f;
                    } else if (actionId == com.liskovsoft.smartyoutubetv2.tv.R.id.gtv_action_gap_2) {
                        gapWeight = 0.55f;
                    } else if (actionId == com.liskovsoft.smartyoutubetv2.tv.R.id.gtv_action_gap_3) {
                        gapWeight = 1.40f;
                    }
                    android.widget.LinearLayout.LayoutParams gapLp = new android.widget.LinearLayout.LayoutParams(
                            0, 1, gapWeight);
                    gapLp.gravity = android.view.Gravity.CENTER_VERTICAL;
                    vh.view.setLayoutParams(gapLp);
                    return;
                } else {
                    android.widget.LinearLayout.LayoutParams btnLp =
                            vh.view.getLayoutParams() instanceof android.widget.LinearLayout.LayoutParams
                                    ? (android.widget.LinearLayout.LayoutParams) vh.view.getLayoutParams()
                                    : null;
                    if (btnLp == null || btnLp.width != ViewGroup.LayoutParams.WRAP_CONTENT
                            || btnLp.height != ViewGroup.LayoutParams.WRAP_CONTENT
                            || btnLp.weight != 0f
                            || btnLp.gravity != android.view.Gravity.CENTER_VERTICAL) {
                        btnLp = new android.widget.LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        btnLp.weight = 0f;
                        btnLp.gravity = android.view.Gravity.CENTER_VERTICAL;
                        vh.view.setLayoutParams(btnLp);
                    }
                }
                vh.mIsPicture = action instanceof PaddingAction && ((PaddingAction) action).getPadding() > 0;
                vh.mIsPlayPause = action instanceof PlaybackControlsRow.PlayPauseAction;
                if (vh.mIsPicture) {
                    vh.mIcon.clearColorFilter();
                }
                setModernSize(vh);
                updateModernButtonBackground(vh, action instanceof MoreAction);
                vh.mIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            }
            if (action instanceof PaddingAction) {
                int padding = ((PaddingAction) action).getPadding();
                if (padding > 0) {
                    vh.mIcon.setPadding(padding, padding, padding, padding);
                }
            }
            if (vh.mLabel != null && !vh.mIsModern) {
                if (action.getIcon() == null) {
                    vh.mLabel.setText(action.getLabel1());
                } else {
                    vh.mLabel.setText(null);
                }
            }
            CharSequence contentDescription = TextUtils.isEmpty(action.getLabel2())
                    ? action.getLabel1() : action.getLabel2();
            if (!TextUtils.equals(vh.mFocusableView.getContentDescription(), contentDescription)) {
                vh.mFocusableView.setContentDescription(contentDescription);
                vh.mFocusableView.sendAccessibilityEvent(
                        AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED);

                // Modern player renders the focused action label cleanly above the seek bar instead of a floating system tooltip
                if (tooltipsEnabled && !vh.mIsModern) {
                    TooltipCompatHandler.setTooltipText(vh.mFocusableView, action.getLabel1());
                }
            }
        }

        @Override
        public void onUnbindViewHolder(ViewHolder viewHolder) {
            ActionViewHolder vh = (ActionViewHolder) viewHolder;
            vh.mIcon.setImageDrawable(null);
            if (vh.mLabel != null) {
                vh.mLabel.setText(null);
            }
            vh.mFocusableView.setContentDescription(null);
        }

        @Override
        public void setOnClickListener(ViewHolder viewHolder,
                                       View.OnClickListener listener) {
            ((ActionViewHolder) viewHolder).mFocusableView.setOnClickListener(listener);
        }

        public void setOnLongClickListener(ViewHolder viewHolder,
                                       View.OnLongClickListener listener) {
            ((ActionViewHolder) viewHolder).mFocusableView.setOnLongClickListener(listener);
        }
    }
}
