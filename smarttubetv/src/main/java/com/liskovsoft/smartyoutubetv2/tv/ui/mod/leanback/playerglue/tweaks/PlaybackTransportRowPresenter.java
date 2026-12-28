/*
 * Copyright (C) 2017 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.playerglue.tweaks;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Build;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import androidx.core.content.ContextCompat;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernPlayerStyle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.ColorInt;
import androidx.leanback.R;
import androidx.leanback.widget.AbstractDetailsDescriptionPresenter;
import androidx.leanback.widget.Action;
import androidx.leanback.widget.ObjectAdapter;
import androidx.leanback.widget.OnActionClickedListener;
import androidx.leanback.widget.PlaybackControlsRow;
import androidx.leanback.widget.PlaybackRowPresenter;
import androidx.leanback.widget.PlaybackSeekDataProvider;
import androidx.leanback.widget.PlaybackSeekUi;
import androidx.leanback.widget.Presenter;
import androidx.leanback.widget.RowPresenter;

import com.liskovsoft.sharedutils.helpers.DateHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.SeekBarSegment;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerTweaksData;
import com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.misc.SeekBar;
import com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.playerglue.tooltips.ControlButtonPresenterSelector;
import com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.playerglue.tweaks.ControlBarPresenter.OnControlClickedListener;
import com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.playerglue.tweaks.ControlBarPresenter.OnControlLongClickedListener;
import com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.playerglue.tweaks.ControlBarPresenter.OnControlSelectedListener;
import com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.playerglue.seekpreview.ThumbsBar;
import com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.widget.OnActionLongClickedListener;

import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.List;

/**
 * A PlaybackTransportRowPresenter renders a {@link PlaybackControlsRow} to display a
 * series of playback control buttons. Typically this row will be the first row in a fragment
 * such as the {@link androidx.leanback.app.PlaybackSupportFragment}.
 *
 * <p>The detailed description is rendered using a {@link Presenter} passed in
 * {@link #setDescriptionPresenter(Presenter)}.  This can be an instance of
 * {@link AbstractDetailsDescriptionPresenter}.  The application can access the
 * detailed description ViewHolder from {@link ViewHolder#getDescriptionViewHolder()}.
 * </p>
 */
public class PlaybackTransportRowPresenter extends PlaybackRowPresenter {
    static class BoundData extends PlaybackControlsPresenter.BoundData {
        ViewHolder mRowViewHolder;
    }

    public interface TopEdgeFocusListener {
        void onTopEdgeFocused();
    }

    /**
     * A ViewHolder for the PlaybackControlsRow supporting seek UI.
     */
    public class ViewHolder extends PlaybackRowPresenter.ViewHolder implements PlaybackSeekUi {
        private static final long SPEED_INCREASE_PERIOD_MS = 1000;
        private static final double SPEED_INCREASE_FACTOR = 1.5;
        private static final long TAP_SEEK_DEBOUNCE_MS = 180L;
        private static final int CONTROLS_MODE_FULL = 0;
        private static final int CONTROLS_MODE_COMPACT = 1;
        private final android.os.Handler mTapSeekHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        private boolean mIsLongPressSeek;
        private final Runnable mPendingStopSeekRunnable = () -> stopSeek(false);

        void cancelPendingStopSeek() {
            mTapSeekHandler.removeCallbacks(mPendingStopSeekRunnable);
        }
        final Presenter.ViewHolder mDescriptionViewHolder;
        final ImageView mImageView;
        final ViewGroup mDescriptionDock;
        final ViewGroup mControlsDock;
        final ViewGroup mSecondaryControlsDock;
        final TextView mTotalTime;
        final TextView mCurrentTime;
        final TextView mEndingTime;
        final TextView mQualityInfo;
        final TextView mDateTime;
        final ViewGroup mAdditionalInfo;
        final ViewGroup mTimeInfo;
        final ViewGroup mTopEdge;
        final SeekBar mProgressBar;
        final ThumbsBar mThumbsBar;
        final TextView mThumbsBarTitle;
        final ViewGroup mThumbsBarWrapper;
        final String mRemainingTimeFormat;
        final String mEndingTimeFormat;
        long mTotalTimeInMs = Long.MIN_VALUE;
        long mCurrentTimeInMs = Long.MIN_VALUE;
        long mRemainingTimeInMs = Long.MIN_VALUE;
        long mSecondaryProgressInMs;
        final StringBuilder mTempBuilder = new StringBuilder();
        ControlBarPresenter.ViewHolder mControlsVh;
        ControlBarPresenter.ViewHolder mSecondaryControlsVh;
        BoundData mControlsBoundData = new BoundData();
        BoundData mSecondaryBoundData = new BoundData();
        Presenter.ViewHolder mSelectedViewHolder;
        Object mSelectedItem;
        PlaybackControlsRow.PlayPauseAction mPlayPauseAction;
        int mThumbHeroIndex = -1;

        Client mSeekClient;
        boolean mInSeek;
        boolean mIsPlaying = true;
        PlaybackSeekDataProvider mSeekDataProvider;
        long[] mPositions;
        int mPositionsLength;
        long mSeekIncrementMs = -1;
        long mSeekStartTimeMs;
        long mSeekOriginTimeMs;
        final PlayerData mPlayerData;

        // MOD: update quality info
        private WeakReference<TopEdgeFocusListener> mTopEdgeFocusListener = null;

        final PlaybackControlsRow.OnPlaybackProgressCallback mListener =
                new PlaybackControlsRow.OnPlaybackProgressCallback() {
            @Override
            public void onCurrentPositionChanged(PlaybackControlsRow row, long ms) {
                setCurrentPosition(ms);
                setEndingTime(ms);
                updateTotalTime();
            }

            @Override
            public void onDurationChanged(PlaybackControlsRow row, long ms) {
                setTotalTime(ms);
            }

            @Override
            public void onBufferedPositionChanged(PlaybackControlsRow row, long ms) {
                setBufferedPosition(ms);
            }
        };

        void updateProgressInSeek(boolean forward) {
            long newPos;
            long pos = mCurrentTimeInMs;
            if (mPositionsLength > 0) {
                int index = Arrays.binarySearch(mPositions, 0, mPositionsLength, pos);
                int thumbHeroIndex;
                if (forward) {
                    if (index >= 0) {
                        // found it, seek to neighbour key position at higher side
                        if (index < mPositionsLength - 1) {
                            newPos = mPositions[index + 1];
                            thumbHeroIndex = index + 1;
                        } else {
                            newPos = mTotalTimeInMs;
                            thumbHeroIndex = index;
                        }
                    } else {
                        // not found, seek to neighbour key position at higher side.
                        int insertIndex = -1 - index;
                        if (insertIndex <= mPositionsLength - 1) {
                            newPos = mPositions[insertIndex];
                            thumbHeroIndex = insertIndex;
                        } else {
                            newPos = mTotalTimeInMs;
                            thumbHeroIndex = insertIndex > 0 ? insertIndex - 1 : 0;
                        }
                    }
                } else {
                    if (index >= 0) {
                        // found it, seek to neighbour key position at lower side.
                        if (index > 0) {
                            newPos = mPositions[index - 1];
                            thumbHeroIndex = index - 1;
                        } else {
                            newPos = 0;
                            thumbHeroIndex = 0;
                        }
                    } else {
                        // not found, seek to neighbour key position at lower side.
                        int insertIndex = -1 - index;

                        // MOD: Fix no seek backwards bug: keyframe is close to current position
                        if (insertIndex > 0) {
                            newPos = mPositions[insertIndex - 1];
                            if (Math.abs(mCurrentTimeInMs - newPos) < 3_000) {
                                insertIndex--;
                            }
                        }

                        if (insertIndex > 0) {
                            newPos = mPositions[insertIndex - 1];
                            thumbHeroIndex = insertIndex - 1;
                        } else {
                            newPos = 0;
                            thumbHeroIndex = 0;
                        }
                    }
                }
                updateThumbsInSeek(thumbHeroIndex, forward);
            } else {
                long interval = calculateSeekIncrement();
                newPos = pos + (forward ? interval : -interval);
                if (newPos > mTotalTimeInMs) {
                    newPos = mTotalTimeInMs;
                } else if (newPos < 0) {
                    newPos = 0;
                }
            }
            double ratio = (double) newPos / mTotalTimeInMs;     // Range: [0, 1]
            mProgressBar.setProgress((int) (ratio * Integer.MAX_VALUE)); // Could safely cast to int
            mSeekClient.onSeekPositionChanged(newPos);
        }

