package com.liskovsoft.smartyoutubetv2.tv.ui.browse;

import android.graphics.drawable.Drawable;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.FocusFinder;
import android.view.animation.Interpolator;
import androidx.core.view.animation.PathInterpolatorCompat;
import androidx.leanback.widget.BrowseFrameLayout;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.gtv.GtvBlur;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;
import androidx.leanback.app.BrowseSupportFragment;
import androidx.leanback.app.HeadersSupportFragment;
import androidx.leanback.widget.ArrayObjectAdapter;
import androidx.leanback.widget.HeaderItem;
import androidx.leanback.widget.ListRowPresenter;
import androidx.leanback.widget.ObjectAdapter;
import androidx.leanback.widget.PageRow;
import androidx.leanback.widget.Presenter;
import androidx.leanback.widget.PresenterSelector;
import androidx.leanback.widget.TitleHelper;
import androidx.leanback.widget.TitleViewAdapter;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.BrowseSection;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SettingsGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.errors.ErrorFragmentData;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.SearchPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.SplashPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.BrowseView;
import com.liskovsoft.smartyoutubetv2.common.misc.CrashRestorer;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.presenter.IconHeaderItemPresenter;
import com.liskovsoft.smartyoutubetv2.tv.ui.browse.dialog.ErrorDialogFragment;
import com.liskovsoft.smartyoutubetv2.tv.ui.browse.video.MultipleRowsFragment;
import com.liskovsoft.smartyoutubetv2.tv.ui.browse.video.VideoGridFragment;
import com.liskovsoft.smartyoutubetv2.tv.ui.browse.settings.SettingsGridFragment;
import com.liskovsoft.smartyoutubetv2.tv.ui.browse.video.MultiVideoGridFragment;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.browse.NavigateTitleView;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.gtv.GtvHeroView;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.gtv.GtvRailView;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.headers.ExtendedHeadersSupportFragment;
import com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.misc.ProgressBarManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/*
 * Main class to show BrowseFragment with header and rows of videos
 */
public class BrowseFragment extends BrowseSupportFragment implements BrowseView {
    private static final String TAG = BrowseFragment.class.getSimpleName();
    private ArrayObjectAdapter mSectionRowAdapter;
    private BrowsePresenter mBrowsePresenter;
    private Map<Integer, BrowseSection> mSections;
    private BrowseSectionFragmentFactory mSectionFragmentFactory;
    private Handler mHandler;
    private ProgressBarManager mProgressBarManager;
    private boolean mIsFragmentCreated;
    private boolean mFocusOnContent;
    private CrashRestorer mCrashRestorer;
    private GtvHeroView mHeroView;
    private GtvRailView mRailView;
    private View mMenuScrim;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(null);

        if (getContext() == null) {
            return;
        }
        
        mCrashRestorer = new CrashRestorer(getContext(), savedInstanceState);
        com.liskovsoft.smartyoutubetv2.common.misc.MusicHelper.setMainTaskAlive(true);
        mIsFragmentCreated = true;

        mSections = new HashMap<>();
        mHandler = new Handler();
        mBrowsePresenter = BrowsePresenter.instance(getContext());
        // Google TV menu: main sections first, then "Explore"
        BrowsePresenter.setMainSectionsFirst(ModernCardStyle.isEnabled(getContext()));
        mBrowsePresenter.setView(this);
        mProgressBarManager = new ProgressBarManager();

        setupAdapter();
        setupFragmentFactory();
        setupUi();

