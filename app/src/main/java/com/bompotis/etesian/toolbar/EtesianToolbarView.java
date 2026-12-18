/*
 * Copyright The Etesian Authors
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package com.bompotis.etesian.toolbar;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * The N9 toolbar drawn inside the activity's own window, so it is part of the page: it slides,
 * fades and is swiped away with it, and the page's snapshot holds it. Looks and lays out exactly
 * as SystemUI's bar (EtesianBottomBar), which only draws for apps that don't use this library.
 */
final class EtesianToolbarView extends LinearLayout {
    static final int BAR_HEIGHT_DP = 64;
    private static final int BUTTON_DP = 48;
    private static final String TAG = "EtesianToolbar";

    /** Colours for one theme (as SystemUI's). */
    static final class Theme {
        final int top, bottom, edge, highlight, selected, icon, buttonTop, buttonBottom, stroke,
                badge, badgeText;

        Theme(int top, int bottom, int edge, int highlight, int selected, int icon,
                int buttonTop, int buttonBottom, int stroke, int badge, int badgeText) {
            this.top = top; this.bottom = bottom; this.edge = edge; this.highlight = highlight;
            this.selected = selected; this.icon = icon; this.buttonTop = buttonTop;
            this.buttonBottom = buttonBottom; this.stroke = stroke; this.badge = badge;
            this.badgeText = badgeText;
        }
    }

    /** N9: the Store/Calendar toolbar. */
    static final Theme N9_LIGHT = new Theme(0xFFD6D6D8, 0xFFADADB0, 0xFF8E8E90,
            0xFFF4F4F4, 0x66FFFFFF, 0xFF262626, 0xFFF2F2F2, 0xFFCDCDCF, 0xFF9C9C9E,
            0xFFF26B1D, Color.WHITE);
    /** Symbian Belle: charcoal gradient, white glyphs, a soft highlight under the selection. */
    static final Theme BELLE_DARK = new Theme(0xFF3C3D40, 0xFF141416, 0xFF000000,
            0xFF5C5E62, 0x30FFFFFF, Color.WHITE, 0xFF4A4B4F, 0xFF26272A, 0xFF66686C,
            0xFF2A86D8, Color.WHITE);

    private final Paint mFillPaint = new Paint();
    private int mButtonSize;
    /** Drawn as a desktop window's title bar ([bindHeader]), not the phone's bottom bar. */
    private boolean mHeaderMode;
    private Theme mTheme = N9_LIGHT;

    EtesianToolbarView(Context context) {
        super(context);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setWillNotDraw(false);
        // Taps on the bar never fall through to the page under it.
        setClickable(true);
        mButtonSize = dp(BUTTON_DP);
    }

