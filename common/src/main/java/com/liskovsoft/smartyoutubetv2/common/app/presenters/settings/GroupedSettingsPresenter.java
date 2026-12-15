package com.liskovsoft.smartyoutubetv2.common.app.presenters.settings;

import android.content.Context;
import android.os.Build;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SettingsItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionCategory;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.base.BasePresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;
import com.liskovsoft.smartyoutubetv2.common.prefs.SearchData;
import com.liskovsoft.smartyoutubetv2.common.utils.AppDialogUtil;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Google TV settings: the options of the old screens (Player, General, Main UI, Search, Subtitles) regrouped
 * by theme. Options aren't rewritten: they're taken from the old presenters (same callbacks, same prefs).
 * Options of the old "Misc" lists are picked one by one by title. An option forgotten by the groups below
 * is never lost: it appears in Advanced > Other options (and is logged).
 */
public class GroupedSettingsPresenter extends BasePresenter<Void> {
    private static final String TAG = GroupedSettingsPresenter.class.getSimpleName();
    private static GroupedSettingsPresenter sActive; // keeps the old presenters (restart message) until the dialog is closed

    private interface Filler {
        void fill(GroupedSettingsPresenter p, AppDialogPresenter d);
    }

    private static class Sub {
        final int titleResId;
        final Filler filler;
        final Runnable action;

        Sub(int titleResId, Filler filler, Runnable action) {
            this.titleResId = titleResId;
            this.filler = filler;
            this.action = action;
        }
    }

    /**
     * Options of an old list. The picked options are appended to the dialog in the call order.
     */
    private class Picker {
        private final List<OptionItem> mItems = new ArrayList<>();
        private final AppDialogPresenter mDialog;

        Picker(AppDialogPresenter dialog, Filler source) {
            mDialog = dialog;
            List<OptionCategory> before = dialog.takeCategories(); // keep only the categories of the source
            source.fill(GroupedSettingsPresenter.this, dialog);
            for (OptionCategory category : dialog.takeCategories()) {
                if (category.options != null) {
                    mItems.addAll(category.options);
                }
            }
            for (OptionCategory category : before) {
                dialog.appendCategory(category);
            }
            if (mAllItems != null) {
                mAllItems.addAll(mItems);
            }
        }

        private OptionItem find(String title) {
            for (OptionItem item : mItems) {
                if (title.equals(String.valueOf(item.getTitle()))) {
                    return item;
                }
            }
            // Composed titles, e.g. "Exit the player: double back"
            for (OptionItem item : mItems) {
                if (String.valueOf(item.getTitle()).startsWith(title)) {
                    return item;
                }
            }
            return null;
        }

        Picker sw(int titleResId) {
            return sw(getContext().getString(titleResId));
        }

        Picker sw(String title) {
            OptionItem item = find(title);
            if (item != null) {
                mUsed.add(String.valueOf(item.getTitle()));
                mDialog.appendSingleSwitch(item);
            }
            return this;
        }

        /**
         * Duplicate of an option shown elsewhere
         */
        Picker skip(int titleResId) {
            return skip(getContext().getString(titleResId));
        }

        Picker skip(String title) {
            OptionItem item = find(title);
            if (item != null) {
                mUsed.add(String.valueOf(item.getTitle()));
            }
            return this;
        }

        void rest() {
            for (OptionItem item : mItems) {
                String title = String.valueOf(item.getTitle());
                if (!mUsed.contains(title)) {
                    mUsed.add(title);
                    mDialog.appendSingleSwitch(item);
                }
            }
        }
    }

    private final PlayerSettingsPresenter mPlayer;
    private final GeneralSettingsPresenter mGeneral;
    private final MainUISettingsPresenter mMainUI;
    private final SearchSettingsPresenter mSearch;
    private final SubtitleSettingsPresenter mSubtitles;
    private final Set<String> mUsed = new HashSet<>();
    private List<OptionItem> mAllItems; // not null while looking for the forgotten options

    private GroupedSettingsPresenter(Context context) {
        super(context);
        mPlayer = PlayerSettingsPresenter.instance(context);
        mGeneral = GeneralSettingsPresenter.instance(context);
        mMainUI = MainUISettingsPresenter.instance(context);
        mSearch = SearchSettingsPresenter.instance(context);
        mSubtitles = SubtitleSettingsPresenter.instance(context);
    }

