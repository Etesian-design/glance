/*
 * Copyright The Etesian Authors
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package com.bompotis.etesian.toolbar;

import android.app.Activity;
import android.app.Application;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.drawable.Icon;
import android.os.SystemClock;
import android.content.res.TypedArray;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.WeakHashMap;

/**
 * Puts an activity's own actions on the Etesian (N9) system toolbar at the bottom of the
 * screen, in place of the user's custom buttons, while that activity is in front.
 *
 * <pre>
 * EtesianToolbar.of(activity)
 *         .setBack(false)
 *         .setItems(Arrays.asList(
 *                 EtesianToolbar.Item.action("add", R.drawable.ic_add, "New event"),
 *                 EtesianToolbar.Item.tab("month", R.drawable.ic_month, "Month", true),
 *                 EtesianToolbar.Item.tab("week", R.drawable.ic_week, "Week", false)),
 *                 id -> onToolbarItem(id));
 * </pre>
 *
 * Call it again whenever the items change (e.g. another tab is selected). The bar is drawn in
 * the activity's own window, over the navigation bar inset, so it is part of the page: it comes
 * and goes with the page's own transitions and is in its snapshot. SystemUI is told the page
 * draws its own bar and draws nothing there. If the toolbar is off ({@link #isAvailable}), draw
 * your own bar instead.
 */
public final class EtesianToolbar {

    /** Broadcast to SystemUI: show these items for a task's top activity. */
    public static final String ACTION_SET = "com.bompotis.etesian.toolbar.SET";
    /** Broadcast to SystemUI: the activity no longer provides items. */
    public static final String ACTION_CLEAR = "com.bompotis.etesian.toolbar.CLEAR";

    public static final String EXTRA_TASK = "task";
    public static final String EXTRA_COMPONENT = "component";
    public static final String EXTRA_BACK = "back";
    public static final String EXTRA_ITEMS = "items";
    public static final String EXTRA_CALLBACK = "callback";
    /** Filled into the callback by SystemUI: the id of the tapped item. */
    public static final String EXTRA_ID = "id";

    public static final String KEY_ID = "id";
    public static final String KEY_LABEL = "label";
    public static final String KEY_ICON = "icon";
    public static final String KEY_TAB = "tab";
    public static final String KEY_SELECTED = "selected";
    public static final String KEY_ENABLED = "enabled";
    public static final String KEY_BADGE = "badge";

    private static final String SYSTEMUI = "com.android.systemui";
    private static final WeakHashMap<Activity, EtesianToolbar> sInstances = new WeakHashMap<>();

    /** Receives taps on this toolbar's items. */
    public interface Listener {
        void onItemSelected(String id);
    }

    /** One button: a tab (shown selected or not) or a plain action. */
    public static final class Item {
        final String mId;
        final int mIconRes;
        final Icon mIcon;
        final String mLabel;
        final boolean mTab;
        boolean mSelected;
        boolean mEnabled = true;
        boolean mTint = true;
        String mBadge;
        boolean mStart;

        private Item(String id, int iconRes, Icon icon, String label, boolean tab, boolean selected) {
            mId = id;
            mIconRes = iconRes;
            mIcon = icon;
            mLabel = label;
            mTab = tab;
            mSelected = selected;
        }

        /** A button that runs an action. The icon is drawn monochrome in the bar's colour. */
        public static Item action(String id, int iconRes, String label) {
            return new Item(id, iconRes, null, label, false, false);
        }

        public static Item action(String id, Icon icon, String label) {
            return new Item(id, 0, icon, label, false, false);
        }

        /** One of a set of views; the selected one is drawn as the N9's lighter block. */
        public static Item tab(String id, int iconRes, String label, boolean selected) {
            return new Item(id, iconRes, null, label, true, selected);
        }

        public static Item tab(String id, Icon icon, String label, boolean selected) {
            return new Item(id, 0, icon, label, true, selected);
        }

        public Item setEnabled(boolean enabled) {
            mEnabled = enabled;
            return this;
        }

        /**
         * Whether the icon is drawn monochrome in the bar's colour (the default), or in its own
         * colours (the N9's app icons, like the orange feed icon in Feeds).
         */
        public Item setTinted(boolean tint) {
            mTint = tint;
            return this;
        }