    static int barHeightPx(Context context) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, BAR_HEIGHT_DP,
                context.getResources().getDisplayMetrics());
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    /** Recreates the buttons; [onBack] runs for Back, [listener] gets the items' ids. */
    void bind(Theme theme, boolean back, boolean backRight, List<EtesianToolbar.Item> items,
            EtesianToolbar.Listener listener, Runnable onBack) {
        mTheme = theme;
        removeAllViews();
        invalidate();
        // Bound while the window is mid-layout (a page opened over another app's bar), the new
        // buttons' layout request was dropped: the bar stayed, empty (Gallery, 2026-11-19). Lay
        // it out again once this pass is over, and say what it holds.
        post(() -> {
            requestLayout();
            invalidate();
            Log.i(TAG, "bound " + getChildCount() + " cells, " + getWidth() + "x" + getHeight()
                    + (getChildCount() > 0 ? ", first " + getChildAt(0).getWidth() : ""));
        });
        final View backButton = back ? backButton(onBack) : null;
        final List<View> all = new ArrayList<>();
        if (backButton != null && !backRight) all.add(backButton);
        boolean tabs = false;
        for (EtesianToolbar.Item item : items) {
            tabs |= item.mTab;
            final View b = cell(item, listener);
            if (item.mTab) { all.add(b); continue; }
            all.add(b);
        }
        if (backButton != null && backRight) all.add(backButton);
        if (tabs) {
            for (View v : all) addView(v, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
            return;
        }
        // N9 (measured, 480 px wide): the first and last button centres sit 44 px from the
        // edges whatever the count, the others evenly between them; a lone one sits at its side
        // (Back on its side, an app item by its alignment, default end).
        // Measured in portrait: scale by the short side, or landscape pushed the end buttons ~200 px in.
        final DisplayMetrics dm = getResources().getDisplayMetrics();
        final int cell = Math.round(Math.min(dm.widthPixels, dm.heightPixels) * 88f / 480f);
        if (all.size() == 1) {
            final View only = all.get(0);
            final boolean start = only == backButton ? !backRight
                    : items.size() == 1 && items.get(0).mStart;
            if (start) addView(only, new LayoutParams(cell, LayoutParams.MATCH_PARENT));
            addView(new View(getContext()), new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
            if (!start) addView(only, new LayoutParams(cell, LayoutParams.MATCH_PARENT));
            return;
        }
        for (int i = 0; i < all.size(); i++) {
            if (i > 0) addView(new View(getContext()), new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
            addView(all.get(i), new LayoutParams(cell, LayoutParams.MATCH_PARENT));
        }
    }

    /**
     * The window's title bar on a desktop (etesian-design, The desktop: the app's toolbar is the title bar): Back at
     * the left after the system's app chip, the actions at the right, then a divider before the system's minimise,
     * maximise and close. [padStart]/[padEnd] keep clear of what the system draws there.
     */
    void bindHeader(Theme theme, boolean back, List<EtesianToolbar.Item> items, EtesianToolbar.Listener listener,
            Runnable onBack, int heightPx, int padStart, int padEnd, CharSequence title, int width) {
        bindHeader(theme, back, items, listener, onBack, heightPx, padStart, padEnd, title, width, null);
    }

    /** As above, with the app's own [custom] view (a search field) in the title's place; its presses reach it. */
    void bindHeader(Theme theme, boolean back, List<EtesianToolbar.Item> items, EtesianToolbar.Listener listener,
            Runnable onBack, int heightPx, int padStart, int padEnd, CharSequence title, int width, View custom) {
        mTheme = theme;
        mHeaderMode = true;
        mButtonSize = Math.max(dp(20), heightPx - dp(8));
        removeAllViews();
        setPadding(padStart, 0, padEnd, 0);
        if (back) {
            final View b = backButton(onBack);
            b.setTag(TAG_HIT);
            addView(b, new LayoutParams(heightPx + dp(4), LayoutParams.MATCH_PARENT));
        }
        if (custom != null) {
            if (custom.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) custom.getParent()).removeView(custom);
            custom.setTag(TAG_HIT);
            final LayoutParams lp = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
            lp.topMargin = dp(4);
            lp.bottomMargin = dp(4);
            addView(custom, lp);
        }
        // The title, in the bar's light type; it gives way to the actions when the window is narrow.
        final TextView name = new TextView(getContext());
        name.setText(title);
        name.setTextColor(theme.icon);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setGravity(Gravity.CENTER_VERTICAL);
        name.setPadding(dp(8), 0, dp(8), 0);
        if (custom == null) addView(name, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
        // As many actions as fit after the title, from the first; the rest go into ⋯ (as the web shell's XWindow).
        final int cellW = heightPx + dp(8);
        final int room = width - padStart - padEnd - (back ? heightPx + dp(4) : 0) - dp(140) - dp(9);
        int fit = Math.max(0, room / cellW);
        if (fit < items.size()) fit = Math.max(0, fit - 1);
        for (int i = 0; i < Math.min(fit, items.size()); i++) {
            final View c = cell(items.get(i), listener);
            c.setTag(TAG_HIT);
            addView(c, new LayoutParams(cellW, LayoutParams.MATCH_PARENT));
        }
        if (fit < items.size()) {
            final List<EtesianToolbar.Item> rest = new ArrayList<>(items.subList(fit, items.size()));
            final TextView more = new TextView(getContext());
            more.setText("\u22EF");
            more.setTextColor(theme.icon);
            more.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            more.setGravity(Gravity.CENTER);
            more.setContentDescription("More");
            more.setTag(TAG_HIT);
            more.setOnClickListener(v -> showMore(v, rest, listener));
            addView(more, new LayoutParams(cellW, LayoutParams.MATCH_PARENT));
        }
        if (!items.isEmpty()) {
            final View divider = new View(getContext());
            divider.setBackgroundColor(theme.stroke);
            final LayoutParams lp = new LayoutParams(Math.max(1, dp(1)), heightPx / 2);
            lp.leftMargin = dp(8);
            addView(divider, lp);
        }
        invalidate();
        post(this::requestLayout);
    }

    /** The actions that did not fit in the title bar, as a menu under ⋯. */
    private void showMore(View anchor, List<EtesianToolbar.Item> rest, EtesianToolbar.Listener listener) {
        final android.widget.PopupMenu menu = new android.widget.PopupMenu(getContext(), anchor);
        for (int i = 0; i < rest.size(); i++) {
            final EtesianToolbar.Item it = rest.get(i);
            menu.getMenu().add(0, i, i, it.mLabel).setEnabled(it.mEnabled);
        }
        menu.setOnMenuItemClickListener(mi -> {
            if (listener != null) listener.onItemSelected(rest.get(mi.getItemId()).mId);
            return true;
        });
        menu.show();
    }

    private static final Object TAG_HIT = new Object();
    private final List<Rect> mHits = new ArrayList<>();

    /**
     * In a title bar the system's caption is over the app and takes every press (drag, double click to maximise)
     * except in the areas the app excludes: the buttons. The title stays the window's handle.
     */
    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (!mHeaderMode) return;
        mHits.clear();
        for (int i = 0; i < getChildCount(); i++) {
            final View c = getChildAt(i);
            if (c.getTag() == TAG_HIT) mHits.add(new Rect(c.getLeft(), c.getTop(), c.getRight(), c.getBottom()));
        }
        setSystemGestureExclusionRects(mHits);
    }

    /** An inactive window's title bar fades to half (21-desktop.md). */
    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!mHeaderMode) return;
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).setAlpha(focused ? 1f : 0.5f);
    }

    /** Back: the N9's rounded button. */
    private View backButton(Runnable onBack) {
        final ImageView back = new ImageView(getContext());
        back.setBackground(new SquircleDrawable(new int[] {mTheme.buttonTop, mTheme.buttonBottom},
                Math.max(1, dp(1)), mTheme.stroke, 0));
        back.setImageDrawable(new ArrowDrawable(mTheme.icon));
        back.setContentDescription("Back");
        back.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            onBack.run();
        });
        final FrameLayout cell = new FrameLayout(getContext());
        cell.addView(back, new FrameLayout.LayoutParams(mButtonSize, mButtonSize, Gravity.CENTER));
        return cell;
    }

    /** One item: an icon-only cell; a selected tab is the N9's lighter block. */
    private View cell(EtesianToolbar.Item item, EtesianToolbar.Listener listener) {
        final FrameLayout cell = new FrameLayout(getContext());
        final ImageView icon = new ImageView(getContext());
        Drawable d = null;
        try {
            d = item.mIcon != null ? item.mIcon.loadDrawable(getContext())
                    : getContext().getDrawable(item.mIconRes);
        } catch (RuntimeException e) {
            Log.w(TAG, "Bad toolbar icon for " + item.mId, e);
        }
        icon.setImageDrawable(d);
        if (item.mTint) icon.setImageTintList(ColorStateList.valueOf(mTheme.icon));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setAlpha(item.mEnabled ? 1f : 0.35f);
        // An action is only its squircle (hit and pressed area); a tab is its whole slot.
        final FrameLayout target = item.mTab ? cell : new FrameLayout(getContext());
        if (!item.mTab) {
            cell.addView(target, new FrameLayout.LayoutParams(mButtonSize, mButtonSize, Gravity.CENTER));
            final StateListDrawable press = new StateListDrawable();
            press.addState(new int[] {android.R.attr.state_pressed},
                    new SquircleDrawable(new int[] {mTheme.selected, mTheme.selected}, 0, 0, mButtonSize));
            target.setBackground(press);
        }
        final int iconPx = mHeaderMode ? Math.round(mButtonSize * 0.62f) : dp(30);
        target.addView(icon, new FrameLayout.LayoutParams(iconPx, iconPx, Gravity.CENTER));
        if (!TextUtils.isEmpty(item.mBadge)) {
            final TextView b = new TextView(getContext());
            b.setText(item.mBadge);
            b.setTextColor(mTheme.badgeText);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            b.setGravity(Gravity.CENTER);
            b.setMinWidth(dp(18));
            b.setPadding(dp(5), 0, dp(5), 0);
            final GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(9));
            bg.setColor(mTheme.badge);
            b.setBackground(bg);
            final FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    LayoutParams.WRAP_CONTENT, dp(18), Gravity.CENTER);
            lp.leftMargin = dp(18);
            lp.bottomMargin = dp(18);
            target.addView(b, lp);
        }
        if (item.mTab && item.mSelected) {
            // The selected tab: a lighter full-height cell with square edges (N9 Store).
            cell.setBackground(new ColorDrawable(mTheme.selected));
        }
        target.setContentDescription(item.mLabel);
        // Never colour alone: a screen reader hears which tab is the current one.
        target.setSelected(item.mTab && item.mSelected);
        if (item.mEnabled) {
            target.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                if (listener != null) listener.onItemSelected(item.mId);
            });
        }
        return cell;
    }

    /** The bar's own look, for other surfaces drawn like it (Etesian's Breeze menu). */
    static Drawable buttonDrawable(Context ctx, Theme t, int size) {
        final int line = Math.max(1, (int) ctx.getResources().getDisplayMetrics().density);
        final StateListDrawable d = new StateListDrawable();
        d.addState(new int[] {android.R.attr.state_pressed}, new android.graphics.drawable.LayerDrawable(new Drawable[] {
                new SquircleDrawable(new int[] {t.buttonTop, t.buttonBottom}, line, t.stroke, size),
                new SquircleDrawable(new int[] {t.selected, t.selected}, 0, 0, size)}));
        d.addState(new int[0], new SquircleDrawable(new int[] {t.buttonTop, t.buttonBottom}, line, t.stroke, size));
        return d;
    }

    /** The bar's background: its gradient, a dark edge over a light line at the top. */
    static Drawable barDrawable(Context ctx, Theme t) {
        final int line = Math.max(1, (int) ctx.getResources().getDisplayMetrics().density);
        return new Drawable() {
            private final Paint p = new Paint();
            @Override public void draw(Canvas c) {
                final Rect b = getBounds();
                p.setShader(new LinearGradient(0, b.top, 0, b.bottom, t.top, t.bottom, Shader.TileMode.CLAMP));
                c.drawRect(b, p);
                p.setShader(null);
                p.setColor(t.edge); c.drawRect(b.left, b.top, b.right, b.top + line, p);
                p.setColor(t.highlight); c.drawRect(b.left, b.top + line, b.right, b.top + 2 * line, p);
            }
            @Override public void setAlpha(int a) { p.setAlpha(a); }
            @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    @Override
    protected void onDraw(Canvas canvas) {
        // A vertical gradient, a dark edge over a light line at the top.
        final int line = Math.max(1, dp(1));
        mFillPaint.setShader(new LinearGradient(0, 0, 0, getHeight(), mTheme.top, mTheme.bottom,
                Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, getWidth(), getHeight(), mFillPaint);
        mFillPaint.setShader(null);
        if (mHeaderMode) {
            // A title bar's edge is at its foot, against the page.
            mFillPaint.setColor(mTheme.edge);
            canvas.drawRect(0, getHeight() - line, getWidth(), getHeight(), mFillPaint);
            super.onDraw(canvas);
            return;
        }
        mFillPaint.setColor(mTheme.edge);
        canvas.drawRect(0, 0, getWidth(), line, mFillPaint);
        mFillPaint.setColor(mTheme.highlight);
        canvas.drawRect(0, line, getWidth(), 2 * line, mFillPaint);
        super.onDraw(canvas);
    }

    /** Left arrow, drawn centred in the button. */
    private static final class ArrowDrawable extends Drawable {
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mPath = new Path();

        ArrowDrawable(int color) {
            mPaint.setColor(color);
            mPaint.setStyle(Paint.Style.FILL);
        }

        @Override
        public void draw(Canvas c) {
            float w = getBounds().width(), h = getBounds().height();
            float l = getBounds().left, t = getBounds().top;
            float s = Math.min(w, h);
            float cx = l + w / 2f, cy = t + h / 2f;
            float half = s * 0.22f;
            mPath.reset();
            mPath.moveTo(cx - half, cy);
            mPath.lineTo(cx - half * 0.1f, cy - half * 0.8f);
            mPath.lineTo(cx - half * 0.1f, cy - half * 0.3f);
            mPath.lineTo(cx + half, cy - half * 0.3f);
            mPath.lineTo(cx + half, cy + half * 0.3f);
            mPath.lineTo(cx - half * 0.1f, cy + half * 0.3f);
            mPath.lineTo(cx - half * 0.1f, cy + half * 0.8f);
            mPath.close();
            c.drawPath(mPath, mPaint);
        }

        @Override public void setAlpha(int alpha) { mPaint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { mPaint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /**
     * A button or highlight in the N9 squircle (superellipse, n = 2.8). [size] > 0 centres a
     * square of that size; 0 fills the bounds.
     */
    private static final class SquircleDrawable extends Drawable {
        private static final double N = 2.8;
        private final int[] mColors;
        private final int mStrokeWidth;
        private final int mSize;
        private final Paint mFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mPath = new Path();

        SquircleDrawable(int[] colors, int strokeWidth, int strokeColor, int size) {
            mColors = colors;
            mStrokeWidth = strokeWidth;
            mSize = size;
            mStroke.setStyle(Paint.Style.STROKE);
            mStroke.setStrokeWidth(strokeWidth);
            mStroke.setColor(strokeColor);
        }

        @Override
        protected void onBoundsChange(Rect b) {
            float w = mSize > 0 ? Math.min(mSize, Math.min(b.width(), b.height())) : b.width();
            float h = mSize > 0 ? w : b.height();
            float inset = mStrokeWidth / 2f;
            float rx = w / 2f - inset, ry = h / 2f - inset;
            float cx = b.exactCenterX(), cy = b.exactCenterY();
            mPath.reset();
            final int steps = 64;
            for (int i = 0; i <= steps; i++) {
                double t = 2 * Math.PI * i / steps, c = Math.cos(t), s = Math.sin(t);
                float x = cx + rx * (float) (Math.signum(c) * Math.pow(Math.abs(c), 2 / N));
                float y = cy + ry * (float) (Math.signum(s) * Math.pow(Math.abs(s), 2 / N));
                if (i == 0) mPath.moveTo(x, y); else mPath.lineTo(x, y);
            }
            mPath.close();
            mFill.setShader(new LinearGradient(0, cy - ry, 0, cy + ry, mColors[0], mColors[1],
                    Shader.TileMode.CLAMP));
        }

        @Override
        public void draw(Canvas canvas) {
            canvas.drawPath(mPath, mFill);
            if (mStrokeWidth > 0) canvas.drawPath(mPath, mStroke);
        }

        @Override public void setAlpha(int alpha) { mFill.setAlpha(alpha); mStroke.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { mFill.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