        /**
         * MOD: implement fast seeking for videos with storyboard (indexed thumbnails)
         */
        void updateProgressInSeekMod(boolean forward) {
            long newPos;
            long pos = mCurrentTimeInMs;

            // Use common seeking calculations for all cases
            long interval = calculateSeekIncrement();
            newPos = pos + (forward ? interval : -interval);
            if (newPos > mTotalTimeInMs) {
                newPos = mTotalTimeInMs;
            } else if (newPos < 0) {
                newPos = 0;
            }

            if (mPositionsLength > 0) {
                int thumbHeroIndex;
                int newPosIndex = Arrays.binarySearch(mPositions, 0, mPositionsLength, newPos);

                if (forward) {
                    if (newPosIndex >= 0) {
                        // found it, seek to neighbour key position at higher side
                        thumbHeroIndex = newPosIndex;
                    } else {
                        // not found, seek to neighbour key position at higher side.
                        int insertIndex = -newPosIndex;
                        if (insertIndex <= mPositionsLength - 1) {
                            thumbHeroIndex = insertIndex;
                        } else {
                            thumbHeroIndex = insertIndex > 0 ? insertIndex - 1 : 0;
                        }
                    }
                } else {
                    if (newPosIndex >= 0) {
                        // found it, seek to neighbour key position at lower side.
                        if (newPosIndex > 0) {
                            thumbHeroIndex = newPosIndex;
                        } else {
                            thumbHeroIndex = 0;
                        }
                    } else {
                        // not found, seek to neighbour key position at lower side.
                        int insertIndex = -newPosIndex;
                        if (insertIndex > 0) {
                            thumbHeroIndex = insertIndex - 1;
                        } else {
                            thumbHeroIndex = 0;
                        }
                    }
                }
                updateThumbsInSeek(forward ? thumbHeroIndex - 1 : thumbHeroIndex, forward);
            }

            double ratio = (double) newPos / mTotalTimeInMs;     // Range: [0, 1]
            mProgressBar.setProgress((int) (ratio * Integer.MAX_VALUE)); // Could safely cast to int
            mSeekClient.onSeekPositionChanged(newPos);
        }

        void resetSeekIncrement() {
            mSeekIncrementMs = -1;
        }

        /**
         * Implement non-linear seek speed<br/>
         * By increasing seek speed by 1.5 every 1 second.
         */
        long calculateSeekIncrement() {
            if (mSeekIncrementMs == -1) {
                mSeekStartTimeMs = System.currentTimeMillis();
                mSeekIncrementMs = mPlayerData.getSeekIncrementMs();
            } else {
                // increase seek speed by 1.5 every 1 second
                long timePassed = System.currentTimeMillis() - mSeekStartTimeMs;
                long timeFactor = timePassed / SPEED_INCREASE_PERIOD_MS;
                if (timeFactor == 1) {
                    mSeekStartTimeMs = System.currentTimeMillis();
                    mSeekIncrementMs *= SPEED_INCREASE_FACTOR;
                }
            }

            return mSeekIncrementMs;
        }

        void updateThumbsInSeek(int thumbHeroIndex, boolean forward) {
            if (mThumbHeroIndex == thumbHeroIndex) {
                return;
            }

            final int totalNum = mThumbsBar.getChildCount();
            if (totalNum < 0 || (totalNum & 1) == 0) {
                throw new RuntimeException();
            }
            final int heroChildIndex = totalNum / 2;
            final int start = Math.max(thumbHeroIndex - (totalNum / 2), 0);
            final int end = Math.min(thumbHeroIndex + (totalNum / 2), mPositionsLength - 1);
            final int newRequestStart;
            final int newRequestEnd;

            if (mThumbHeroIndex < 0) {
                // first time
                newRequestStart = start;
                newRequestEnd = end;
            } else {
                forward = thumbHeroIndex > mThumbHeroIndex;
                final int oldStart = Math.max(mThumbHeroIndex - (totalNum / 2), 0);
                final int oldEnd = Math.min(mThumbHeroIndex + (totalNum / 2),
                        mPositionsLength - 1);
                if (forward) {
                    newRequestStart = Math.max(oldEnd + 1, start);
                    newRequestEnd = end;
                    // overlapping area directly assign bitmap from previous result
                    for (int i = start; i <= newRequestStart - 1; i++) {
                        mThumbsBar.setThumbBitmap(heroChildIndex + (i - thumbHeroIndex),
                                mThumbsBar.getThumbBitmap(heroChildIndex + (i - mThumbHeroIndex)));
                    }
                } else {
                    newRequestEnd = Math.min(oldStart - 1, end);
                    newRequestStart = start;
                    // overlapping area directly assign bitmap from previous result in backward
                    for (int i = end; i >= newRequestEnd + 1; i--) {
                        mThumbsBar.setThumbBitmap(heroChildIndex + (i - thumbHeroIndex),
                                mThumbsBar.getThumbBitmap(heroChildIndex + (i - mThumbHeroIndex)));
                    }
                }
            }
            // processing new requests with mThumbHeroIndex updated
            mThumbHeroIndex = thumbHeroIndex;
            if (forward) {
                for (int i = newRequestStart; i <= newRequestEnd; i++) {
                    mSeekDataProvider.getThumbnail(i, mThumbResult);
                }
            } else {
                for (int i = newRequestEnd; i >= newRequestStart; i--) {
                    mSeekDataProvider.getThumbnail(i, mThumbResult);
                }
            }
            // set thumb bitmaps outside (start , end) to null
            for (int childIndex = 0; childIndex < heroChildIndex - mThumbHeroIndex + start;
                    childIndex++) {
                mThumbsBar.setThumbBitmap(childIndex, null);
            }
            for (int childIndex = heroChildIndex + end - mThumbHeroIndex + 1;
                    childIndex < totalNum; childIndex++) {
                mThumbsBar.setThumbBitmap(childIndex, null);
            }
        }

        PlaybackSeekDataProvider.ResultCallback mThumbResult =
                new PlaybackSeekDataProvider.ResultCallback() {
                    @Override
                    public void onThumbnailLoaded(Bitmap bitmap, int index) {
                        int childIndex = mThumbsBar.getChildCount() == 1 ? // single frame carousel check
                                0 : index - (mThumbHeroIndex - mThumbsBar.getChildCount() / 2);
                        if (childIndex < 0 || childIndex >= mThumbsBar.getChildCount()) {
                            return;
                        }
                        mThumbsBar.setThumbBitmap(childIndex, bitmap);
                        if (mIsModern && mInSeek) {
                            styleModernSeekThumbs(view.getContext().getResources().getDisplayMetrics().density);
                            updateModernSeekPillAnchor(view.getContext().getResources().getDisplayMetrics().density);
                            mThumbsBarWrapper.post(ViewHolder.this::updateModernSeekPosition);
                        }
                    }
        };

        boolean onForward() {
            return onForward(true);
        }

        boolean onBackward() {
            return onForward(false);
        }

        boolean onForward(boolean forward) {
            if (!startSeek()) {
                return false;
            }

            switch (mIsModern && mPlayerData.getSeekPreviewMode() != PlayerData.SEEK_PREVIEW_NONE ? PlayerData.SEEK_PREVIEW_SINGLE : mPlayerData.getSeekPreviewMode()) {
                case PlayerData.SEEK_PREVIEW_CAROUSEL_SLOW:
                    // Calculate thumbs size based on width
                    mThumbsBar.setNumberOfThumbs(-1);
                    updateProgressInSeek(forward);
                    break;
                case PlayerData.SEEK_PREVIEW_CAROUSEL_FAST:
                    // Calculate thumbs size based on width
                    mThumbsBar.setNumberOfThumbs(-1);
                    updateProgressInSeekMod(forward);
                    break;
                default:
                    mThumbsBar.setNumberOfThumbs(1);
                    updateProgressInSeekMod(forward);
                    break;
            }

            mThumbsBar.setThumbsRotation(mPlayerData.getRotationAngle());
            if (mIsModern) {
                updateModernSeekPreview();
            }

            return true;
        }