    private static GroupedSettingsPresenter active(Context context) {
        if (sActive == null) {
            sActive = new GroupedSettingsPresenter(context);
        }
        sActive.setContext(context);
        sActive.mPlayer.setContext(context);
        sActive.mGeneral.setContext(context);
        sActive.mMainUI.setContext(context);
        sActive.mSearch.setContext(context);
        sActive.mSubtitles.setContext(context);
        return sActive;
    }

    public static List<SettingsItem> getSettingItems(Context context) {
        List<SettingsItem> items = new ArrayList<>();

        items.add(new SettingsItem(context.getString(R.string.settings_accounts),
                context.getString(R.string.gtv_desc_accounts), () -> AccountSettingsPresenter.instance(context).show(), R.drawable.settings_account));
        items.add(group(context, R.string.gtv_settings_playback, R.string.gtv_desc_playback, R.drawable.settings_player));
        items.add(group(context, R.string.gtv_settings_player_ui, R.string.gtv_desc_player_ui, R.drawable.settings_video));
        items.add(group(context, R.string.gtv_settings_appearance, R.string.gtv_desc_appearance, R.drawable.settings_ui_scale));
        items.add(group(context, R.string.gtv_settings_content, R.string.gtv_desc_content, R.drawable.settings_main_ui));
        items.add(group(context, R.string.gtv_settings_remote, R.string.gtv_desc_remote, R.drawable.settings_cast));
        items.add(group(context, R.string.settings_search, R.string.gtv_desc_search, R.drawable.settings_search));
        items.add(group(context, R.string.gtv_settings_addons, R.string.gtv_desc_addons, R.drawable.settings_block));
        items.add(group(context, R.string.gtv_settings_system, R.string.gtv_desc_system, R.drawable.settings_app));
        items.add(group(context, R.string.gtv_settings_advanced, R.string.gtv_desc_advanced, R.drawable.settings_hq));

        return items;
    }

    private static SettingsItem group(Context context, int titleResId, int descResId, int iconResId) {
        return new SettingsItem(context.getString(titleResId), context.getString(descResId), () -> active(context).showGroup(titleResId), iconResId);
    }