        /** A small count or mark on the button, or null for none. */
        public Item setBadge(String badge) {
            mBadge = badge;
            return this;
        }

        /**
         * Where a lone button sits: left (true) or right (false, the default), by its action.
         * Several buttons always share the bar in equal slots, so this only matters for one.
         */
        public Item setAlignStart(boolean start) {
            mStart = start;
            return this;
        }

        Bundle toBundle(Context context) {
            final Bundle b = new Bundle();
            b.putString("align", mStart ? "start" : "end");
            b.putString(KEY_ID, mId);
            b.putString(KEY_LABEL, mLabel);
            b.putParcelable(KEY_ICON, mIcon != null ? mIcon
                    : Icon.createWithResource(context.getPackageName(), mIconRes));
            b.putBoolean(KEY_TAB, mTab);
            b.putBoolean(KEY_SELECTED, mSelected);
            b.putBoolean(KEY_ENABLED, mEnabled);
            b.putBoolean("tint", mTint);
            b.putString(KEY_BADGE, mBadge);
            return b;
        }
    }

    /**
     * Whether the system toolbar is showing (Etesian's bottom bar on; unset on any other ROM).
     * When it isn't, the app should draw its own bar.
     */
    public static boolean isAvailable(Context context) {
        // A PC always has it: there it is the windows' title bars (the phone's bottom bar setting is off there).
        return Settings.Secure.getInt(context.getContentResolver(), "etesian_bottom_bar", 0) == 1
                || context.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PC);
    }

    /** The bottom bar, not the side strip (which stays SystemUI's, over every app). */
    private boolean inWindow() {
        return isAvailable(mActivity) && Settings.Secure.getInt(mActivity.getContentResolver(),
                "etesian_toolbar_mode", 0) != 1;
    }

    /** The toolbar for [activity] (one per activity). */
    public static EtesianToolbar of(Activity activity) {
        EtesianToolbar t = sInstances.get(activity);
        if (t == null) {
            t = new EtesianToolbar(activity);
            sInstances.put(activity, t);
        }
        return t;
    }

    private final Activity mActivity;
    private final String mClickAction;
    private boolean mBack = true;
    private String mStyle;
    private boolean mHidden;
    private List<Item> mItems;
    private Listener mListener;
    private boolean mRegistered;
    private EtesianToolbarView mView;
    /** The title bar's toolbar, while the activity is a window on a desktop. */
    private EtesianToolbarView mHeader;
    /** The height of the window's title bar (its caption inset); 0 when it has none (full screen, the phone). */
    private int mCaption;
    /** Set by {@link #setShown}: the page slides the bar itself (full screen viewers). */
    private Boolean mShown;
    /** Whether the navigation bar is showing (the page's own full screen hides it). */
    private boolean mNavVisible = true;

    private final BroadcastReceiver mClicks = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            final String id = intent.getStringExtra(EXTRA_ID);
            if (id != null && mListener != null) {
                mListener.onItemSelected(id);
            }
        }
    };

    private EtesianToolbar(Activity activity) {
        mActivity = activity;
        mClickAction = "com.bompotis.etesian.toolbar.CLICK." + activity.getPackageName() + "."
                + System.identityHashCode(activity);
        activity.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityResumed(Activity a) {
                if (mItems != null) send();
            }

            @Override
            public void onActivityDestroyed(Activity a) {
                sInstances.remove(a);
                // SystemUI keeps one bar per task and activity class: when another page of the
                // same class is still open in the task (a settings section over the main page),
                // its bar stays; clearing here would take it away.
                for (java.util.Map.Entry<Activity, EtesianToolbar> e : sInstances.entrySet()) {
                    final Activity o = e.getKey();
                    if (o != a && !o.isDestroyed() && o.getTaskId() == a.getTaskId()
                            && o.getComponentName().equals(a.getComponentName())) {
                        a.unregisterActivityLifecycleCallbacks(this);
                        unregisterClicks();
                        e.getValue().resend();
                        return;
                    }
                }
                clear();
            }

            @Override public void onActivityCreated(Activity a, Bundle b) {}
            @Override public void onActivityStarted(Activity a) {}
            @Override public void onActivityPaused(Activity a) {}
            @Override public void onActivityStopped(Activity a) {}
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
        });
    }

    /** Whether the system Back button is shown with the items (main screens usually omit it). */
    public EtesianToolbar setBack(boolean back) {
        mBack = back;
        if (mItems != null) send();
        return this;
    }

    /** The bar follows the user's theme (the default). */
    public static final int STYLE_DEFAULT = 0;
    /** A black bar whatever the theme, as in the N9's Gallery and other black screens. */
    public static final int STYLE_DARK = 1;
    /** The N9's light grey bar whatever the theme. */
    public static final int STYLE_LIGHT = 2;

    /** Asks for a dark or light bar for this activity (STYLE_*). */
    public EtesianToolbar setStyle(int style) {
        mStyle = style == STYLE_DARK ? "dark" : style == STYLE_LIGHT ? "light" : null;
        if (mItems != null) send();
        return this;
    }

    /**
     * No toolbar at all for this activity, as on the N9's main Settings page (sub pages have
     * one). The app is shown to the bottom edge.
     */
    public EtesianToolbar setHidden(boolean hidden) {
        mHidden = hidden;
        if (mItems != null) send();
        return this;
    }

    private View mHeaderView;

    /**
     * On a desktop, the app's own [view] in the window's title bar where the title is (a search field): it takes the
     * room between the app chip and the actions, and its presses reach it, not the caption. Null puts the title back.
     * On the phone (no title bar) it is not shown: the app keeps it in its own layout.
     */
    public EtesianToolbar setHeaderView(View view) {
        mHeaderView = view;
        mHeaderKey = 0;
        if (mItems != null) send();
        return this;
    }

    /** Shows [items] on the toolbar; [listener] receives taps. */
    public EtesianToolbar setItems(List<Item> items, Listener listener) {
        mItems = new ArrayList<>(items);
        mListener = listener;
        send();
        return this;
    }

    public EtesianToolbar setItems(Listener listener, Item... items) {
        return setItems(Arrays.asList(items), listener);
    }

    private void unregisterClicks() {
        if (mRegistered) {
            try {
                mActivity.unregisterReceiver(mClicks);
            } catch (IllegalArgumentException ignored) {
            }
            mRegistered = false;
        }
    }

    private void resend() {
        if (mItems != null) send();
    }

    /** Hands the toolbar back to the user's own buttons. */
    public void clear() {
        mItems = null;
        showInWindow();
        unregisterClicks();
        mActivity.sendBroadcast(new Intent(ACTION_CLEAR).setPackage(SYSTEMUI)
                .putExtra(EXTRA_TASK, mActivity.getTaskId())
                .putExtra(EXTRA_COMPONENT, mActivity.getComponentName().flattenToString()));
    }

    /** Draws the bar in the activity's window, or removes it when the page has none. */
    private void showInWindow() {
        if (!(mActivity.getWindow().getDecorView() instanceof FrameLayout)) return;
        final FrameLayout decor = (FrameLayout) mActivity.getWindow().getDecorView();
        if (mHidden || mItems == null || !inWindow()) {
            if (mView != null) decor.removeView(mView);
            mView = null;
            removeHeader(decor);
            return;
        }
        showHeader(decor);
        if (mView == null) {
            mView = new EtesianToolbarView(mActivity);
            // Over the decor's own navigation bar background, without a shadow.
            mView.setOutlineProvider(null);
            mView.setTranslationZ(10000f);
            // Exactly the navigation bar inset: SystemUI keeps it the bar's height while this
            // page is in front and drops it under the keyboard, so the bar goes with it.
            mView.setOnApplyWindowInsetsListener((v, dispatched) -> {
                // The window's own insets: a page that isn't edge-to-edge has the navigation bar
                // consumed by the decor before it reaches its children.
                final WindowInsets root = v.getRootWindowInsets();
                final WindowInsets insets = root != null ? root : dispatched;
                // The height even while the page hides the navigation bar (full screen), so the
                // bar can slide out and back in whole.
                final int h = insets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.navigationBars()).bottom;
                final FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
                if (lp.height != h) {
                    lp.height = h;
                    v.setLayoutParams(lp);
                }
                fitBottom(decor);
                mNavVisible = insets.isVisible(WindowInsets.Type.navigationBars());
                applyShown();
                return dispatched;
            });
            decor.addView(mView, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    EtesianToolbarView.barHeightPx(mActivity), Gravity.BOTTOM));
            // The decor pads its children for the navigation bar in some apps (Calendar): the bar
            // then sat a bar's height above the bottom, over an empty strip (2026-11-04).
            decor.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                fitBottom(decor);
                applyShown();
            });
            mView.requestApplyInsets();
        }
        applyShown();
        mView.bind(theme(), mBack, Settings.Secure.getInt(mActivity.getContentResolver(),
                "etesian_toolbar_back_side", 0) == 1, mItems, mListener, this::back);
    }

    /**
     * On a desktop the toolbar is the window's title bar: the caption is made see-through and the items are drawn in
     * it, between the system's app chip and its window buttons. Its height comes from the caption inset, so on the
     * phone (no caption) it stays hidden and the bottom bar shows.
     */
    private void showHeader(FrameLayout decor) {
        if (mHeader == null) {
            mHeader = new EtesianToolbarView(mActivity);
            mHeader.setOutlineProvider(null);
            mHeader.setTranslationZ(10000f);
            mHeader.setVisibility(View.GONE);
            decor.addView(mHeader, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, 0, Gravity.TOP));
            // The caption inset is force-consumed by the window, so it never reaches the views' insets listeners:
            // read it from the window on each layout (opened, resized, maximised).
            decor.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> updateHeader(decor));
        }
        updateHeader(decor);
    }

    private void updateHeader(FrameLayout decor) {
        if (mHeader == null) return;
        final WindowInsets insets = decor.getRootWindowInsets();
        if (insets == null) return;
        final int caption = insets.getInsets(WindowInsets.Type.captionBar()).top;
        if (caption != mCaption) {
            mCaption = caption;
            final FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) mHeader.getLayoutParams();
            lp.height = Math.max(caption, 0);
            mHeader.setLayoutParams(lp);
            captionAppearance(caption > 0);
            applyShown();
        }
        // Into the title bar itself: the decor pads its children for the caption, and a FrameLayout clips them to
        // its padding.
        final FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) mHeader.getLayoutParams();
        if (lp.topMargin != -decor.getPaddingTop()) {
            lp.topMargin = -decor.getPaddingTop();
            mHeader.setLayoutParams(lp);
        }
        if (decor.getPaddingTop() > 0 && decor.getClipToPadding()) decor.setClipToPadding(false);
        bindHeader(insets, decor.getWidth());
    }

    private int mHeaderKey;

    private void bindHeader(WindowInsets insets, int width) {
        if (mHeader == null || mItems == null) return;
        if (mCaption <= 0 || width <= 0) { mHeader.setVisibility(View.GONE); return; }
        // What the system draws in the caption: its app chip at the left, the window buttons at the right.
        int start = 0, end = 0;
        for (android.graphics.Rect r : insets.getBoundingRects(WindowInsets.Type.captionBar())) {
            if (r.centerX() < width / 2) start = Math.max(start, r.right);
            else end = Math.max(end, width - r.left);
        }
        final boolean narrow = isNarrow(width);
        if (narrow != mNarrow) { mNarrow = narrow; applyShown(); }
        final int key = java.util.Objects.hash(System.identityHashCode(mItems), mBack, mCaption, start, end, width,
                System.identityHashCode(mHeaderView));
        if (key != mHeaderKey || mHeader.getVisibility() != View.VISIBLE) {
            mHeaderKey = key;
            // A narrow window takes the phone pattern: Back and the actions on the bottom bar, the title bar keeps
            // the title and the window buttons (the web shell's XWindow, narrowAt 560).
            mHeader.bindHeader(theme(), mBack && !narrow, narrow ? java.util.Collections.emptyList() : mItems,
                    mListener, this::back, mCaption, start, end, title(), width, mHeaderView);
            mHeader.setVisibility(View.VISIBLE);
        }
    }

    private boolean mNarrow;

    private boolean isNarrow(int width) {
        return width < 560 * mActivity.getResources().getDisplayMetrics().density;
    }

    /** The window's title: the page's own, else the app's name. */
    private CharSequence title() {
        CharSequence t = mActivity.getTitle();
        if (t == null || t.length() == 0) t = mActivity.getApplicationInfo().loadLabel(mActivity.getPackageManager());
        return t;
    }

    private void removeHeader(FrameLayout decor) {
        if (mHeader == null) return;
        decor.removeView(mHeader);
        mHeader = null;
        mNarrow = false;
        if (mCaption > 0) captionAppearance(false);
        mCaption = 0;
    }

    /** The caption shows the title bar's own background through it, its buttons in a colour that reads on it. */
    private void captionAppearance(boolean ours) {
        final android.view.WindowInsetsController c = mActivity.getWindow().getInsetsController();
        if (c == null) return;
        final int mask = android.view.WindowInsetsController.APPEARANCE_TRANSPARENT_CAPTION_BAR_BACKGROUND
                | android.view.WindowInsetsController.APPEARANCE_LIGHT_CAPTION_BARS;
        int on = 0;
        if (ours) {
            on = android.view.WindowInsetsController.APPEARANCE_TRANSPARENT_CAPTION_BAR_BACKGROUND;
            if (theme() == EtesianToolbarView.N9_LIGHT) on |= android.view.WindowInsetsController.APPEARANCE_LIGHT_CAPTION_BARS;
        }
        c.setSystemBarsAppearance(on, mask);
    }

    /** Puts the bar on the window's bottom edge, under any padding the decor has. */
    private void fitBottom(FrameLayout decor) {
        if (mView == null) return;
        final FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) mView.getLayoutParams();
        // The bar sits in the decor's bottom padding; a FrameLayout clips its children to its
        // padding, so the bar was there (it took taps) but never drawn (Calendar, 2026-11-19).
        if (decor.getPaddingBottom() > 0 && decor.getClipToPadding()) decor.setClipToPadding(false);
        if (lp.bottomMargin != -decor.getPaddingBottom()) {
            lp.bottomMargin = -decor.getPaddingBottom();
            mView.setLayoutParams(lp);
        }
    }

    /**
     * Slides the bar out of view, down past the bottom edge, or back in, over [durationMs], as
     * the N9's full screen viewers do with their bars (the Gallery: a tap shows the top and
     * bottom bars, the next slides them away). From then on the page decides when it shows;
     * otherwise it shows whenever the navigation bar does.
     */
    public EtesianToolbar setShown(boolean shown, long durationMs) {
        mShown = shown;
        if (mView != null) {
            mView.animate().cancel();
            mSliding = false;
            if (durationMs <= 0 || mView.getHeight() == 0) {
                applyShown();
            } else {
                mSliding = true;
                mView.setVisibility(View.VISIBLE);
                mView.animate().translationY(shown ? 0f : mView.getHeight())
                        .setDuration(durationMs)
                        .withEndAction(() -> {
                            mSliding = false;
                            applyShown();
                        }).start();
            }
        }
        return this;
    }

    private boolean mSliding;

    /**
     * Whether the page is a setup-style one (the setup wizard's design, as Settings' Erase all data, the wizard's
     * Internet page or the updater's restart screen use): it has its own Back at the top and its own buttons at the
     * bottom, so the bar would only repeat them and take space (owner 2026-12-08; it also drew with a black Back cell
     * there).
     */
    private static boolean hasOwnBack(View v) {
        if (v.getVisibility() != View.VISIBLE) return false;
        for (Class<?> k = v.getClass(); k != null && k != Object.class; k = k.getSuperclass()) {
            if (k.getName().equals("com.google.android.setupcompat.PartnerCustomizationLayout")) return true;
        }
        if (v instanceof android.view.ViewGroup) {
            final android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                if (!(g.getChildAt(i) instanceof EtesianToolbarView) && hasOwnBack(g.getChildAt(i))) return true;
            }
        }
        return false;
    }

    /** Puts the bar where it belongs now (not while it slides). */
    private void applyShown() {
        if (mView == null || mSliding) return;
        final boolean show = mView.getLayoutParams().height > 0 && (mCaption <= 0 || mNarrow)
                && (mShown != null ? mShown : mNavVisible)
                && !hasOwnBack(mView.getRootView());
        mView.setTranslationY(show ? 0f : mView.getLayoutParams().height);
        mView.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
    }

    /** The user's bar theme: the dark (Belle) one when chosen in settings, else the N9's light one. */
    private static EtesianToolbarView.Theme userTheme(Context ctx) {
        return Settings.Secure.getInt(ctx.getContentResolver(), "etesian_toolbar_style", 0) == 1
                ? EtesianToolbarView.BELLE_DARK : EtesianToolbarView.N9_LIGHT;
    }

    /** A toolbar button's squircle (with its pressed state), [sizePx] square, in the user's bar theme. */
    public static android.graphics.drawable.Drawable buttonBackground(Context ctx, int sizePx) {
        return EtesianToolbarView.buttonDrawable(ctx, userTheme(ctx), sizePx);
    }

    /** The bar's own background (gradient and top edge), in the user's bar theme. */
    public static android.graphics.drawable.Drawable barBackground(Context ctx) {
        return EtesianToolbarView.barDrawable(ctx, userTheme(ctx));
    }

    /** The colour of the bar's icons, in the user's bar theme. */
    public static int iconColor(Context ctx) {
        return userTheme(ctx).icon;
    }

    /** As [buttonBackground], [barBackground] and [iconColor], in a theme picked by the caller (true: dark). */
    public static android.graphics.drawable.Drawable buttonBackground(Context ctx, int sizePx, boolean dark) {
        return EtesianToolbarView.buttonDrawable(ctx, dark ? EtesianToolbarView.BELLE_DARK : EtesianToolbarView.N9_LIGHT, sizePx);
    }

    public static android.graphics.drawable.Drawable barBackground(Context ctx, boolean dark) {
        return EtesianToolbarView.barDrawable(ctx, dark ? EtesianToolbarView.BELLE_DARK : EtesianToolbarView.N9_LIGHT);
    }

    public static int iconColor(boolean dark) {
        return (dark ? EtesianToolbarView.BELLE_DARK : EtesianToolbarView.N9_LIGHT).icon;
    }

    /** Whether the user's toolbar is the dark (Belle) one. */
    public static boolean userDark(Context ctx) {
        return userTheme(ctx) == EtesianToolbarView.BELLE_DARK;
    }

    /** The app's say, else the user's choice, else the page's theme (a dark page, a dark bar). */
    private EtesianToolbarView.Theme theme() {
        if ("dark".equals(mStyle)) return EtesianToolbarView.BELLE_DARK;
        if ("light".equals(mStyle)) return EtesianToolbarView.N9_LIGHT;
        if (Settings.Secure.getInt(mActivity.getContentResolver(), "etesian_toolbar_style", 0)
                == 1) {
            return EtesianToolbarView.BELLE_DARK;
        }
        final TypedArray a = mActivity.getTheme().obtainStyledAttributes(
                new int[] {android.R.attr.isLightTheme});
        final boolean light = a.getBoolean(0, true);
        a.recycle();
        return light ? EtesianToolbarView.N9_LIGHT : EtesianToolbarView.BELLE_DARK;
    }

    /**
     * Back as the key, into this window's own input pipeline, so the page's back callbacks and animation
     * run as for the system Back. 2026-11-04: Instrumentation.sendKeySync needs INJECT_EVENTS, so in
     * Messaging, Gallery... the button did nothing (SecurityException).
     */
    private void back() {
        final long now = SystemClock.uptimeMillis();
        final Window w = mActivity.getWindow();
        w.injectInputEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0));
        w.injectInputEvent(new KeyEvent(now, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_BACK, 0));
    }

    private void send() {
        showInWindow();
        if (!mRegistered) {
            mActivity.registerReceiver(mClicks, new IntentFilter(mClickAction),
                    Context.RECEIVER_NOT_EXPORTED);
            mRegistered = true;
        }
        final ArrayList<Bundle> items = new ArrayList<>();
        for (Item i : mItems) items.add(i.toBundle(mActivity));
        // Runs as this app when SystemUI sends it, so the receiver needn't be exported.
        final PendingIntent callback = PendingIntent.getBroadcast(mActivity,
                System.identityHashCode(mActivity),
                new Intent(mClickAction).setPackage(mActivity.getPackageName()),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
        mActivity.sendBroadcast(new Intent(ACTION_SET).setPackage(SYSTEMUI)
                .putExtra(EXTRA_TASK, mActivity.getTaskId())
                .putExtra(EXTRA_COMPONENT, mActivity.getComponentName().flattenToString())
                .putExtra(EXTRA_BACK, mBack)
                .putExtra("style", mStyle)
                .putExtra("hidden", mHidden)
                // drawn here, in the page: SystemUI draws nothing and takes no touches for it
                .putExtra("inapp", inWindow())
                .putParcelableArrayListExtra(EXTRA_ITEMS, items)
                .putExtra(EXTRA_CALLBACK, callback));
    }
}