        enableMainFragmentScaling(false);
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);

        // Called when the activity is paused
        mCrashRestorer.persistHeaderIndex(outState, getSelectedPosition());
        mCrashRestorer.persistVideo(outState, mBrowsePresenter.getCurrentVideo());
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View root = super.onCreateView(inflater, container, savedInstanceState);

        mProgressBarManager.setRootView((ViewGroup) root);

        if (ModernCardStyle.isEnabled(inflater.getContext()) && root instanceof ViewGroup) {
            // Behind the rows
            mHeroView = (GtvHeroView) inflater.inflate(R.layout.gtv_hero, (ViewGroup) root, false);
            ((ViewGroup) root).addView(mHeroView, 0);

            // Icon rail on the left (over the content, under the sections menu)
            mRailView = new GtvRailView(inflater.getContext());
            ((ViewGroup) root).addView(mRailView, 1, new ViewGroup.LayoutParams(
                    getResources().getDimensionPixelSize(R.dimen.gtv_rail_width), ViewGroup.LayoutParams.MATCH_PARENT));

            // The description isn't in the lists, it's loaded when the user stays on a video
            MediaServiceManager.instance().setDescriptionListener((videoId, description) -> {
                if (mHeroView != null) {
                    mHeroView.setDescription(videoId, description);
                }
            });

            setBrowseTransitionListener(new BrowseTransitionListener() {
                @Override
                public void onHeadersTransitionStart(boolean withHeaders) {
                    // The menu opens over the page (frosted glass), the page doesn't move
                    if (withHeaders) {
                        showMenuGlass();
                    } else {
                        hideMenuGlass();
                    }
                }

            });

            // No leanback scene animation (delayed start, accelerating curve): the menu is animated in showMenuGlass/hideMenuGlass
            setOverlayHeaders(true);

            IconHeaderItemPresenter.setRoleProvider(this::getMenuRole);
            IconHeaderItemPresenter.setOnMiniPlayerStateChanged(() -> {
                if (mHandler != null) {
                    mHandler.post(this::updateRail);
                }
            });
        }

        return root;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        if (mRailView != null) {
            setupMenuOverlay(view);
            view.post(this::syncMenuVisibility);
        }

        if (mRailView != null && getTitleView() != null) {
            // Search and account buttons stay next to the rail
            View titleView = getTitleView();
            titleView.setPadding(titleView.getPaddingLeft() + getResources().getDimensionPixelSize(R.dimen.gtv_rail_width),
                    titleView.getPaddingTop(), titleView.getPaddingRight(), titleView.getPaddingBottom());
        }
    }

    /**
     * Google TV: the menu is drawn over the page with a frosted glass background and a dim layer on the page
     */
    private void setupMenuOverlay(View root) {
        ViewGroup browseFrame = root.findViewById(R.id.browse_frame);

        if (browseFrame == null) {
            return;
        }

        // Dim layer between the page and the menu
        mMenuScrim = new View(root.getContext());
        mMenuScrim.setBackgroundColor(Color.argb(0x8C, 0x08, 0x0A, 0x0E));
        mMenuScrim.setAlpha(0);
        mMenuScrim.setVisibility(View.GONE);
        browseFrame.addView(mMenuScrim, 1, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Menu: up goes to search/profile, down comes back to the list (the default sends up to the title)
        if (browseFrame instanceof BrowseFrameLayout) {
            BrowseFrameLayout frame = (BrowseFrameLayout) browseFrame;
            BrowseFrameLayout.OnFocusSearchListener original = frame.getOnFocusSearchListener();
            frame.setOnFocusSearchListener((focused, direction) -> {
                View headers = getHeadersSupportFragment() != null ? getHeadersSupportFragment().getView() : null;
                if (isShowingHeaders() && headers instanceof ViewGroup && isDescendant(headers, focused)
                        && (direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT) && isInMiniPlayer(focused)) {
                    View next = FocusFinder.getInstance().findNextFocus((ViewGroup) headers, focused, direction);
                    if (next != null && androidx.core.view.ViewCompat.isAttachedToWindow(next) && isInMiniPlayer(next)) {
                        return next;
                    }
                    if (direction == View.FOCUS_LEFT) {
                        return focused;
                    }
                }
                if (isShowingHeaders() && headers instanceof ViewGroup && isDescendant(headers, focused)
                        && (direction == View.FOCUS_UP || direction == View.FOCUS_DOWN)) {
                    View next = FocusFinder.getInstance().findNextFocus((ViewGroup) headers, focused, direction);
                    // NOTE: the list may be rebuilt (account switch): never return a detached view
                    if (next != null && androidx.core.view.ViewCompat.isAttachedToWindow(next) && isDescendant(headers, next)) {
                        return next;
                    }
                    if (direction == View.FOCUS_UP) {
                        return focused; // stay in the menu
                    }
                }
                return original != null ? original.onFocusSearch(focused, direction) : null;
            });
        }
    }

    private static boolean isInMiniPlayer(View view) {
        for (View v = view; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
            if (v instanceof com.liskovsoft.smartyoutubetv2.tv.ui.music.GtvSidebarMiniPlayer) {
                return true;
            }
        }
        return false;
    }

    private static boolean isDescendant(View parent, View view) {
        for (View v = view; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
            if (v == parent) {
                return true;
            }
        }
        return false;
    }

    // Material motion: the menu enters decelerating and leaves accelerating, the page dims at the same pace
    private static final int MENU_OPEN_MS = 260;
    private static final int MENU_CLOSE_MS = 190;
    private static final float MENU_SLIDE_DP = 28;
    private static final Interpolator MENU_ENTER = PathInterpolatorCompat.create(0.05f, 0.7f, 0.1f, 1f);
    private static final Interpolator MENU_EXIT = PathInterpolatorCompat.create(0.3f, 0f, 0.8f, 0.15f);

    private void showMenuGlass() {
        mRailView.animate().alpha(0).setStartDelay(0).setDuration(MENU_OPEN_MS / 2).setInterpolator(MENU_ENTER).start();
        IconHeaderItemPresenter.refreshMusicMiniPlayer();
        mHeroView.setTextVisible(false);

        View headers = getHeadersSupportFragment() != null ? getHeadersSupportFragment().getView() : null;
        View page = getView();

        if (headers != null && page != null) {
            headers.animate().cancel();
            headers.setVisibility(View.INVISIBLE);
            updateMenuGlass(headers, page);

            // Slides in from the rail (continues from the current position if it was closing)
            if (headers.getAlpha() >= 1) {
                headers.setAlpha(0);
                headers.setTranslationX(-MENU_SLIDE_DP * getResources().getDisplayMetrics().density);
            }
            headers.setVisibility(View.VISIBLE);
            headers.animate().alpha(1).translationX(0).setDuration(MENU_OPEN_MS).setInterpolator(MENU_ENTER).withLayer().start();
        }

        if (mMenuScrim != null) {
            mMenuScrim.animate().cancel();
            mMenuScrim.setVisibility(View.VISIBLE);
            mMenuScrim.animate().alpha(1).setDuration(MENU_OPEN_MS).setInterpolator(MENU_ENTER).start();
        }
    }

    /**
     * Snapshot of the page under the menu, blurred (the menu itself must be hidden while drawing)
     */
    private void updateMenuGlass(View headers, View page) {
        if (getActivity() == null || getContext() == null) {
            return;
        }
        Drawable windowBackground = getActivity().getWindow().getDecorView().getBackground();
        int panelWidth = getResources().getDimensionPixelSize(R.dimen.lb_browse_headers_width);
        if (headers.getBackground() == null) {
            headers.setBackground(ContextCompat.getDrawable(page.getContext(), R.drawable.gtv_menu_panel_glass));
        }
        GtvBlur.snapshotAsync(page, panelWidth, windowBackground, blurred -> {
            if (blurred == null || !isAdded() || getContext() == null) {
                return;
            }
            BitmapDrawable glass = new BitmapDrawable(getResources(), blurred);
            glass.setFilterBitmap(true);
            Drawable panel = ContextCompat.getDrawable(getContext(), R.drawable.gtv_menu_panel_glass);
            headers.setBackground(new LayerDrawable(new Drawable[] {glass, panel}));
        });
    }

    // The page behind the open menu changes (section browsed in the menu, content and thumbnails loaded)
    private static final int[] MENU_GLASS_REFRESH_MS = {350};
    private final Runnable mRefreshMenuGlass = this::refreshMenuGlass;
    private final Runnable mRefreshMenuGlassLate = this::refreshMenuGlass;

    private void scheduleMenuGlassRefresh() {
        if (mRailView == null || mHandler == null || !isShowingHeaders()) {
            return;
        }

        mHandler.removeCallbacks(mRefreshMenuGlass);
        mHandler.removeCallbacks(mRefreshMenuGlassLate);
        mHandler.postDelayed(mRefreshMenuGlass, MENU_GLASS_REFRESH_MS[0]);
    }

    private void refreshMenuGlass() {
        View headers = getHeadersSupportFragment() != null ? getHeadersSupportFragment().getView() : null;
        View page = getView();

        if (headers == null || page == null || !isShowingHeaders() || isInHeadersTransition()) {
            return;
        }

        // Transparent only while drawing the snapshot. NOTE: not INVISIBLE, that clears the focus of the menu
        // (the focus then went back to the first section)
        float alpha = headers.getAlpha();
        headers.setAlpha(0);
        updateMenuGlass(headers, page);
        headers.setAlpha(alpha);
    }

    private void hideMenuGlass() {
        mRailView.animate().alpha(1).setDuration(MENU_CLOSE_MS).setStartDelay(MENU_CLOSE_MS / 3).setInterpolator(MENU_ENTER).start();
        mHeroView.setTextVisible(true);

        View headers = getHeadersSupportFragment() != null ? getHeadersSupportFragment().getView() : null;

        if (headers != null) {
            headers.animate().cancel();
            headers.animate().alpha(0).translationX(-MENU_SLIDE_DP * getResources().getDisplayMetrics().density)
                    .setDuration(MENU_CLOSE_MS).setInterpolator(MENU_EXIT).withLayer()
                    .withEndAction(() -> {
                        if (!isShowingHeaders()) {
                            headers.setVisibility(View.INVISIBLE);
                            headers.setAlpha(1);
                            headers.setTranslationX(0);
                        }
                    }).start();
        }

        if (mMenuScrim != null) {
            mMenuScrim.animate().cancel();
            mMenuScrim.animate().alpha(0).setDuration(MENU_CLOSE_MS).setInterpolator(MENU_EXIT)
                    .withEndAction(() -> mMenuScrim.setVisibility(View.GONE)).start();
        }
    }

    /**
     * Google TV menu: main sections, "Explore" group, settings at the end
     */
    private int getMenuRole(long headerId) {
        if (mSectionRowAdapter == null) {
            return IconHeaderItemPresenter.ROLE_MAIN;
        }

        if (headerId == MediaGroup.TYPE_SETTINGS) {
            return IconHeaderItemPresenter.ROLE_SETTINGS;
        }

        if (isMainSection(headerId)) {
            return IconHeaderItemPresenter.ROLE_MAIN;
        }

        // The first non main section starts the "Explore" group (the main sections are listed first)
        for (int i = 0; i < mSectionRowAdapter.size(); i++) {
            Object row = mSectionRowAdapter.get(i);
            if (!(row instanceof PageRow)) {
                continue;
            }
            long id = ((PageRow) row).getHeaderItem().getId();
            if (!isMainSection(id) && id != MediaGroup.TYPE_SETTINGS) {
                return id == headerId ? IconHeaderItemPresenter.ROLE_EXPLORE_FIRST : IconHeaderItemPresenter.ROLE_EXPLORE;
            }
        }

        return IconHeaderItemPresenter.ROLE_EXPLORE;
    }

    private String getSectionSubtitle(long id) {
        int resId = id == MediaGroup.TYPE_SUBSCRIPTIONS ? R.string.gtv_section_subscriptions
                : id == MediaGroup.TYPE_HISTORY ? R.string.gtv_section_history
                : id == MediaGroup.TYPE_USER_PLAYLISTS || id == MediaGroup.TYPE_MY_VIDEOS ? R.string.gtv_section_playlists
                : id == MediaGroup.TYPE_SHORTS ? R.string.gtv_section_shorts
                : id == MediaGroup.TYPE_NOTIFICATIONS ? R.string.gtv_section_notifications
                : id == MediaGroup.TYPE_SETTINGS ? R.string.gtv_section_settings
                : 0;
        return resId > 0 ? getString(resId) : null;
    }

    private static boolean isMainSection(long id) {
        return BrowsePresenter.isMainSection(id);
    }

    /**
     * Google TV: search, account and clock stay visible while scrolling the rows
     */
    @Override
    public void showTitle(boolean show) {
        super.showTitle(show);
    }

    @Override
    public void showTitle(int flags) {
        super.showTitle(flags);
    }

    private void updateRail() {
        if (mRailView == null || mSectionRowAdapter == null) {
            return;
        }

        List<GtvRailView.Item> items = new ArrayList<>();

        for (int i = 0; i < mSectionRowAdapter.size(); i++) {
            Object row = mSectionRowAdapter.get(i);
            if (row instanceof PageRow && ((PageRow) row).getHeaderItem() instanceof SectionHeaderItem) {
                SectionHeaderItem header = (SectionHeaderItem) ((PageRow) row).getHeaderItem();
                items.add(new GtvRailView.Item(header.getResId(), header.getIconUrl(), i, false));
                if (header.getId() == MediaGroup.TYPE_MUSIC
                        && com.liskovsoft.smartyoutubetv2.tv.ui.music.GtvSidebarMiniPlayer.isActive(getContext())) {
                    items.add(new GtvRailView.Item(0, null, -1, true));
                }
            }
        }

        mRailView.setItems(items);
        mRailView.setSelectedIndex(getSelectedPosition());
    }

    /**
     * Google TV: the big presentation of the focused video (rows sections only)
     */
    public void onVideoFocused(Video video) {
        if (mHeroView != null && video != null && mHeroView.getVisibility() == View.VISIBLE && !video.belongsToMusic()) {
            mHeroView.setVideo(video);
        }
    }

    private void updateHeroVisibility() {
        if (mHeroView == null || mSectionFragmentFactory == null) {
            return;
        }

        boolean isRows = mSectionFragmentFactory.getCurrentFragment() instanceof MultipleRowsFragment;
        int selectedPos = getSelectedPosition();
        long currentHeaderId = -1;
        if (mSectionRowAdapter != null && selectedPos >= 0 && selectedPos < mSectionRowAdapter.size() && mSectionRowAdapter.get(selectedPos) instanceof PageRow) {
            currentHeaderId = ((PageRow) mSectionRowAdapter.get(selectedPos)).getHeaderItem().getId();
        }
        boolean isMusicSection = currentHeaderId == MediaGroup.TYPE_MUSIC;
        if (isRows) {
            ((MultipleRowsFragment) mSectionFragmentFactory.getCurrentFragment()).setMusicMode(isMusicSection);
        }
        isRows = isRows && !isMusicSection;
        mHeroView.setVisibility(isRows ? View.VISIBLE : View.GONE);
        if (!isRows) {
            mHeroView.stopPreview();
        }
        // rail refreshed on resume / menu open

        // Google TV: title of the grid sections
        Fragment current = mSectionFragmentFactory.getCurrentFragment();
        int position = getSelectedPosition();
        if ((current instanceof VideoGridFragment || current instanceof MultiVideoGridFragment || current instanceof SettingsGridFragment) && mSectionRowAdapter != null
                && position >= 0 && position < mSectionRowAdapter.size()
                && mSectionRowAdapter.get(position) instanceof PageRow
                && ((PageRow) mSectionRowAdapter.get(position)).getHeaderItem() instanceof SectionHeaderItem) {
            SectionHeaderItem header = (SectionHeaderItem) ((PageRow) mSectionRowAdapter.get(position)).getHeaderItem();
            if (current instanceof VideoGridFragment) {
                ((VideoGridFragment) current).setSectionInfo(header.getName(), header.getResId(), getSectionSubtitle(header.getId()));
            } else {
                // The channels count is the subtitle
                if (current instanceof MultiVideoGridFragment) {
                    ((MultiVideoGridFragment) current).setSectionInfo(header.getName(), header.getResId());
                } else if (current instanceof SettingsGridFragment) {
                    ((SettingsGridFragment) current).setSectionInfo(header.getName(), header.getResId(), getSectionSubtitle(header.getId()));
                }
            }
        }

        if (mRailView != null) {
            mRailView.setSelectedIndex(getSelectedPosition());
        }
    }

    @Override
    public void onActivityCreated(Bundle savedInstanceState) {
        super.onActivityCreated(savedInstanceState);

        setupEventListeners();

        prepareEntranceTransition();

        mBrowsePresenter.onViewInitialized();

        // Restore state after crash
        mCrashRestorer.restoreHeader((idx, video) -> {
            selectSection(idx, true);
            selectSectionItem(video);
        });
        mCrashRestorer.restorePlayback();
    }

    @Override
    public HeadersSupportFragment onCreateHeadersSupportFragment() {
        return new ExtendedHeadersSupportFragment();
    }

    private void setupEventListeners() {
        getHeadersSupportFragment().setOnHeaderClickedListener(
                (viewHolder, row) -> {
                    long headerId = row.getHeaderItem().getId();
                    int newPosition = indexOf(headerId);

                    if (getHeadersSupportFragment().getSelectedPosition() != newPosition) {
                        // touch screen support
                        getHeadersSupportFragment().setSelectedPosition(newPosition);
                    } else {
                        // update section when clicked or pressed
                        mBrowsePresenter.onSectionFocused((int) headerId);
                        startHeadersTransitionSafe(false);
                    }
                }
        );

        ((ExtendedHeadersSupportFragment) getHeadersSupportFragment()).setOnHeaderLongPressedListener(
                (viewHolder, row) -> {
                    long headerId = row.getHeaderItem().getId();

                    mBrowsePresenter.onSectionLongPressed((int) headerId);
                }
        );

        setOnSearchClickedListener(view -> SearchPresenter.instance(getContext()).startSearch(null));
    }

    private void setupFragmentFactory() {
        mSectionFragmentFactory = new BrowseSectionFragmentFactory(
                (row) -> {
                    focusOnContentIfNeeded();
                    mBrowsePresenter.onSectionFocused(getSelectedHeaderId());
                    updateHeroVisibility();
                }
        );

        getMainFragmentRegistry().registerFragment(PageRow.class, mSectionFragmentFactory);
    }

    private int indexOf(long headerId) {
        for (int i = 0; i < mSectionRowAdapter.size(); i++) {
            PageRow row = (PageRow) mSectionRowAdapter.get(i);
            HeaderItem header = row.getHeaderItem();
            if (header.getId() == headerId) {
                return i;
            }
        }

        return 0;
    }

    private void setupAdapter() {
        // Map category results from the database to ListRow objects.
        // This Adapter is used to render the MainFragment sidebar labels.
        mSectionRowAdapter = new ArrayObjectAdapter(new ListRowPresenter());
        setAdapter(mSectionRowAdapter);

        // Google TV: the rail mirrors the sections
        mSectionRowAdapter.registerObserver(new ObjectAdapter.DataObserver() {
            @Override
            public void onChanged() {
                mHandler.post(BrowseFragment.this::updateRail);
            }

            @Override
            public void onItemRangeInserted(int positionStart, int itemCount) {
                onChanged();
            }

            @Override
            public void onItemRangeRemoved(int positionStart, int itemCount) {
                onChanged();
            }
        });
    }

    private void setupUi() {
        if (getContext() == null) {
            return;
        }

        setHeadersState(HEADERS_ENABLED);
        setHeadersTransitionOnBackEnabled(true);

        int brandColorRes = Helpers.getThemeAttr(getContext(), R.attr.brandColor);
        int brandAccentColorRes = Helpers.getThemeAttr(getContext(), R.attr.brandAccentColor);

        updateBadge();

        // This title replaces badge in case one is null
        //setTitle(getString(R.string.browse_title));

        // Set fastLane (or headers) background color
        setBrandColor(ContextCompat.getColor(getContext(), brandColorRes));

        // Set search icon color.
        setSearchAffordanceColor(ContextCompat.getColor(getContext(), brandAccentColorRes));

        setHeaderPresenterSelector(new PresenterSelector() {
            private final Map<Integer, Presenter> mPresenterMap = new HashMap<>();

            @Override
            public Presenter getPresenter(Object o) {
                Presenter presenter = mPresenterMap.get(o.hashCode());

                if (presenter == null) {
                    presenter = new IconHeaderItemPresenter(getHeaderResId(o), getIconUrl(o));
                    mPresenterMap.put(o.hashCode(), presenter);
                }

                return presenter;
            }

            private int getHeaderResId(Object o) {
                if (o instanceof PageRow) {
                    return ((SectionHeaderItem) ((PageRow) o).getHeaderItem()).getResId();
                }

                return -1;
            }

            private String getIconUrl(Object o) {
                if (o instanceof PageRow) {
                    return ((SectionHeaderItem) ((PageRow) o).getHeaderItem()).getIconUrl();
                }

                return null;
            }
        });
    }

    private int getSelectedHeaderId() {
        if (getSelectedPosition() >= mSectionRowAdapter.size()) {
            return -1;
        }

        return (int) ((PageRow) mSectionRowAdapter.get(getSelectedPosition())).getHeaderItem().getId();
    }
    
    public void updateErrorIfEmpty(ErrorFragmentData data) {
        mHandler.postDelayed(() -> showErrorIfEmpty(data), 500); // need delay because header may be not updated
    }

    @Override
    public void showError(ErrorFragmentData data) {
        replaceMainFragment(new ErrorDialogFragment(data));
    }

    private void showErrorIfEmpty(ErrorFragmentData data) {
        if (isEmpty()) {
            replaceMainFragment(new ErrorDialogFragment(data));
        }
    }

    private void replaceMainFragment(Fragment fragment) {
        //Object mainFragment = Helpers.getField(this,"mMainFragment");
        Fragment mainFragment = getMainFragment();

        if (mainFragment != null && fragment != null && mainFragment != fragment) {
            Helpers.setField(this, "mMainFragment", fragment);

            FragmentTransaction ft = getChildFragmentManager().beginTransaction();
            ft.replace(R.id.scale_frame, fragment);
            //mFocusOnContent = !isShowingHeaders(); // Fix focus lost when error fragment shown and sidebar is hidden
            mFocusOnContent = hasFocus(); // Maintain focus
            ft.runOnCommit(this::focusOnContentIfNeeded);
            ft.commitAllowingStateLoss(); // FIX: "Can not perform this action after onSaveInstanceState"
        }
    }

    @Override
    public void addSection(int index, BrowseSection section) {
        if (section == null) {
            return;
        }

        if (mSections.get(section.getId()) != null && (index == -1 || indexOf(section.getId()) == index)) {
            return;
        }

        removeSection(section);

        mSections.put(section.getId(), section);
        createHeader(index, section);
    }

    @Override
    public void removeSection(BrowseSection section) {
        if (section == null) {
            return;
        }

        mSections.remove(section.getId());
        removeHeader(section);
    }

    @Override
    public void removeAllSections() {
        mSections.clear();
        mSectionRowAdapter.clear();
    }

    @Override
    public void updateSection(VideoGroup group) {
        restoreMainFragment();

        mSectionFragmentFactory.updateCurrentFragment(group);

        fixInvisibleSearchOrb();
        scheduleMenuGlassRefresh();
    }

    @Override
    public void updateSection(SettingsGroup group) {
        restoreMainFragment();

        mSectionFragmentFactory.updateCurrentFragment(group);
    }

    @Override
    public void selectSection(int index, boolean focusOnContent) {
        if (index >= 0 && mSectionRowAdapter.size() > 0) {
            mFocusOnContent = focusOnContent; // focus after header transition

            // Fix refresh current section
            if (getSelectedPosition() == index) {
                // update section manually
                // headers transition event not fired on the same index
                focusOnContentIfNeeded();
                mBrowsePresenter.onSectionFocused(getSelectedHeaderId());
            }

            // Need select again if current header is removed previously (can't check for it right now)
            // Fallback to the last section if index above size
            setSelectedPosition(index < mSectionRowAdapter.size() ? index : mSectionRowAdapter.size() - 1, false);
        }
    }

    @Override
    public void focusOnContent() {
        startHeadersTransitionSafe(false);
        if (getMainFragment() != null && getMainFragment().getView() != null) {
            getMainFragment().getView().requestFocus();
        }
    }

    /**
     * Usually called after header transition or fragment transaction
     */
    private void focusOnContentIfNeeded() {
        if (mFocusOnContent) {
            focusOnContent();
            mFocusOnContent = false;
        }
    }

    private boolean hasFocus() {
        if (getMainFragment() == null || getMainFragment().getView() == null) {
            return false;
        }

        return getMainFragment().getView().hasFocus();
    }

    @Override
    public void selectSectionItem(int index) {
        if (index >= 0) {
            mSectionFragmentFactory.setCurrentFragmentItemIndex(index);
        }
    }

    @Override
    public void selectSectionItem(Video item) {
        if (item != null) {
            mSectionFragmentFactory.selectCurrentFragmentItem(item);
        }
    }

    /**
     * Fix: IllegalStateException: "Can not perform this action after onSaveInstanceState"
     */
    private void startHeadersTransitionSafe(boolean withHeaders) {
        // Fix: IllegalStateException: "Can not perform this action after onSaveInstanceState"
        if (!Utils.checkActivity(getActivity())) {
            return;
        }

        try {
            startHeadersTransition(withHeaders);
        } catch (IllegalStateException e) {
            // NOP
        }
    }

    /**
     * Restore after the error fragment
     */
    private void restoreMainFragment() {
        Fragment currentFragment = mSectionFragmentFactory.getCurrentFragment();

        if (currentFragment != null) {
            replaceMainFragment(currentFragment);
        }
    }

    private void createHeader(int index, BrowseSection header) {
        HeaderItem headerItem = new SectionHeaderItem(header);

        PageRow pageRow = new PageRow(headerItem);
        if (index == -1 || mSectionRowAdapter.size() < index) {
            mSectionRowAdapter.add(pageRow); // add to the end
        } else {
            mSectionRowAdapter.add(index, pageRow);
        }
    }

    private void removeHeader(BrowseSection header) {
        Object foundHeader = null;

        for (Object item : mSectionRowAdapter.unmodifiableList()) {
            if (((PageRow) item).getHeaderItem().getId() == header.getId()) {
                foundHeader = item;
                break;
            }
        }

        if (foundHeader != null) {
            mSectionRowAdapter.remove(foundHeader);
        }
    }

    @Override
    public void clearSection(BrowseSection section) {
        mSectionFragmentFactory.clearCurrentFragment();
    }

    @Override
    public void onDestroyView() {
        MediaServiceManager.instance().setDescriptionListener(null);
        IconHeaderItemPresenter.setRoleProvider(null);
        IconHeaderItemPresenter.setOnMiniPlayerStateChanged(null);
        mHeroView = null;
        mRailView = null;
        mMenuScrim = null;
        mSectionFragmentFactory.cleanup();

        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        com.liskovsoft.smartyoutubetv2.common.misc.MusicHelper.setMainTaskAlive(false);
        mBrowsePresenter.onViewDestroyed();
    }

    @Override
    public void onPause() {
        super.onPause();

        // The page is left (video opened...): the header preview must not keep the player
        if (mHeroView != null) {
            mHeroView.stopPreview();
        }
        // paused

        if (!mIsFragmentCreated) {
            mBrowsePresenter.onViewPaused();
        }
    }

    @Override
    public void onResume() {
        super.onResume();

        if (!mIsFragmentCreated) {
            mBrowsePresenter.onViewResumed();
        }
        IconHeaderItemPresenter.refreshMusicMiniPlayer();
        if (mHandler != null) {
            mHandler.post(this::updateRail);
        }

        mIsFragmentCreated = false;

        // Back from the player: the closed menu must stay hidden
        if (mHandler != null) {
            mHandler.post(this::syncMenuVisibility);
        }
    }

    /**
     * Google TV: the menu is drawn over the page, so the closed menu has to be hidden explicitly
     * (by default it's moved off screen with a margin that is 0 in this theme)
     */
    private void syncMenuVisibility() {
        if (mRailView == null || getHeadersSupportFragment() == null) {
            return;
        }

        View headers = getHeadersSupportFragment().getView();
        boolean showing = isShowingHeaders();

        if (headers != null) {
            headers.animate().cancel();
            headers.setAlpha(1);
            headers.setTranslationX(0);
            headers.setVisibility(showing ? View.VISIBLE : View.INVISIBLE);
        }

        if (mMenuScrim != null) {
            mMenuScrim.animate().cancel();
            mMenuScrim.setAlpha(showing ? 1 : 0);
            mMenuScrim.setVisibility(showing ? View.VISIBLE : View.GONE);
        }

        mRailView.animate().cancel();
        mRailView.setAlpha(showing ? 0 : 1);
        mHeroView.setTextVisible(!showing);
    }

    /**
     * Fix suddenly invisible search orb<br/>
     * Could happen on topmost category when the page partially scrolled<br/>
     * More info: {@link TitleHelper}
     */
    private void fixInvisibleSearchOrb() {
        if (isShowingTitle() && getTitleView() != null && getTitleView().getVisibility() != View.VISIBLE) {
            getTitleView().setVisibility(View.VISIBLE);
        }
    }

    @Override
    public void showProgressBar(boolean show) {
        Runnable callback;

        if (show) {
            callback = mProgressBarManager::show;
        } else {
            callback = mProgressBarManager::hide;
        }

        // Essential. Need to run on the main thread.
        new Handler(Looper.getMainLooper()).post(callback);
    }

    @Override
    public boolean isProgressBarShowing() {
        return mProgressBarManager.isShowing();
    }

    @Override
    public boolean isEmpty() {
        return mSectionFragmentFactory == null || mSectionFragmentFactory.isEmpty();
    }

    @Override
    public void updateBadge() {
        if (getContext() == null) {
            return;
        }

        SplashPresenter splashPresenter = SplashPresenter.instance(getContext());

        if (splashPresenter == null) {
            return;
        }

        int appLogoRes = Helpers.getThemeAttr(getContext(), R.attr.appLogo);

        Drawable bridgeIcon = Utils.getDrawable(getContext(), splashPresenter.getBridgePackageName(), "app_icon");

        // Top right corner logo
        setBadgeDrawable(bridgeIcon != null ? bridgeIcon : appLogoRes > 0 ? ContextCompat.getDrawable(getContext(), appLogoRes) : null);
    }
}