    private List<Sub> getSubs(int groupResId) {
        List<Sub> subs = new ArrayList<>();
        Context context = getContext();

        if (groupResId == R.string.gtv_settings_playback) {
            subs.add(sub(R.string.gtv_sub_video_quality, (p, d) -> {
                p.mPlayer.appendVideoPresetsCategory(d);
                p.mPlayer.appendNetworkEngineCategory(d);
                p.mPlayer.appendVideoBufferCategory(d);
                p.mPlayer.appendVideoZoomCategory(d);
                p.mPlayer.appendPixelRatioCategory(d);
            }));
            subs.add(action(R.string.auto_frame_rate, () -> AutoFrameRateSettingsPresenter.instance(context).show()));
            subs.add(sub(R.string.gtv_sub_playback, (p, d) -> {
                p.mPlayer.appendPlaybackModeCategory(d);
                p.mPlayer.appendVideoSpeedCategory(d);
                p.mPlayer.appendSleepTimerCategory(d);
                p.mGeneral.appendBackgroundPlaybackCategory(d);
                p.pick(d, (p2, d2) -> p2.mPlayer.appendMiscCategory(d2))
                        .sw(R.string.player_loop_shorts)
                        .sw(R.string.player_section_playlist)
                        .sw(R.string.queue_respects_playback_mode)
                        .sw(R.string.player_disable_suggestions)
                        .sw(R.string.suggestions_horizontally_scrolled)
                        .sw(R.string.remember_position_of_live_videos)
                        .sw(R.string.remember_position_of_short_videos);
                p.pick(d, (p2, d2) -> p2.mMainUI.appendMiscCategory(d2))
                        .sw(R.string.music_mini_player_setting);
            }));
            subs.add(sub(R.string.gtv_sub_audio, (p, d) -> {
                p.mPlayer.appendAudioLanguageCategory(d);
                p.mPlayer.appendAudioDelayCategory(d);
                p.mPlayer.appendMasterVolumeCategory(d);
                p.pick(d, (p2, d2) -> p2.mPlayer.appendMiscCategory(d2))
                        .sw(R.string.player_auto_volume)
                        .sw(R.string.player_time_stretching)
                        .sw(R.string.player_audio_focus);
            }));
            subs.add(sub(R.string.subtitle_category_title, (p, d) -> {
                d.appendSingleSwitch(AppDialogUtil.createSubtitleChannelOption(p.getContext()));
                p.mSubtitles.appendSubtitleStyleCategory(d);
                p.mSubtitles.appendSubtitleSizeCategory(d);
                p.mSubtitles.appendSubtitlePositionCategory(d);
            }));
            subs.add(sub(R.string.gtv_sub_seeking, (p, d) -> {
                p.mPlayer.appendSeekTypeCategory(d);
                p.mPlayer.appendSeekingPreviewCategory(d);
                AppDialogUtil.appendSeekIntervalDialogItems(p.getContext(), d, PlayerData.instance(p.getContext()), false);
                p.pick(d, (p2, d2) -> p2.mPlayer.appendMiscCategory(d2))
                        .sw(R.string.player_number_key_seek)
                        .sw(R.string.player_chapter_notification2);
            }));
        } else if (groupResId == R.string.gtv_settings_player_ui) {
            subs.add(sub(R.string.gtv_sub_buttons, (p, d) -> {
                p.mPlayer.appendPlayerButtonsCategory(d);
                p.mPlayer.appendOKButtonCategory(d);
                p.pick(d, (p2, d2) -> p2.mPlayer.appendMiscCategory(d2))
                        .sw(R.string.player_button_long_click)
                        .sw(R.string.player_speed_button_old_behavior)
                        .sw(R.string.real_channel_icon)
                        .sw(R.string.player_global_focus);
            }));
            subs.add(sub(R.string.gtv_sub_controls, (p, d) -> {
                p.mPlayer.appendUIAutoHideCategory(d);
                p.mPlayer.appendEndingTimeCategory(d);
                p.pick(d, (p2, d2) -> p2.mPlayer.appendMiscCategory(d2))
                        .sw(R.string.player_show_quality_info)
                        .sw(R.string.player_show_quality_info_bitrate)
                        .sw(R.string.player_likes_count)
                        .sw(R.string.player_show_tooltips)
                        .sw(R.string.player_ui_animations)
                        .sw(R.string.player_ui_on_next);
            }));
            subs.add(sub(R.string.gtv_sub_clock, (p, d) -> {
                p.pick(d, (p2, d2) -> p2.mPlayer.appendMiscCategory(d2))
                        .sw(R.string.player_show_clock);
                p.pick(d, (p2, d2) -> p2.mMainUI.appendMiscCategory(d2))
                        .sw(R.string.player_corner_clock)
                        .sw(R.string.player_corner_ending_time);
            }));
            subs.add(sub(R.string.gtv_sub_chat, (p, d) -> p.pick(d, (p2, d2) -> p2.mPlayer.appendMiscCategory(d2))
                    .sw(R.string.place_chat_left)
                    .sw(R.string.place_comments_left)
                    .sw(R.string.dont_resize_video_to_fit_dialog)));
        } else if (groupResId == R.string.gtv_settings_appearance) {
            subs.add(sub(R.string.gtv_sub_theme, (p, d) -> {
                p.mMainUI.appendColorScheme(d);
                p.mMainUI.appendScaleUI(d);
                if (Build.VERSION.SDK_INT > 19) {
                    p.mMainUI.appendVideoGridScale(d);
                }
                p.pick(d, (p2, d2) -> p2.mMainUI.appendMiscCategory(d2))
                        .sw(R.string.fullscreen_mode)
                        .sw(R.string.time_format_24)
                        .sw(R.string.app_corner_clock);
            }));
            subs.add(sub(R.string.gtv_sub_cards, (p, d) -> {
                p.mMainUI.appendCardPreviews(d);
                p.mMainUI.appendCardStyle(d);
                if (Build.VERSION.SDK_INT > 19) {
                    p.mMainUI.appendCardTextScrollSpeed(d);
                }
                p.mMainUI.appendThumbSource(d);
                p.pick(d, (p2, d2) -> p2.mMainUI.appendMiscCategory(d2))
                        .skip(R.string.card_unlocalized_titles); // already in the card style list
            }));
            subs.add(sub(R.string.gtv_sub_menus, (p, d) -> {
                p.mMainUI.appendTopButtonsCategory(d);
                p.mGeneral.appendContextMenuItemsCategory(d);
            }));
        } else if (groupResId == R.string.gtv_settings_content) {
            subs.add(sub(R.string.gtv_sub_sections, (p, d) -> {
                p.mGeneral.appendBootToSection(d);
                p.mGeneral.appendEnabledSections(d);
                p.pick(d, (p2, d2) -> p2.mGeneral.appendMiscCategory(d2))
                        .sw(R.string.remember_position_subscriptions)
                        .sw(R.string.remember_position_pinned);
            }));
            subs.add(sub(R.string.gtv_sub_hide_shorts, (p, d) -> p.pick(d, (p2, d2) -> p2.mGeneral.appendHideContent(d2))
                    .sw(R.string.hide_shorts_everywhere)
                    .sw(R.string.hide_shorts_from_home)
                    .sw(R.string.hide_shorts)
                    .sw(R.string.hide_shorts_from_search)
                    .sw(R.string.hide_shorts_channel)
                    .sw(R.string.hide_shorts_from_history)
                    .sw(R.string.hide_shorts_from_trending)));
            subs.add(sub(R.string.gtv_sub_hide_other, (p, d) -> p.pick(d, (p2, d2) -> p2.mGeneral.appendHideContent(d2))
                    .sw(R.string.hide_watched_from_home)
                    .sw(R.string.hide_watched_from_subscriptions)
                    .sw(R.string.hide_watched_from_notifications)
                    .sw(R.string.hide_watched_from_watch_later)
                    .sw(R.string.hide_streams)
                    .sw(R.string.hide_upcoming)
                    .sw(R.string.hide_upcoming_home)
                    .sw(R.string.hide_upcoming_channel)
                    .sw(R.string.hide_mixes)));
            subs.add(sub(R.string.gtv_sub_channels, (p, d) -> {
                p.mMainUI.appendChannelSortingCategory(d);
                p.pick(d, (p2, d2) -> p2.mMainUI.appendMiscCategory(d2))
                        .sw(R.string.pinned_channel_rows)
                        .sw(R.string.playlists_rows)
                        .sw(R.string.channels_filter)
                        .sw(R.string.channel_search_bar)
                        .sw(R.string.channels_auto_load)
                        .sw(R.string.channels_old_look);
            }));
            subs.add(sub(R.string.header_history, (p, d) -> p.mGeneral.appendHistoryCategory(d)));
        } else if (groupResId == R.string.gtv_settings_remote) {
            subs.add(sub(R.string.gtv_sub_quick_nav, (p, d) -> p.pick(d, (p2, d2) -> p2.mGeneral.appendKeyRemappingCategory(d2))
                    .sw(R.string.player_quick_shorts_skip_alt)
                    .sw(R.string.player_quick_shorts_skip)
                    .sw(R.string.player_quick_skip_videos_alt)
                    .sw(R.string.player_quick_skip_videos)
                    .sw("OK -> " + context.getString(R.string.player_toggle_speed))));
            subs.add(sub(R.string.gtv_sub_keys, (p, d) -> {
                p.pick(d, (p2, d2) -> p2.mGeneral.appendKeyRemappingCategory(d2))
                        .skip(R.string.player_quick_shorts_skip_alt)
                        .skip(R.string.player_quick_shorts_skip)
                        .skip(R.string.player_quick_skip_videos_alt)
                        .skip(R.string.player_quick_skip_videos)
                        .skip("OK -> " + context.getString(R.string.player_toggle_speed))
                        .rest();
            }));
            subs.add(sub(R.string.gtv_sub_exit, (p, d) -> {
                p.mGeneral.appendAppExitCategory(d);
                p.pick(d, (p2, d2) -> p2.mGeneral.appendMiscCategory(d2))
                        .sw(R.string.player_exit_shortcut)
                        .sw(R.string.search_exit_shortcut)
                        .sw(R.string.return_to_launcher)
                        .sw(R.string.select_channel_section)
                        .sw(R.string.disable_ok_long_press);
                // Duplicates of the options above
                p.pick(d, (p2, d2) -> p2.mPlayer.appendMiscCategory(d2)).skip(R.string.player_exit_shortcut);
                p.pick(d, (p2, d2) -> p2.mSearch.appendMiscCategory(d2)).skip(R.string.search_exit_shortcut);
            }));
            subs.add(action(R.string.settings_remote_control, () -> RemoteControlSettingsPresenter.instance(context).show()));
        } else if (groupResId == R.string.settings_search) {
            subs.add(sub(R.string.settings_search, (p, d) -> {
                p.mSearch.appendSpeechRecognizerCategory(d);
                p.pick(d, (p2, d2) -> p2.mSearch.appendMiscCategory(d2))
                        .sw(R.string.instant_voice_search)
                        .sw(R.string.keyboard_auto_show)
                        .sw(R.string.focus_on_search_results)
                        .sw(R.string.typing_corrections)
                        .sw(R.string.disable_search_history)
                        .sw(R.string.disable_popular_searches)
                        .sw(R.string.search_background_playback)
                        .sw(R.string.keyboard_fix)
                        .skip(R.string.search_exit_shortcut); // in Remote > Exit
                p.pick(d, (p2, d2) -> p2.mPlayer.appendMiscCategory(d2)).skip(R.string.search_background_playback);
                if (p.mAllItems == null) {
                    d.setOnFinish(() -> {
                        if (SearchData.instance(p.getContext()).isSearchHistoryDisabled()) {
                            MediaServiceManager.instance().clearSearchHistory();
                        }
                    });
                }
            }));
        } else if (groupResId == R.string.gtv_settings_addons) {
            subs.add(action(R.string.content_block_provider, () -> SponsorBlockSettingsPresenter.instance(context).show()));
            subs.add(action(R.string.dearrow_provider, () -> DeArrowSettingsPresenter.instance(context).show()));
        } else if (groupResId == R.string.gtv_settings_system) {
            subs.add(action(R.string.settings_language_country, () -> LanguageSettingsPresenter.instance(context).show()));
            subs.add(sub(R.string.gtv_sub_security, (p, d) -> p.pick(d, (p2, d2) -> p2.mGeneral.appendMiscCategory(d2))
                    .sw(R.string.protect_settings_with_password)
                    .sw(R.string.enable_master_password)
                    .sw(R.string.child_mode)
                    .skip(R.string.multi_profiles))); // already in Accounts
            subs.add(sub(R.string.gtv_sub_screen, (p, d) -> {
                p.mGeneral.appendScreenDimmingCategory(d);
                p.pick(d, (p2, d2) -> p2.mGeneral.appendMiscCategory(d2))
                        .sw(R.string.disable_screensaver);
            }));
            subs.add(sub(R.string.network_settings, (p, d) -> {
                p.pick(d, (p2, d2) -> p2.mGeneral.appendInternetCensorship(d2)).rest();
                p.pick(d, (p2, d2) -> p2.mPlayer.appendDeveloperCategory(d2))
                        .sw(R.string.prefer_ipv4)
                        .sw(R.string.prefer_google_dns)
                        .sw(R.string.disable_network_error_fixing);
            }));
            subs.add(action(R.string.app_backup_restore, () -> BackupSettingsPresenter.instance(context).show()));
            subs.add(action(R.string.settings_about, () -> {
                if (Helpers.equalsAny(context.getPackageName(), Utils.KNOWN_PACKAGES)) {
                    AboutSettingsPresenter.instance(context).show();
                } else {
                    AboutSimpleSettingsPresenter.instance(context).show();
                }
            }));
        } else if (groupResId == R.string.gtv_settings_advanced) {
            subs.add(sub(R.string.gtv_sub_codecs, (p, d) -> p.pick(d, (p2, d2) -> p2.mPlayer.appendDeveloperCategory(d2))
                    .sw(R.string.unlock_high_bitrate_formats)
                    .sw(R.string.unlock_high_bitrate_audio_formats)
                    .sw(R.string.unlock_all_formats)
                    .sw(R.string.force_legacy_codecs)
                    .sw(R.string.prefer_avc_over_vp9)
                    .sw(R.string.force_sw_codec)
                    .sw(R.string.skip_codec_profile_check)
                    .sw(R.string.tunneled_video_playback)
                    .sw(R.string.alt_presets_behavior)));
            subs.add(sub(R.string.gtv_sub_device_fixes, (p, d) -> p.pick(d, (p2, d2) -> p2.mPlayer.appendDeveloperCategory(d2))
                    .sw(R.string.oculus_quest_fix)
                    .sw(R.string.amlogic_fix)
                    .sw(R.string.sony_frame_drop_fix)
                    .sw(R.string.amazon_frame_drop_fix)
                    .sw(R.string.audio_sync_fix)
                    .sw(R.string.ambilight_ratio_fix)
                    .sw(R.string.disable_vsync)));
            subs.add(sub(R.string.gtv_sub_live, (p, d) -> p.pick(d, (p2, d2) -> p2.mPlayer.appendDeveloperCategory(d2))
                    .sw(R.string.live_stream_fix)
                    .sw(R.string.live_stream_fix_4k)
                    .sw(R.string.disable_stream_buffer)));
            subs.add(sub(R.string.gtv_settings_system, (p, d) -> p.pick(d, (p2, d2) -> p2.mPlayer.appendDeveloperCategory(d2))
                    .sw(R.string.playback_notifications_fix)
                    .sw(R.string.keep_finished_activities)
                    .sw(R.string.disable_channels_service)
                    .sw(R.string.fix_empty_subs_and_channels)
                    .sw(R.string.hide_settings_section)));
        }

        return subs;
    }