        /**
         * Constructor of ViewHolder of PlaybackTransportRowPresenter
         * @param rootView Root view of the ViewHolder.
         * @param descriptionPresenter The presenter that will be used to create description
         *                             ViewHolder. The description view will be added into tree.
         */
        public ViewHolder(View rootView, Presenter descriptionPresenter) {
            super(rootView);
            mPlayerData = PlayerData.instance(rootView.getContext());
            // MOD: switch between navigation modes
            PlayerTweaksData tweaksData = PlayerTweaksData.instance(rootView.getContext());
            PlaybackTransportRowPresenter.this.mPlaybackControlsPresenter.setSharedFocusEnabled(tweaksData.isSyncRowButtonIndexEnabled());
            PlaybackTransportRowPresenter.this.mSecondaryControlsPresenter.setSharedFocusEnabled(tweaksData.isSyncRowButtonIndexEnabled());
            mImageView = (ImageView) rootView.findViewById(R.id.image);
            mDescriptionDock = (ViewGroup) rootView.findViewById(R.id.description_dock);
            mCurrentTime = (TextView) rootView.findViewById(R.id.current_time);
            mTotalTime = (TextView) rootView.findViewById(R.id.total_time);
            mQualityInfo = (TextView) rootView.findViewById(com.liskovsoft.smartyoutubetv2.tv.R.id.quality_info);
            mDateTime = (TextView) rootView.findViewById(com.liskovsoft.smartyoutubetv2.tv.R.id.date_time);
            mEndingTime = (TextView) rootView.findViewById(com.liskovsoft.smartyoutubetv2.tv.R.id.ending_time);
            mEndingTimeFormat = rootView.getContext().getString(com.liskovsoft.smartyoutubetv2.tv.R.string.player_ending_time);
            mRemainingTimeFormat = rootView.getContext().getString(com.liskovsoft.smartyoutubetv2.tv.R.string.player_remaining_time);
            mAdditionalInfo = (ViewGroup) rootView.findViewById(com.liskovsoft.smartyoutubetv2.tv.R.id.additional_info);
            mTimeInfo = (ViewGroup) rootView.findViewById(com.liskovsoft.smartyoutubetv2.tv.R.id.time_info);
            mTopEdge = (ViewGroup) rootView.findViewById(com.liskovsoft.smartyoutubetv2.tv.R.id.top_edge);
            mTopEdge.setOnFocusChangeListener((v, hasFocus) -> {
                if (hasFocus) {
                    mTopEdge.clearFocus();

                    if (mTopEdgeFocusListener != null && mTopEdgeFocusListener.get() != null) {
                        mTopEdgeFocusListener.get().onTopEdgeFocused();
                    }
                }
            });
            mProgressBar = (SeekBar) rootView.findViewById(R.id.playback_progress);
            mProgressBar.setOnFocusChangeListener((v, hasFocus) -> {
                if (mIsModern && hasFocus) {
                    setFocusedActionLabel(null);
                }
            });
            mProgressBar.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    onProgressBarClicked(ViewHolder.this);
                }
            });
            mProgressBar.setOnKeyListener(new View.OnKeyListener() {

                @Override
                public boolean onKey(View view, int keyCode, KeyEvent keyEvent) {
                    // when in seek only allow this keys
                    switch (keyCode) {
                        case KeyEvent.KEYCODE_DPAD_UP:
                        case KeyEvent.KEYCODE_DPAD_DOWN:
                            if (!mInSeek) {
                                setControlsMode(CONTROLS_MODE_FULL);
                            }

                            // eat DPAD UP/DOWN in seek mode
                            return mInSeek;
                        case KeyEvent.KEYCODE_DPAD_LEFT:
                        case KeyEvent.KEYCODE_MINUS:
                        case KeyEvent.KEYCODE_MEDIA_REWIND:
                            if (keyEvent.getAction() == KeyEvent.ACTION_DOWN) {
                                cancelPendingStopSeek();
                                if (keyEvent.getRepeatCount() > 0) {
                                    mIsLongPressSeek = true;
                                }
                                setControlsMode(CONTROLS_MODE_COMPACT);
                                onBackward();
                            } else {
                                // MOD: resume immediately after seeking

                                if ((mPlayerData.isSeekConfirmPauseEnabled() || mPlayerData.isSeekConfirmPlayEnabled()) && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                                    return true;
                                }

                                if (mIsLongPressSeek) {
                                    stopSeek(false);
                                } else {
                                    cancelPendingStopSeek();
                                    mTapSeekHandler.postDelayed(mPendingStopSeekRunnable, TAP_SEEK_DEBOUNCE_MS);
                                }
                            }
                            return true;
                        case KeyEvent.KEYCODE_DPAD_RIGHT:
                        case KeyEvent.KEYCODE_PLUS:
                        case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                            if (keyEvent.getAction() == KeyEvent.ACTION_DOWN) {
                                cancelPendingStopSeek();
                                if (keyEvent.getRepeatCount() > 0) {
                                    mIsLongPressSeek = true;
                                }
                                setControlsMode(CONTROLS_MODE_COMPACT);
                                onForward();
                            } else {
                                // MOD: resume immediately after seeking

                                if ((mPlayerData.isSeekConfirmPauseEnabled() || mPlayerData.isSeekConfirmPlayEnabled()) && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                                    return true;
                                }

                                if (mIsLongPressSeek) {
                                    stopSeek(false);
                                } else {
                                    cancelPendingStopSeek();
                                    mTapSeekHandler.postDelayed(mPendingStopSeekRunnable, TAP_SEEK_DEBOUNCE_MS);
                                }
                            }
                            return true;
                        //case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: // MOD: act as OK? (handled somewhere else, inside player glue)
                        case KeyEvent.KEYCODE_DPAD_CENTER:
                        case KeyEvent.KEYCODE_ENTER:
                            if (!mInSeek) {
                                return false; // use pause toggle handler
                            }
                            if (keyEvent.getAction() == KeyEvent.ACTION_DOWN) {
                                cancelPendingStopSeek();
                                stopSeek(false);
                            }
                            // Fix: is video is paused previously then you should click OK twice to play
                            return mIsPlaying; // use pause toggle handler only if playback is paused
                        case KeyEvent.KEYCODE_BACK:
                        case KeyEvent.KEYCODE_ESCAPE:
                            if (!mInSeek) {
                                return false;
                            }
                            if (keyEvent.getAction() == KeyEvent.ACTION_UP) {
                                // SeekBar does not support cancel in accessibility mode, so always
                                // "confirm" if accessibility is on.
                                cancelPendingStopSeek();
                                stopSeek(Build.VERSION.SDK_INT >= 21
                                        ? !mProgressBar.isAccessibilityFocused() : true);
                            }
                            return true;
                    }
                    return false;
                }
            });
            mProgressBar.setAccessibilitySeekListener(new SeekBar.AccessibilitySeekListener() {
                @Override
                public boolean onAccessibilitySeekForward() {
                    return onForward();
                }

                @Override
                public boolean onAccessibilitySeekBackward() {
                    return onBackward();
                }

                @Override
                public boolean onAccessibilitySeekProgress(int progress) {
                    mSeekClient.onSeekPositionChanged((long)((double) (progress) / Integer.MAX_VALUE * mTotalTimeInMs));
                    mSeekClient.onSeekFinished(false);
                    return true;
                }
            });
            mProgressBar.setMax(Integer.MAX_VALUE); //current progress will be a fraction of this
            mControlsDock = (ViewGroup) rootView.findViewById(R.id.controls_dock);
            mSecondaryControlsDock =
                    (ViewGroup) rootView.findViewById(R.id.secondary_controls_dock);
            mDescriptionViewHolder = descriptionPresenter == null ? null :
                    descriptionPresenter.onCreateViewHolder(mDescriptionDock);
            if (mDescriptionViewHolder != null) {
                mDescriptionDock.addView(mDescriptionViewHolder.view);
            }
            mThumbsBar = (ThumbsBar) rootView.findViewById(R.id.thumbs_row);
            mThumbsBarTitle = (TextView) rootView.findViewById(com.liskovsoft.smartyoutubetv2.tv.R.id.thumbs_row_title);
            mThumbsBarWrapper = (ViewGroup) rootView.findViewById(com.liskovsoft.smartyoutubetv2.tv.R.id.thumbs_row_wrapper);

            mIsModern = ModernCardStyle.isEnabled(rootView.getContext());
            if (mIsModern) {
                applyModernLayout();
            }
        }

        // region Cinema Modern HUD: borderless bar header (action label + time), sleek seekbar, open circular controls

        boolean mIsModern;
        boolean mAudioStageMode;
        View mModernControlsRow;
        RelativeLayout mModernBarHeader;
        TextView mFocusedActionLabel;

        private void applyModernLayout() {
            Context context = view.getContext();
            float density = context.getResources().getDisplayMetrics().density;
            ViewGroup transportRow = (ViewGroup) mProgressBar.getParent();
            View controlsRow = (View) mControlsDock.getParent();
            View secondaryRow = (View) mSecondaryControlsDock.getParent();

            // Clean generous spacing between video header and progress bar
            View controlsCard = (View) mDescriptionDock.getParent();
            if (controlsCard != null && controlsCard.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ((ViewGroup.MarginLayoutParams) controlsCard.getLayoutParams()).bottomMargin = (int) (10 * density);
            }
            // Position seek preview snugly right above the seekbar (Apple TV / Cinema spacing)
            if (mThumbsBarWrapper != null) {
                mThumbsBarWrapper.setClipChildren(false);
                mThumbsBarWrapper.setClipToPadding(false);
                if (mThumbsBarWrapper.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                    ((ViewGroup.MarginLayoutParams) mThumbsBarWrapper.getLayoutParams()).bottomMargin = (int) (4 * density);
                }
                if (mThumbsBarWrapper.getParent() instanceof ViewGroup) {
                    ViewGroup thumbsParent = (ViewGroup) mThumbsBarWrapper.getParent();
                    thumbsParent.setClipChildren(false);
                    thumbsParent.setClipToPadding(false);
                }
            }
            if (mThumbsBar != null) {
                mThumbsBar.setClipChildren(false);
                mThumbsBar.setClipToPadding(false);
            }
            // Tall enough for 7dp active bar + glowing white playhead dot without clipping
            if (mProgressBar.getLayoutParams() != null) {
                mProgressBar.getLayoutParams().height = (int) (20 * density);
            }

            transportRow.removeView(controlsRow);
            int progressIndex = transportRow.indexOfChild(mProgressBar);

            // Fixed-height sleek header bar sitting right above the seek bar:
            // Left = active focused action label, Right = crisp borderless elapsed / total time
            mModernBarHeader = new RelativeLayout(context);
            mModernBarHeader.setMinimumHeight((int) (22 * density));
            LinearLayout.LayoutParams headerParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            headerParams.bottomMargin = (int) (4 * density);
            transportRow.addView(mModernBarHeader, progressIndex, headerParams);
            progressIndex = transportRow.indexOfChild(mProgressBar);

            LinearLayout.LayoutParams controlsParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            controlsParams.topMargin = (int) (10 * density);
            transportRow.addView(controlsRow, progressIndex + 1, controlsParams);
            if (controlsRow.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ((ViewGroup.MarginLayoutParams) controlsRow.getLayoutParams()).leftMargin = 0;
            }
            mModernControlsRow = controlsRow;

            // Open, borderless controls row floating directly over the smooth bottom cinema scrim
            RelativeLayout.LayoutParams dockParams = new RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dockParams.addRule(RelativeLayout.CENTER_VERTICAL);
            mControlsDock.setLayoutParams(dockParams);
            mControlsDock.setBackground(null);
            int dockPadV = (int) (4 * density);
            mControlsDock.setPadding(0, dockPadV, 0, dockPadV);
            mControlsDock.setClipChildren(false);
            mControlsDock.setClipToPadding(false);

            View timeWrapper = (View) mCurrentTime.getParent();
            TextView sepView = (TextView) ((ViewGroup) timeWrapper).findViewById(R.id.separate_time);
            if (controlsRow instanceof RelativeLayout) {
                ((ViewGroup) controlsRow).setClipChildren(false);
                ((ViewGroup) controlsRow).setClipToPadding(false);

                if (sepView != null) {
                    RelativeLayout.LayoutParams curLp = new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    mCurrentTime.setLayoutParams(curLp);

                    RelativeLayout.LayoutParams sepLp = new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    sepLp.addRule(RelativeLayout.END_OF, R.id.current_time);
                    sepLp.setMarginStart((int) (5 * density));
                    sepView.setLayoutParams(sepLp);

                    RelativeLayout.LayoutParams totLp = new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    totLp.addRule(RelativeLayout.END_OF, R.id.separate_time);
                    totLp.setMarginStart((int) (5 * density));
                    mTotalTime.setLayoutParams(totLp);
                }

                // Clean borderless time aligned on the right above the seek bar
                RelativeLayout.LayoutParams timeParams = new RelativeLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                timeParams.addRule(RelativeLayout.ALIGN_PARENT_END);
                timeParams.addRule(RelativeLayout.CENTER_VERTICAL);
                moveTo(timeWrapper, mModernBarHeader, timeParams);
                timeWrapper.setBackground(null);
                timeWrapper.setPadding(0, 0, 0, 0);

                // Subtle focused-action label on the left above the seek bar
                mFocusedActionLabel = new TextView(context);
                mFocusedActionLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                mFocusedActionLabel.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
                mFocusedActionLabel.setTextColor(0xE0FFFFFF);
                mFocusedActionLabel.setShadowLayer(8, 0, 1, 0xCC000000);
                mFocusedActionLabel.setMaxLines(1);
                mFocusedActionLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
                RelativeLayout.LayoutParams labelLp = new RelativeLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                labelLp.addRule(RelativeLayout.ALIGN_PARENT_START);
                labelLp.addRule(RelativeLayout.CENTER_VERTICAL);
                labelLp.addRule(RelativeLayout.START_OF, timeWrapper.getId());
                labelLp.setMarginEnd((int) (16 * density));
                mModernBarHeader.addView(mFocusedActionLabel, labelLp);
            }

            if (mCurrentTime != null) {
                mCurrentTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                mCurrentTime.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
                mCurrentTime.setTextColor(Color.WHITE);
                mCurrentTime.setShadowLayer(8, 0, 1, 0xCC000000);
            }
            if (sepView != null) {
                sepView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                sepView.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL));
                sepView.setTextColor(0x66FFFFFF);
                sepView.setShadowLayer(6, 0, 1, 0xCC000000);
            }
            if (mTotalTime != null) {
                mTotalTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                mTotalTime.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
                mTotalTime.setTextColor(0xA6FFFFFF);
                mTotalTime.setShadowLayer(8, 0, 1, 0xCC000000);
            }

            mAdditionalInfo.setVisibility(View.GONE);
            secondaryRow.setVisibility(View.GONE);
        }

        void setFocusedActionLabel(CharSequence label) {
            if (!mIsModern || mFocusedActionLabel == null) {
                return;
            }
            CharSequence target = label != null ? label : "";
            if (android.text.TextUtils.equals(mFocusedActionLabel.getText(), target)) {
                return;
            }
            mFocusedActionLabel.setText(target);
            if (target.length() > 0) {
                mFocusedActionLabel.animate().cancel();
                mFocusedActionLabel.setAlpha(0.55f);
                mFocusedActionLabel.animate().alpha(1f).setDuration(90).start();
            }
        }

        void setAudioStageMode(boolean active) {
            if (mAudioStageMode == active) {
                return;
            }
            mAudioStageMode = active;
            if (mIsModern) {
                updateModernDescriptionVisibility(!mInSeek);
            }
        }

        private void updateModernDescriptionVisibility(boolean fullMode) {
            boolean showDesc = fullMode && !mAudioStageMode;
            int vis = showDesc ? View.VISIBLE : View.GONE;
            if (mDescriptionDock != null && mDescriptionDock.getVisibility() != vis) {
                mDescriptionDock.setVisibility(vis);
            }
            if (mDescriptionViewHolder != null && mDescriptionViewHolder.view.getVisibility() != vis) {
                mDescriptionViewHolder.view.setVisibility(vis);
            }
        }

        TextView mSeekTimePill;
        View mSeekPointer;
        TextView mSpeedPill;
        boolean mThumbsTitleStyled;

        /**
         * Sleek Apple TV-style smooth Bézier caret pointer anchored seamlessly beneath the seek time pill.
         */
        private final class SeekPointerView extends View {
            private final android.graphics.Paint mPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Path mPath = new android.graphics.Path();
            private int mLastW = -1;
            private int mLastH = -1;

            SeekPointerView(Context context) {
                super(context);
                mPaint.setColor(Color.WHITE);
                mPaint.setStyle(android.graphics.Paint.Style.FILL);
            }

            @Override
            protected void onDraw(android.graphics.Canvas canvas) {
                int w = getWidth();
                int h = getHeight();
                if (w <= 0 || h <= 0) {
                    return;
                }
                if (w != mLastW || h != mLastH) {
                    mLastW = w;
                    mLastH = h;
                    mPath.reset();
                    mPath.moveTo(0f, 0f);
                    mPath.cubicTo(w * 0.25f, 0f, w * 0.42f, h, w * 0.50f, h);
                    mPath.cubicTo(w * 0.58f, h, w * 0.75f, 0f, w, 0f);
                    mPath.close();
                }
                canvas.drawPath(mPath, mPaint);
            }
        }

        private boolean hasVisibleModernThumb() {
            if (mThumbsBar == null) {
                return false;
            }
            for (int i = 0; i < mThumbsBar.getChildCount(); i++) {
                View child = mThumbsBar.getChildAt(i);
                if (child instanceof android.widget.ImageView
                        && child.getVisibility() == View.VISIBLE
                        && ((android.widget.ImageView) child).getDrawable() != null) {
                    return true;
                }
            }
            return false;
        }

        private void updateModernSeekPillAnchor(float density) {
            if (mSeekTimePill == null) {
                return;
            }
            ViewGroup.LayoutParams rawLp = mSeekTimePill.getLayoutParams();
            if (rawLp instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) rawLp;
                int desiredTop = hasVisibleModernThumb() ? (int) (-11 * density) : 0;
                if (lp.topMargin != desiredTop) {
                    lp.topMargin = desiredTop;
                    mSeekTimePill.setLayoutParams(lp);
                }
            }
        }

        private void styleModernSeekThumbs(float density) {
            if (mThumbsBar == null) {
                return;
            }
            // Rounded preview with a clean subtle white frame
            for (int i = 0; i < mThumbsBar.getChildCount(); i++) {
                View thumb = mThumbsBar.getChildAt(i);
                if (thumb.getTag(com.liskovsoft.smartyoutubetv2.tv.R.id.gtv_seek_thumb_styled) == null && Build.VERSION.SDK_INT >= 23) {
                    thumb.setTag(com.liskovsoft.smartyoutubetv2.tv.R.id.gtv_seek_thumb_styled, true);
                    float radius = 10 * density;
                    thumb.setOutlineProvider(new android.view.ViewOutlineProvider() {
                        @Override
                        public void getOutline(View v, android.graphics.Outline outline) {
                            outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
                        }
                    });
                    thumb.setClipToOutline(true);
                    android.graphics.drawable.GradientDrawable ring = new android.graphics.drawable.GradientDrawable();
                    ring.setCornerRadius(radius);
                    ring.setStroke(Math.max(2, Math.round(1.5f * density)), 0xE6FFFFFF);
                    thumb.setForeground(ring);
                }
            }
        }

        private void updateModernSeekPosition() {
            if (mProgressBar == null || mThumbsBarWrapper == null) {
                return;
            }
            float density = view.getContext().getResources().getDisplayMetrics().density;
            int[] barLocation = new int[2];
            int[] wrapperLocation = new int[2];
            mProgressBar.getLocationOnScreen(barLocation);
            mThumbsBarWrapper.getLocationOnScreen(wrapperLocation);
            float wrapperLeft = wrapperLocation[0] - mThumbsBarWrapper.getTranslationX();
            float rawTarget = barLocation[0] + mProgressBar.getProgressX();
            float thumbW = (hasVisibleModernThumb() && mThumbsBar.getChildCount() > 0)
                    ? mThumbsBar.getChildAt(0).getWidth() : 0f;
            float pillW = mSeekTimePill != null ? mSeekTimePill.getWidth() : 0f;
            float half = Math.max(thumbW, pillW) / 2f;
            float min = barLocation[0] + half;
            float max = barLocation[0] + mProgressBar.getWidth() - half;
            float clampedTarget = min <= max ? Math.max(min, Math.min(max, rawTarget)) : rawTarget;
            mThumbsBarWrapper.setTranslationX(clampedTarget - (wrapperLeft + mThumbsBarWrapper.getWidth() / 2f));

            if (mSeekPointer != null && mSeekTimePill != null) {
                float pointerDelta = rawTarget - clampedTarget;
                float maxPointerOffset = Math.max(0f, (pillW / 2f) - (16f * density));
                float clampedOffset = Math.max(-maxPointerOffset, Math.min(maxPointerOffset, pointerDelta));
                mSeekPointer.setTranslationX(clampedOffset);
            }
        }

        /**
         * Cinema seek preview: floating rounded preview snugly above the seekbar with chapter title,
         * crisp white time pill, and an Apple TV-style smooth pointer tracking the seekbar playhead.
         */
        private void updateModernSeekPreview() {
            Context context = view.getContext();
            float density = context.getResources().getDisplayMetrics().density;

            if (!mThumbsTitleStyled && mThumbsBarTitle != null) {
                mThumbsTitleStyled = true;
                if (mThumbsBarTitle.getParent() == mThumbsBarWrapper) {
                    mThumbsBarWrapper.removeView(mThumbsBarTitle);
                }
                ModernPlayerStyle.stylePill(mThumbsBarTitle);
                if (mThumbsBarTitle.getBackground() instanceof android.graphics.drawable.GradientDrawable) {
                    android.graphics.drawable.GradientDrawable bg = (android.graphics.drawable.GradientDrawable) mThumbsBarTitle.getBackground();
                    bg.setColor(0xCC12151E);
                    bg.setCornerRadius(8 * density);
                }
                mThumbsBarTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                mThumbsBarTitle.setMaxWidth((int) (260 * density));
                mThumbsBarTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                titleParams.gravity = android.view.Gravity.CENTER_HORIZONTAL;
                titleParams.bottomMargin = (int) (6 * density);
                mThumbsBarWrapper.addView(mThumbsBarTitle, 0, titleParams);
            }

            if (mSeekTimePill == null) {
                mSeekTimePill = new TextView(context);
                mSeekTimePill.setTextColor(0xFF0E1016);
                mSeekTimePill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                mSeekTimePill.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
                android.graphics.drawable.GradientDrawable pill = new android.graphics.drawable.GradientDrawable();
                pill.setCornerRadius(12 * density);
                pill.setColor(Color.WHITE);
                mSeekTimePill.setBackground(pill);
                mSeekTimePill.setPadding((int) (11 * density), (int) (3f * density), (int) (11 * density), (int) (3f * density));
                if (Build.VERSION.SDK_INT >= 21) {
                    mSeekTimePill.setElevation(8 * density);
                }
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                params.gravity = android.view.Gravity.CENTER_HORIZONTAL;
                params.topMargin = hasVisibleModernThumb() ? (int) (-11 * density) : 0;
                mThumbsBarWrapper.addView(mSeekTimePill, params);

                mSeekPointer = new SeekPointerView(context);
                if (Build.VERSION.SDK_INT >= 21) {
                    mSeekPointer.setElevation(8 * density);
                }
                LinearLayout.LayoutParams pointerParams = new LinearLayout.LayoutParams(
                        Math.round(16 * density), Math.round(6 * density));
                pointerParams.gravity = android.view.Gravity.CENTER_HORIZONTAL;
                pointerParams.topMargin = -Math.max(1, Math.round(1.5f * density)); // merge seamlessly into pill base
                mThumbsBarWrapper.addView(mSeekPointer, pointerParams);
            }

            CharSequence curText = mCurrentTime.getText();
            long deltaSec = mSeekOriginTimeMs > 0 ? (mCurrentTimeInMs - mSeekOriginTimeMs) / 1000 : 0;
            if (deltaSec != 0) {
                String deltaStr;
                long absSec = Math.abs(deltaSec);
                String sign = deltaSec > 0 ? "+" : "-";
                if (absSec < 60) {
                    deltaStr = sign + absSec + "s";
                } else {
                    long mins = absSec / 60;
                    long secs = absSec % 60;
                    deltaStr = secs > 0 ? String.format(java.util.Locale.ROOT, "%s%d:%02d", sign, mins, secs) : (sign + mins + "m");
                }
                mSeekTimePill.setText(curText + " (" + deltaStr + ")");
            } else {
                mSeekTimePill.setText(curText);
            }

            styleModernSeekThumbs(density);
            updateModernSeekPillAnchor(density);
            updateModernSeekPosition();
            if (mSeekTimePill != null && mSeekTimePill.getWidth() == 0) {
                mThumbsBarWrapper.post(this::updateModernSeekPosition);
            }
        }

        private void moveTo(View child, ViewGroup newParent, ViewGroup.LayoutParams params) {
            if (child.getParent() instanceof ViewGroup) {
                ((ViewGroup) child.getParent()).removeView(child);
            }
            newParent.addView(child, params);
        }

        /**
         * The quality (4K/60...) and active speed chip sit inline in the metadata row
         */
        void attachModernQualityInfo() {
            View pills = mDescriptionDock.findViewById(com.liskovsoft.smartyoutubetv2.tv.R.id.gtv_player_pills);
            if (!(pills instanceof ViewGroup)) {
                return;
            }
            float density = view.getResources().getDisplayMetrics().density;
            if (mQualityInfo.getParent() != pills) {
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                params.setMarginEnd((int) (6 * density));
                moveTo(mQualityInfo, (ViewGroup) pills, params);
                ModernPlayerStyle.stylePill(mQualityInfo);
            }
            if (mSpeedPill == null) {
                mSpeedPill = new TextView(view.getContext());
                ModernPlayerStyle.stylePill(mSpeedPill);
                int accent = ModernCardStyle.getAccentColor(view.getContext());
                mSpeedPill.setTextColor(accent);
                if (mSpeedPill.getBackground() instanceof android.graphics.drawable.GradientDrawable) {
                    ((android.graphics.drawable.GradientDrawable) mSpeedPill.getBackground()).setColor(
                            ModernCardStyle.getAccentDimColor(view.getContext()));
                }
                LinearLayout.LayoutParams speedParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                speedParams.setMarginEnd((int) (6 * density));
                ((ViewGroup) pills).addView(mSpeedPill, speedParams);
            }
            updateModernSpeedPill();
        }

        void updateModernSpeedPill() {
            if (!mIsModern || mSpeedPill == null) {
                return;
            }
            float speed = mPlayerData.getSpeed();
            if (Math.abs(speed - 1.0f) < 0.01f || speed <= 0f) {
                mSpeedPill.setVisibility(View.GONE);
                return;
            }
            String formatted;
            if (Math.abs(speed - Math.round(speed)) < 0.01f) {
                formatted = String.format(java.util.Locale.US, "%dx", Math.round(speed));
            } else if (Math.abs(speed * 10 - Math.round(speed * 10)) < 0.05f) {
                formatted = String.format(java.util.Locale.US, "%.1fx", speed);
            } else {
                formatted = String.format(java.util.Locale.US, "%.2fx", speed);
            }
            if (!android.text.TextUtils.equals(mSpeedPill.getText(), formatted)) {
                mSpeedPill.setText(formatted);
            }
            if (mSpeedPill.getVisibility() != View.VISIBLE) {
                mSpeedPill.setVisibility(View.VISIBLE);
            }
        }

        boolean mFocusPlayPauseOnReappear;

        public void focusPlayPause() {
            mFocusPlayPauseOnReappear = true;
            setControlsMode(CONTROLS_MODE_FULL);
            if (mControlsVh != null && mControlsVh.mControlBar != null) {
                mControlsVh.mControlBar.focusFirstChild();
                mControlsVh.mControlBar.post(() -> {
                    mFocusPlayPauseOnReappear = false;
                    if (mControlsVh != null && mControlsVh.mControlBar != null) {
                        mControlsVh.mControlBar.focusFirstChild();
                    }
                });
            }
        }

        // endregion

        /**
         * @return The ViewHolder for description.
         */
        public final Presenter.ViewHolder getDescriptionViewHolder() {
            return mDescriptionViewHolder;
        }

        @Override
        public void setPlaybackSeekUiClient(Client client) {
            mSeekClient = client;
        }

        boolean startSeek() {
            if (mInSeek) {
                return true;
            }
            if (mSeekClient == null || !mSeekClient.isSeekEnabled()
                    || mTotalTimeInMs <= 0) {
                return false;
            }
            mInSeek = true;
            mSeekOriginTimeMs = mCurrentTimeInMs;
            mSeekClient.onSeekStarted();
            mSeekDataProvider = mSeekClient.getPlaybackSeekDataProvider();
            mPositions = mSeekDataProvider != null ? mSeekDataProvider.getSeekPositions() : null;
            if (mPositions != null) {
                int pos = Arrays.binarySearch(mPositions, mTotalTimeInMs);
                if (pos >= 0) {
                    mPositionsLength = pos + 1;
                } else {
                    mPositionsLength = -1 - pos;
                }
            } else {
                mPositionsLength = 0;

                // MOD: Clear thumb bar if there's no seek previews
                mThumbsBar.clearThumbBitmaps();
            }

            return true;
        }

        void stopSeek(boolean cancelled) {
            cancelPendingStopSeek();
            mIsLongPressSeek = false;
            if (!mInSeek) {
                return;
            }
            mInSeek = false;
            mSeekClient.onSeekFinished(cancelled);
            if (mSeekDataProvider != null) {
                mSeekDataProvider.reset();
            }
            mThumbHeroIndex = -1;
            // MOD: always show storyboard
            //mThumbsBar.clearThumbBitmaps();
            mSeekDataProvider = null;
            mPositions = null;
            mPositionsLength = 0;
            resetSeekIncrement();
        }

        // MOD: seek ui tweaks
        void setControlsMode(int mode) {
            if (mIsModern) {
                boolean full = mode == CONTROLS_MODE_FULL;
                mControlsVh.view.setVisibility(full ? View.VISIBLE : View.GONE);
                mModernControlsRow.setVisibility(full ? View.VISIBLE : View.GONE);
                mSecondaryControlsVh.view.setVisibility(View.GONE);
                updateModernDescriptionVisibility(full);
                if (mModernBarHeader != null) {
                    mModernBarHeader.setVisibility(full ? View.VISIBLE : View.GONE);
                }
                mAdditionalInfo.setVisibility(View.GONE);
                mThumbsBarWrapper.setVisibility(full ? View.INVISIBLE : View.VISIBLE);
                if (full) {
                    mThumbsBar.clearThumbBitmaps();
                    updateModernSeekPillAnchor(view.getContext().getResources().getDisplayMetrics().density);
                }
                return;
            }

            switch (mode) {
                case CONTROLS_MODE_FULL:
                    mControlsVh.view.setVisibility(View.VISIBLE);
                    mSecondaryControlsVh.view.setVisibility(View.VISIBLE);
                    mDescriptionViewHolder.view.setVisibility(View.VISIBLE);
                    mAdditionalInfo.setVisibility(View.VISIBLE);
                    //mTimeInfo.setVisibility(View.VISIBLE);
                    // Don't set to GONE or carousel will crash (can't properly calculate length)
                    mThumbsBarWrapper.setVisibility(View.INVISIBLE);
                    // MOD: fix old preview image on seek start
                    mThumbsBar.clearThumbBitmaps();
                    break;
                case CONTROLS_MODE_COMPACT:
                    mControlsVh.view.setVisibility(View.GONE);
                    // MOD: use GONE to move previews closer to seek bar
                    mSecondaryControlsVh.view.setVisibility(View.GONE);
                    mDescriptionViewHolder.view.setVisibility(View.GONE);
                    mAdditionalInfo.setVisibility(View.GONE);
                    //mTimeInfo.setVisibility(View.GONE);
                    mThumbsBarWrapper.setVisibility(View.VISIBLE);
                    break;
            }
        }

        void dispatchItemSelection() {
            if (!isSelected()) {
                return;
            }
            if (mSelectedViewHolder == null) {
                if (getOnItemViewSelectedListener() != null) {
                    getOnItemViewSelectedListener().onItemSelected(null, null,
                            ViewHolder.this, getRow());
                }
            } else {
                if (getOnItemViewSelectedListener() != null) {
                    getOnItemViewSelectedListener().onItemSelected(mSelectedViewHolder,
                            mSelectedItem, ViewHolder.this, getRow());
                }
            }
        };

        Presenter getPresenter(boolean primary) {
            ObjectAdapter adapter = primary
                    ? ((PlaybackControlsRow) getRow()).getPrimaryActionsAdapter()
                    : ((PlaybackControlsRow) getRow()).getSecondaryActionsAdapter();
            if (adapter == null) {
                return null;
            }
            if (adapter.getPresenterSelector() instanceof ControlButtonPresenterSelector) {
                ControlButtonPresenterSelector selector =
                        (ControlButtonPresenterSelector) adapter.getPresenterSelector();
                return selector.getSecondaryPresenter();
            }
            return adapter.getPresenter(adapter.size() > 0 ? adapter.get(0) : null);
        }

        /**
         * Returns the TextView that showing total time label. This method might be used in
         * {@link #onSetDurationLabel}.
         * @return The TextView that showing total time label.
         */
        public final TextView getDurationView() {
            return mTotalTime;
        }

        /**
         * Called to update total time label. Default implementation updates the TextView
         * {@link #getDurationView()}. Subclass might override.
         * @param totalTimeMs Total duration of the media in milliseconds.
         */
        protected void onSetDurationLabel(long totalTimeMs) {
            if (mTotalTime != null) {
                formatTime(totalTimeMs, mTempBuilder);
                mTotalTime.setText(mTempBuilder.toString());
            }
        }

        void setTotalTime(long totalTimeMs) {
            if (mTotalTimeInMs != totalTimeMs) {
                mTotalTimeInMs = totalTimeMs;
                onSetDurationLabel(totalTimeMs);
            }
        }

        /**
         * Returns the TextView that showing current position label. This method might be used in
         * {@link #onSetCurrentPositionLabel}.
         * @return The TextView that showing current position label.
         */
        public final TextView getCurrentPositionView() {
            return mCurrentTime;
        }

        /**
         * Called to update current time label. Default implementation updates the TextView
         * {@link #getCurrentPositionView}. Subclass might override.
         * @param currentTimeMs Current playback position in milliseconds.
         */
        protected void onSetCurrentPositionLabel(long currentTimeMs) {
            if (mCurrentTime != null) {
                formatTime(currentTimeMs, mTempBuilder);
                mCurrentTime.setText(mTempBuilder.toString());
            }
        }

        void setCurrentPosition(long currentTimeMs) {
            if (currentTimeMs != mCurrentTimeInMs) {
                mCurrentTimeInMs = currentTimeMs;
                onSetCurrentPositionLabel(currentTimeMs);
            }
            if (!mInSeek) {
                int progressRatio = 0;
                if (mTotalTimeInMs > 0) {
                    // Use ratio to represent current progress
                    double ratio = (double) mCurrentTimeInMs / mTotalTimeInMs;     // Range: [0, 1]
                    progressRatio = (int) (ratio * Integer.MAX_VALUE);  // Could safely cast to int
                }
                mProgressBar.setProgress((int) progressRatio);
            }
        }

        void setBufferedPosition(long progressMs) {
            mSecondaryProgressInMs = progressMs;
            // Solve the progress bar by using ratio
            double ratio = (double) progressMs / mTotalTimeInMs;           // Range: [0, 1]
            double progressRatio = ratio * Integer.MAX_VALUE;   // Could safely cast to int
            mProgressBar.setSecondaryProgress((int) progressRatio);
        }

        void setEndingTime(long currentTimeMs) {
            long remainingTimeMs = mTotalTimeInMs - currentTimeMs;

            if (mRemainingTimeInMs != remainingTimeMs) {
                mRemainingTimeInMs = remainingTimeMs;
                onSetEndingTimeLabel(remainingTimeMs);
            }
        }

        protected void onSetEndingTimeLabel(long remainingTimeMs) {
            remainingTimeMs = applySpeedCorrection(remainingTimeMs);
            updateModernSpeedPill();

            if (mEndingTime != null && mIsModern) {
                // Google TV: elapsed / total next to the buttons, the clock shows the ending time
                mEndingTime.setVisibility(View.GONE);
            } else if (mEndingTime != null) {
                if (mPlayerData.isRemainingTimeEnabled()) {
                    formatTime(remainingTimeMs, mTempBuilder);
                    mEndingTime.setText(String.format(mRemainingTimeFormat, mTempBuilder.toString()));
                    mEndingTime.setVisibility(View.VISIBLE);
                } else if (mPlayerData.isEndingTimeEnabled()) {
                    mEndingTime.setText(String.format(mEndingTimeFormat,
                            DateHelper.toShortTime(System.currentTimeMillis() + remainingTimeMs)));
                    mEndingTime.setVisibility(View.VISIBLE);
                } else {
                    mEndingTime.setVisibility(View.GONE);
                }
            }
        }

        void setQualityInfo(String content) {
            if (mIsModern) {
                attachModernQualityInfo();
            }
            if (content != null) {
                if (mPlayerData.isQualityInfoEnabled()) {
                    mQualityInfo.setText(content);
                    mQualityInfo.setVisibility(View.VISIBLE);
                } else {
                    mQualityInfo.setVisibility(View.GONE);
                }
            }
        }

        void setDateVisibility(boolean isVisible) {
            if (mPlayerData.isClockEnabled()) {
                mDateTime.setVisibility(View.VISIBLE);
            } else {
                mDateTime.setVisibility(View.GONE);
            }
        }

        void setSeekPreviewTitle(String title) {
            if (title != null) {
                mThumbsBarTitle.setText(title);
                mThumbsBarTitle.setVisibility(View.VISIBLE);
            } else {
                mThumbsBarTitle.setVisibility(View.GONE);
            }
        }

        void setSeekBarSegments(List<SeekBarSegment> segments) {
            mProgressBar.setSegments(segments);
        }

        void setPlay(boolean play) {
            mIsPlaying = play;
        }

        void setTopEdgeFocusListener(TopEdgeFocusListener listener) {
            mTopEdgeFocusListener = new WeakReference<>(listener);
        }

        void updateTotalTime() {
            onSetDurationLabel(mTotalTimeInMs);
        }

        /**
         * Correct time with respect of speed
         */
        long applySpeedCorrection(long timeMs) {
            timeMs = (long) (timeMs / mPlayerData.getSpeed());

            return timeMs >= 0 ? timeMs : 0;
        }
    }

    static void formatTime(long ms, StringBuilder sb) {
        sb.setLength(0);
        if (ms < 0) {
            sb.append("--");
            return;
        }
        long seconds = ms / 1000;
        long minutes = seconds / 60;
        long hours = minutes / 60;
        seconds -= minutes * 60;
        minutes -= hours * 60;

        if (hours > 0) {
            sb.append(hours).append(':');
            if (minutes < 10) {
                sb.append('0');
            }
        }
        sb.append(minutes).append(':');
        if (seconds < 10) {
            sb.append('0');
        }
        sb.append(seconds);
    }

    float mDefaultSeekIncrement = 0.01f;
    int mProgressColor = Color.TRANSPARENT;
    int mSecondaryProgressColor = Color.TRANSPARENT;
    boolean mProgressColorSet;
    boolean mSecondaryProgressColorSet;
    Presenter mDescriptionPresenter;
    final ControlBarPresenter mPlaybackControlsPresenter;
    final ControlBarPresenter mSecondaryControlsPresenter;
    OnActionClickedListener mOnActionClickedListener;
    OnActionLongClickedListener mOnActionLongClickedListener;

    private final OnControlSelectedListener mOnControlSelectedListener =
            new OnControlSelectedListener() {
        @Override
        public void onControlSelected(Presenter.ViewHolder itemViewHolder, Object item,
                ControlBarPresenter.BoundData data) {
            ViewHolder vh = ((BoundData) data).mRowViewHolder;
            if (vh.mIsModern) {
                if (item instanceof Action && !(item instanceof com.liskovsoft.smartyoutubetv2.tv.ui.playback.actions.GroupGapAction)) {
                    vh.setFocusedActionLabel(((Action) item).getLabel1());
                } else {
                    vh.setFocusedActionLabel(null);
                }
            }
            if (vh.mSelectedViewHolder != itemViewHolder || vh.mSelectedItem != item) {
                vh.mSelectedViewHolder = itemViewHolder;
                vh.mSelectedItem = item;
                vh.dispatchItemSelection();
            }
        }
    };

    private final OnControlClickedListener mOnControlClickedListener =
            new OnControlClickedListener() {
        @Override
        public void onControlClicked(Presenter.ViewHolder itemViewHolder, Object item,
                ControlBarPresenter.BoundData data) {
            ViewHolder vh = ((BoundData) data).mRowViewHolder;
            if (vh.getOnItemViewClickedListener() != null) {
                vh.getOnItemViewClickedListener().onItemClicked(itemViewHolder, item,
                        vh, vh.getRow());
            }
            if (mOnActionClickedListener != null && item instanceof Action) {
                mOnActionClickedListener.onActionClicked((Action) item);
            }
        }
    };

    private final OnControlLongClickedListener mOnControlLongClickedListener =
            new OnControlLongClickedListener() {
        @Override
        public boolean onControlLongClicked(Presenter.ViewHolder itemViewHolder, Object item,
                                     ControlBarPresenter.BoundData data) {
            if (mOnActionLongClickedListener != null && item instanceof Action) {
                return mOnActionLongClickedListener.onActionLongClicked((Action) item);
            }

            return false;
        }
    };

    public PlaybackTransportRowPresenter() {
        setHeaderPresenter(null);
        setSelectEffectEnabled(false);

        mPlaybackControlsPresenter = new ControlBarPresenter(com.liskovsoft.smartyoutubetv2.tv.R.layout.lb_control_bar);
        mPlaybackControlsPresenter.setDefaultFocusToMiddle(false);
        mPlaybackControlsPresenter.setFocusRecovery(true);
        mSecondaryControlsPresenter = new ControlBarPresenter(com.liskovsoft.smartyoutubetv2.tv.R.layout.lb_control_bar);
        mSecondaryControlsPresenter.setDefaultFocusToMiddle(false);
        mSecondaryControlsPresenter.setFocusRecovery(true);

        mPlaybackControlsPresenter.setOnControlSelectedListener(mOnControlSelectedListener);
        mSecondaryControlsPresenter.setOnControlSelectedListener(mOnControlSelectedListener);
        mPlaybackControlsPresenter.setOnControlClickedListener(mOnControlClickedListener);
        mSecondaryControlsPresenter.setOnControlClickedListener(mOnControlClickedListener);
        mPlaybackControlsPresenter.setOnControlLongClickedListener(mOnControlLongClickedListener);
        mSecondaryControlsPresenter.setOnControlLongClickedListener(mOnControlLongClickedListener);
    }

    /**
     * @param descriptionPresenter Presenter for displaying item details.
     */
    public void setDescriptionPresenter(Presenter descriptionPresenter) {
        mDescriptionPresenter = descriptionPresenter;
    }

    /**
     * Sets the listener for {@link Action} click events.
     */
    public void setOnActionClickedListener(OnActionClickedListener listener) {
        mOnActionClickedListener = listener;
    }

    /**
     * MOD: Sets the listener for {@link Action} long click events.
     */
    public void setOnActionLongClickedListener(OnActionLongClickedListener listener) {
        mOnActionLongClickedListener = listener;
    }

    /**
     * Returns the listener for {@link Action} click events.
     */
    public OnActionClickedListener getOnActionClickedListener() {
        return mOnActionClickedListener;
    }

    /**
     * Sets the primary color for the progress bar.  If not set, a default from
     * the theme will be used.
     */
    public void setProgressColor(@ColorInt int color) {
        mProgressColor = color;
        mProgressColorSet = true;
    }

    /**
     * Returns the primary color for the progress bar.  If no color was set, transparent
     * is returned.
     */
    @ColorInt
    public int getProgressColor() {
        return mProgressColor;
    }

    /**
     * Sets the secondary color for the progress bar.  If not set, a default from
     * the theme {@link R.attr#playbackProgressSecondaryColor} will be used.
     * @param color Color used to draw secondary progress.
     */
    public void setSecondaryProgressColor(@ColorInt int color) {
        mSecondaryProgressColor = color;
        mSecondaryProgressColorSet = true;
    }

    /**
     * Returns the secondary color for the progress bar.  If no color was set, transparent
     * is returned.
     */
    @ColorInt
    public int getSecondaryProgressColor() {
        return mSecondaryProgressColor;
    }
    
    @Override
    public void onReappear(RowPresenter.ViewHolder rowViewHolder) {
        ViewHolder vh = (ViewHolder) rowViewHolder;
        if (vh.view.hasFocus()) {
            // Reset position in mode 'Seek with confirmation (play while seeking)'
            vh.stopSeek(Build.VERSION.SDK_INT >= 21
                    ? !vh.mProgressBar.isAccessibilityFocused() : true);

            // player controls hidden
            vh.setControlsMode(ViewHolder.CONTROLS_MODE_FULL);
            if (vh.mFocusPlayPauseOnReappear && vh.mControlsVh != null && vh.mControlsVh.mControlBar != null) {
                vh.mFocusPlayPauseOnReappear = false;
                vh.mControlsVh.mControlBar.focusFirstChild();
            } else {
                vh.mProgressBar.requestFocus();
            }
        }

        // MOD: reset player focus
        //vh.mControlsVh.mControlBar.resetFocus();
        //vh.mSecondaryControlsVh.mControlBar.resetFocus();
    }

    private static int getDefaultProgressColor(Context context) {
        if (ModernCardStyle.isEnabled(context)) {
            return ModernCardStyle.getAccentColor(context);
        }
        TypedValue outValue = new TypedValue();
        if (context.getTheme()
                .resolveAttribute(R.attr.playbackProgressPrimaryColor, outValue, true)) {
            return context.getResources().getColor(outValue.resourceId);
        }
        return context.getResources().getColor(R.color.lb_playback_progress_color_no_theme);
    }

    private static int getDefaultSecondaryProgressColor(Context context) {
        if (ModernCardStyle.isEnabled(context)) {
            return 0x66FFFFFF;
        }
        TypedValue outValue = new TypedValue();
        if (context.getTheme()
                .resolveAttribute(R.attr.playbackProgressSecondaryColor, outValue, true)) {
            return context.getResources().getColor(outValue.resourceId);
        }
        return context.getResources().getColor(
                R.color.lb_playback_progress_secondary_color_no_theme);
    }

    @Override
    protected RowPresenter.ViewHolder createRowViewHolder(ViewGroup parent) {
        View v = LayoutInflater.from(parent.getContext()).inflate(
                com.liskovsoft.smartyoutubetv2.tv.R.layout.lb_playback_transport_controls_row, parent, false);
        ViewHolder vh = new ViewHolder(v, mDescriptionPresenter);
        initRow(vh);
        return vh;
    }

    private void initRow(final ViewHolder vh) {
        vh.mControlsVh = (ControlBarPresenter.ViewHolder) mPlaybackControlsPresenter
                .onCreateViewHolder(vh.mControlsDock);
        vh.mProgressBar.setProgressColor(mProgressColorSet ? mProgressColor
                : getDefaultProgressColor(vh.mControlsDock.getContext()));
        vh.mProgressBar.setSecondaryProgressColor(mSecondaryProgressColorSet
                ? mSecondaryProgressColor
                : getDefaultSecondaryProgressColor(vh.mControlsDock.getContext()));
        if (vh.mIsModern) {
            vh.mControlsDock.addView(vh.mControlsVh.view, new android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.CENTER_VERTICAL));
        } else {
            vh.mControlsDock.addView(vh.mControlsVh.view);
        }

        vh.mSecondaryControlsVh = (ControlBarPresenter.ViewHolder) mSecondaryControlsPresenter
                .onCreateViewHolder(vh.mSecondaryControlsDock);
        vh.mSecondaryControlsDock.addView(vh.mSecondaryControlsVh.view);
        ((PlaybackTransportRowView) vh.view.findViewById(R.id.transport_row))
                .setOnUnhandledKeyListener(new PlaybackTransportRowView.OnUnhandledKeyListener() {
                @Override
                public boolean onUnhandledKey(KeyEvent event) {
                    if (vh.getOnKeyListener() != null) {
                        if (vh.getOnKeyListener().onKey(vh.view, event.getKeyCode(), event)) {
                            return true;
                        }
                    }
                    return false;
                }
            });
    }

    /**
     * Updates video description/metadata and playback timing in place without touching the control bar
     * or notifying the Leanback RecyclerView (eliminates HUD jumps and focus theft on every track skip).
     */
    public void rebindDescriptionInPlace(ViewHolder vh) {
        if (vh == null || vh.getRow() == null) {
            return;
        }
        PlaybackControlsRow row = (PlaybackControlsRow) vh.getRow();
        if (row.getItem() == null || (vh.mIsModern && vh.mAudioStageMode)) {
            vh.mDescriptionDock.setVisibility(View.GONE);
        } else {
            vh.mDescriptionDock.setVisibility(View.VISIBLE);
            if (vh.mDescriptionViewHolder != null && mDescriptionPresenter != null) {
                mDescriptionPresenter.onBindViewHolder(vh.mDescriptionViewHolder, row.getItem());
            }
        }
        if (row.getImageDrawable() == null) {
            vh.mImageView.setVisibility(View.GONE);
        } else {
            vh.mImageView.setVisibility(View.VISIBLE);
        }
        vh.mImageView.setImageDrawable(row.getImageDrawable());
        vh.setTotalTime(row.getDuration());
        vh.setCurrentPosition(row.getCurrentPosition());
        vh.setBufferedPosition(row.getBufferedPosition());
    }

    @Override
    protected void onBindRowViewHolder(RowPresenter.ViewHolder holder, Object item) {
        super.onBindRowViewHolder(holder, item);

        ViewHolder vh = (ViewHolder) holder;
        PlaybackControlsRow row = (PlaybackControlsRow) vh.getRow();

        if (row.getItem() == null || (vh.mIsModern && vh.mAudioStageMode)) {
            vh.mDescriptionDock.setVisibility(View.GONE);
        } else {
            vh.mDescriptionDock.setVisibility(View.VISIBLE);
            if (vh.mDescriptionViewHolder != null) {
                mDescriptionPresenter.onBindViewHolder(vh.mDescriptionViewHolder, row.getItem());
            }
        }

        if (row.getImageDrawable() == null) {
            vh.mImageView.setVisibility(View.GONE);
        } else {
            vh.mImageView.setVisibility(View.VISIBLE);
        }
        vh.mImageView.setImageDrawable(row.getImageDrawable());

        vh.mControlsBoundData.adapter = row.getPrimaryActionsAdapter();
        vh.mControlsBoundData.presenter = vh.getPresenter(true);
        vh.mControlsBoundData.mRowViewHolder = vh;
        mPlaybackControlsPresenter.onBindViewHolder(vh.mControlsVh, vh.mControlsBoundData);

        vh.mSecondaryBoundData.adapter = row.getSecondaryActionsAdapter();
        vh.mSecondaryBoundData.presenter = vh.getPresenter(false);
        vh.mSecondaryBoundData.mRowViewHolder = vh;
        mSecondaryControlsPresenter.onBindViewHolder(vh.mSecondaryControlsVh,
                vh.mSecondaryBoundData);

        vh.setTotalTime(row.getDuration());
        vh.setCurrentPosition(row.getCurrentPosition());
        vh.setBufferedPosition(row.getBufferedPosition());
        row.setOnPlaybackProgressChangedListener(vh.mListener);
    }

    @Override
    protected void onUnbindRowViewHolder(RowPresenter.ViewHolder holder) {
        ViewHolder vh = (ViewHolder) holder;
        PlaybackControlsRow row = (PlaybackControlsRow) vh.getRow();

        if (vh.mDescriptionViewHolder != null) {
            mDescriptionPresenter.onUnbindViewHolder(vh.mDescriptionViewHolder);
        }
        mPlaybackControlsPresenter.onUnbindViewHolder(vh.mControlsVh);
        mSecondaryControlsPresenter.onUnbindViewHolder(vh.mSecondaryControlsVh);
        if (row != null) {
            row.setOnPlaybackProgressChangedListener(null);
        }

        super.onUnbindRowViewHolder(holder);
    }

    /**
     * Client of progress bar is clicked, default implementation delegate click to
     * PlayPauseAction.
     *
     * @param vh ViewHolder of PlaybackTransportRowPresenter
     */
    protected void onProgressBarClicked(ViewHolder vh) {
        if (vh != null) {
            if (vh.mPlayPauseAction == null) {
                vh.mPlayPauseAction = new PlaybackControlsRow.PlayPauseAction(vh.view.getContext());
            }
            if (vh.getOnItemViewClickedListener() != null) {
                vh.getOnItemViewClickedListener().onItemClicked(vh, vh.mPlayPauseAction,
                        vh, vh.getRow());
            }
            if (mOnActionClickedListener != null) {
                mOnActionClickedListener.onActionClicked(vh.mPlayPauseAction);
            }
        }
    }

    /**
     * Set default seek increment if {@link PlaybackSeekDataProvider} is null.
     * @param ratio float value between 0(inclusive) and 1(inclusive).
     */
    public void setDefaultSeekIncrement(float ratio) {
        mDefaultSeekIncrement = ratio;
    }

    /**
     * Get default seek increment if {@link PlaybackSeekDataProvider} is null.
     * @return float value between 0(inclusive) and 1(inclusive).
     */
    public float getDefaultSeekIncrement() {
        return mDefaultSeekIncrement;
    }

    @Override
    protected void onRowViewSelected(RowPresenter.ViewHolder vh, boolean selected) {
        super.onRowViewSelected(vh, selected);
        if (selected) {
            ((ViewHolder) vh).dispatchItemSelection();
        }
    }

    @Override
    protected void onRowViewAttachedToWindow(RowPresenter.ViewHolder vh) {
        super.onRowViewAttachedToWindow(vh);
        if (mDescriptionPresenter != null) {
            mDescriptionPresenter.onViewAttachedToWindow(
                    ((ViewHolder) vh).mDescriptionViewHolder);
        }
    }

    @Override
    protected void onRowViewDetachedFromWindow(RowPresenter.ViewHolder vh) {
        super.onRowViewDetachedFromWindow(vh);
        if (mDescriptionPresenter != null) {
            mDescriptionPresenter.onViewDetachedFromWindow(
                    ((ViewHolder) vh).mDescriptionViewHolder);
        }
    }

}