    private static Sub sub(int titleResId, Filler filler) {
        return new Sub(titleResId, filler, null);
    }

    private static Sub action(int titleResId, Runnable action) {
        return new Sub(titleResId, null, action);
    }

    private Picker pick(AppDialogPresenter dialog, Filler source) {
        return new Picker(dialog, source);
    }

    private void showGroup(int groupResId) {
        List<Sub> subs = getSubs(groupResId);

        if (groupResId == R.string.gtv_settings_advanced) {
            List<OptionItem> forgotten = findForgottenOptions();
            if (!forgotten.isEmpty()) {
                subs.add(sub(R.string.gtv_sub_other, (p, d) -> {
                    for (OptionItem item : forgotten) {
                        d.appendSingleSwitch(item);
                    }
                }));
            }
        }

        if (subs.size() == 1) {
            showSub(subs.get(0), groupResId);
            return;
        }

        AppDialogPresenter dialog = AppDialogPresenter.instance(getContext());
        for (Sub sub : subs) {
            dialog.appendSingleButton(UiOptionItem.from(getContext().getString(sub.titleResId), option -> showSub(sub, sub.titleResId)));
        }
        dialog.showDialog(getContext().getString(groupResId), this::onDialogFinish);
    }

    private void showSub(Sub sub, int titleResId) {
        if (sub.action != null) {
            sub.action.run();
            return;
        }

        mUsed.clear();
        AppDialogPresenter dialog = AppDialogPresenter.instance(getContext());
        sub.filler.fill(this, dialog);
        dialog.showDialog(getContext().getString(titleResId), this::onDialogFinish);
    }

    /**
     * Runs every group and returns the options of the old lists that no group shows.
     */
    private List<OptionItem> findForgottenOptions() {
        AppDialogPresenter dialog = AppDialogPresenter.instance(getContext());
        mAllItems = new ArrayList<>();
        mUsed.clear();

        for (int groupResId : new int[] {R.string.gtv_settings_playback, R.string.gtv_settings_player_ui, R.string.gtv_settings_appearance,
                R.string.gtv_settings_content, R.string.gtv_settings_remote, R.string.settings_search, R.string.gtv_settings_addons, R.string.gtv_settings_system,
                R.string.gtv_settings_advanced}) {
            for (Sub sub : getSubs(groupResId)) {
                if (sub.filler != null) {
                    sub.filler.fill(this, dialog);
                }
            }
        }
        dialog.takeCategories(); // discard

        List<OptionItem> result = new ArrayList<>();
        Set<String> added = new HashSet<>();
        for (OptionItem item : mAllItems) {
            String title = String.valueOf(item.getTitle());
            if (!mUsed.contains(title) && added.add(title)) {
                Log.w(TAG, "Option not grouped: %s", title);
                result.add(item);
            }
        }

        mAllItems = null;
        mUsed.clear();

        return result;
    }

    private void onDialogFinish() {
        if (sActive != this) {
            return;
        }
        sActive = null;
        mPlayer.mOnFinish.run();
        mGeneral.mOnFinish.run();
        mMainUI.mOnFinish.run();
    }
}
