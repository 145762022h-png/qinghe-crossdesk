package cn.crossdesk.mobile;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;

/** Two rows on phones, one row on wide screens and in short landscape windows. */
@android.annotation.SuppressLint("ViewConstructor")
final class SessionQuickBar extends LinearLayout {
    interface Callbacks {
        void onCollapse();
        void onShortcut(RemoteShortcuts.Item item);
        void onManageShortcuts();
        void onMouseTap();
        void onMouseLongPress();
        void onKeyboardTap();
        void onFilesTap();
        void onVideoTap();
        void onDisplayTap();
        void onDisplayLongPress();
        void onMoreTap();
    }

    private static final int WIDE_THRESHOLD_DP = 600;

    private final MobileUi ui;
    private final RemoteShortcuts shortcuts;
    private final Callbacks callbacks;
    private final OnGenericMotionListener consumeMouse;

    private boolean wideMode, compactLandscape, narrowLabels;
    private int displayCount, selectedDisplay;
    private boolean displaySwitching;
    private LinearLayout mainRow;
    private LinearLayout shortcutRow;
    private HorizontalScrollView shortcutScroll;
    private LinearLayout shortcutStrip;
    private View moreShortcutBtn;
    private View shortcutDivider;
    private LinearLayout bottomRow;
    private FrameLayout collapseBtn;

    private String lastShortcutSignature = "";
    private Boolean lastViewOnly;

    private FrameLayout mouseTab, keyboardTab, filesTab, videoTab, moreTab, displayTab;
    private MobileUi.Icon mouseIcon, keyboardIcon, filesIcon, videoIcon, moreIcon, displayIcon;
    private TextView mouseLabel, keyboardLabel, filesLabel, videoLabel, moreLabel, displayLabel;
    private TextView fileBadge;

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    SessionQuickBar(Context context, MobileUi ui, RemoteShortcuts shortcuts,
                    Callbacks callbacks, OnGenericMotionListener consumeMouse) {
        super(context);
        this.ui = ui;
        this.shortcuts = shortcuts;
        this.callbacks = callbacks;
        this.consumeMouse = consumeMouse;
        setOrientation(VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ui.surface);
        float r = ui.dp(16);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        bg.setStroke(Math.max(1, ui.dp(0.75f)), ui.line);
        setBackground(bg);
        setElevation(ui.dp(8));
        setClickable(true);
        setOnGenericMotionListener(consumeMouse);
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private void attachSwipeCollapse(View target) {
        final int collapseThreshold = ui.dp(24);
        target.setOnTouchListener(new OnTouchListener() {
            float startY;
            boolean collapsed;

            @Override public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startY = event.getRawY();
                        collapsed = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (!collapsed && event.getRawY() - startY > collapseThreshold) {
                            collapsed = true;
                            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                            callbacks.onCollapse();
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!collapsed) v.performClick();
                        return true;
                }
                return false;
            }
        });
    }

    private FrameLayout buildCollapseButton() {
        FrameLayout btn = new FrameLayout(getContext());
        btn.setClickable(true);
        btn.setFocusable(true);
        btn.setContentDescription(L10n.tr("收起控制栏"));
        GradientDrawable bg = ui.background(ui.control, 9);
        bg.setStroke(Math.max(1, ui.dp(0.5f)), ui.line);
        btn.setBackground(bg);
        btn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            callbacks.onCollapse();
        });
        attachSwipeCollapse(btn);
        btn.setOnGenericMotionListener(consumeMouse);
        ImageView brand = new ImageView(getContext());
        brand.setImageResource(R.drawable.mobile_orb_brand);
        brand.setScaleType(ImageView.ScaleType.FIT_CENTER);
        brand.setBackground(ui.background(Color.WHITE, 14));
        brand.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams logo = new FrameLayout.LayoutParams(
                ui.dp(26), ui.dp(26), Gravity.START | Gravity.CENTER_VERTICAL);
        logo.setMarginStart(ui.dp(1));
        btn.addView(brand, logo);
        btn.addView(ui.icon("chevron_down", ui.ink),
                new FrameLayout.LayoutParams(ui.dp(12), ui.dp(12), Gravity.END | Gravity.CENTER_VERTICAL));
        return btn;
    }

    private View buildVerticalDivider(int horizontalMarginDp) {
        View divider = new View(getContext());
        divider.setBackgroundColor(ui.line);
        LayoutParams lp = new LayoutParams(Math.max(1, ui.dp(1)), ui.dp(24));
        lp.gravity = Gravity.CENTER_VERTICAL;
        lp.setMarginStart(ui.dp(horizontalMarginDp));
        lp.setMarginEnd(ui.dp(horizontalMarginDp));
        divider.setLayoutParams(lp);
        return divider;
    }

    private void rebuildLayout() {
        removeAllViews();
        lastShortcutSignature = "";
        lastViewOnly = null;
        mainRow = null;
        shortcutRow = null;
        shortcutDivider = null;
        collapseBtn = null;

        Context context = getContext();
        shortcutScroll = new HorizontalScrollView(context);
        shortcutScroll.setHorizontalScrollBarEnabled(false);
        shortcutStrip = ui.row();
        shortcutStrip.setGravity(Gravity.CENTER_VERTICAL);
        shortcutScroll.addView(shortcutStrip, new FrameLayout.LayoutParams(-2, -1));

        moreShortcutBtn = ui.iconButton("edit_keys", L10n.tr("管理快捷键"), callbacks::onManageShortcuts);
        moreShortcutBtn.setBackground(ui.background(ui.control, 9));

        bottomRow = ui.row();
        bottomRow.setGravity(Gravity.CENTER_VERTICAL);

        if (wideMode) {
            mainRow = ui.row();
            mainRow.setGravity(Gravity.CENTER_VERTICAL);
            int vertical = ui.dp(compactLandscape ? 1 : 4);
            mainRow.setPadding(ui.dp(6), vertical, ui.dp(6), vertical);

            mainRow.addView(shortcutScroll, new LayoutParams(0, ui.dp(36), 1));

            LayoutParams moreParams = ui.size(36, 34);
            moreParams.setMarginStart(ui.dp(6));
            mainRow.addView(moreShortcutBtn, moreParams);

            shortcutDivider = buildVerticalDivider(6);
            mainRow.addView(shortcutDivider);

            mainRow.addView(bottomRow, new LayoutParams(-2, ui.dp(44)));

            mainRow.addView(buildVerticalDivider(4));

            collapseBtn = buildCollapseButton();
            mainRow.addView(collapseBtn, ui.size(40, 36));

            addView(mainRow, new LayoutParams(-1, ui.dp(compactLandscape ? 46 : 52)));
        } else {
            FrameLayout handle = new FrameLayout(context);
            handle.setContentDescription(L10n.tr("收起控制栏"));
            handle.setClickable(true);
            handle.setFocusable(true);
            View pill = new View(context);
            pill.setBackground(ui.background(ui.mutedIcon, 3));
            pill.setAlpha(0.45f);
            handle.addView(pill, new FrameLayout.LayoutParams(ui.dp(38), ui.dp(4), Gravity.CENTER));
            handle.setOnClickListener(v -> callbacks.onCollapse());
            attachSwipeCollapse(handle);
            addView(handle, new LayoutParams(-1, ui.dp(14)));

            shortcutRow = ui.row();
            shortcutRow.setPadding(ui.dp(8), 0, ui.dp(8), ui.dp(2));
            shortcutRow.addView(shortcutScroll, new LayoutParams(0, ui.dp(34), 1));

            LayoutParams moreParams = ui.size(36, 32);
            moreParams.setMarginStart(ui.dp(6));
            shortcutRow.addView(moreShortcutBtn, moreParams);

            collapseBtn = buildCollapseButton();
            LayoutParams collapseParams = ui.size(40, 32);
            collapseParams.setMarginStart(ui.dp(6));
            shortcutRow.addView(collapseBtn, collapseParams);

            addView(shortcutRow, new LayoutParams(-1, ui.dp(38)));

            bottomRow.setPadding(ui.dp(4), 0, ui.dp(4), ui.dp(2));
            addView(bottomRow, new LayoutParams(-1, ui.dp(50)));
        }
    }

    void render(String hostPlatform, boolean viewOnly, boolean mouseVisible,
                String activeMenuPage, int transferCount, int displayCount, int selectedDisplay,
                boolean displaySwitching, boolean compactLandscape, int width) {
        boolean wide = compactLandscape || width >= ui.dp(WIDE_THRESHOLD_DP);
        boolean narrow = !wide && width < ui.dp(350);
        if (bottomRow == null || wideMode != wide || this.compactLandscape != compactLandscape) {
            wideMode = wide;
            this.compactLandscape = compactLandscape;
            rebuildLayout();
        }
        boolean tabsChanged = lastViewOnly == null || lastViewOnly != viewOnly
                || this.displayCount != displayCount || this.selectedDisplay != selectedDisplay
                || this.displaySwitching != displaySwitching || narrowLabels != narrow;
        this.displayCount = displayCount;
        this.selectedDisplay = selectedDisplay;
        this.displaySwitching = displaySwitching;
        narrowLabels = narrow;

        if (wideMode) {
            shortcutScroll.setVisibility(viewOnly ? GONE : VISIBLE);
            moreShortcutBtn.setVisibility(viewOnly ? GONE : VISIBLE);
            if (shortcutDivider != null) shortcutDivider.setVisibility(viewOnly ? GONE : VISIBLE);
            if (mainRow != null) {
                mainRow.setGravity(viewOnly ? Gravity.CENTER : Gravity.CENTER_VERTICAL);
            }
        } else if (shortcutRow != null) {
            shortcutRow.setVisibility(viewOnly ? GONE : VISIBLE);
        }

        if (!viewOnly) renderShortcuts(hostPlatform);

        if (tabsChanged) {
            lastViewOnly = viewOnly;
            buildBottomRow(viewOnly);
        }

        highlight(displayTab, displayIcon, displayLabel, displaySwitching);
        highlight(videoTab, videoIcon, videoLabel, "video".equals(activeMenuPage));
        highlight(moreTab, moreIcon, moreLabel, "controls".equals(activeMenuPage)
                || "privacy".equals(activeMenuPage) || "network".equals(activeMenuPage));
        if (!viewOnly) {
            highlight(mouseTab, mouseIcon, mouseLabel, mouseVisible || "input".equals(activeMenuPage));
            highlight(keyboardTab, keyboardIcon, keyboardLabel, false);
            highlight(filesTab, filesIcon, filesLabel,
                    "files".equals(activeMenuPage) || "browser".equals(activeMenuPage));
            if (fileBadge != null) {
                if (transferCount > 0) {
                    String badge = transferCount > 99 ? "99+" : String.valueOf(transferCount);
                    if (!TextUtils.equals(badge, fileBadge.getText())) fileBadge.setText(badge);
                    fileBadge.setVisibility(VISIBLE);
                } else {
                    fileBadge.setVisibility(GONE);
                }
            }
        }
    }

    private void renderShortcuts(String hostPlatform) {
        List<RemoteShortcuts.Item> pinned = shortcuts.pinned(hostPlatform);
        StringBuilder sig = new StringBuilder(hostPlatform).append(wideMode ? "#w" : "#n");
        for (RemoteShortcuts.Item item : pinned) {
            sig.append('|').append(item.id).append(':').append(item.shortTitle()).append(':').append(item.chord());
        }
        String signature = sig.toString();
        if (TextUtils.equals(lastShortcutSignature, signature)) return;
        lastShortcutSignature = signature;

        shortcutStrip.removeAllViews();
        int keyHeight = wideMode ? 34 : 32;
        int keyMinWidth = wideMode ? 48 : 52;
        for (int i = 0; i < pinned.size(); i++) {
            RemoteShortcuts.Item item = pinned.get(i);
            TextView key = ui.action(item.shortTitle(), ui.ink, () -> {});
            key.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            key.setTextSize(12);
            key.setMinHeight(ui.dp(keyHeight));
            key.setMinWidth(ui.dp(keyMinWidth));
            key.setSingleLine(true);
            key.setPadding(ui.dp(10), 0, ui.dp(10), 0);
            GradientDrawable keyBg = ui.background(ui.control, 9);
            keyBg.setStroke(Math.max(1, ui.dp(0.5f)), ui.line);
            key.setBackground(keyBg);
            key.setContentDescription(item.title() + ", " + item.chord());
            key.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                callbacks.onShortcut(item);
            });
            key.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                callbacks.onManageShortcuts();
                return true;
            });
            LayoutParams lp = new LayoutParams(-2, ui.dp(keyHeight));
            if (i > 0) lp.setMarginStart(ui.dp(6));
            shortcutStrip.addView(key, lp);
        }
        if (pinned.isEmpty()) {
            TextView add = ui.action(L10n.tr("添加快捷键"), ui.secondary, callbacks::onManageShortcuts);
            add.setTextSize(12);
            add.setMinHeight(ui.dp(keyHeight));
            add.setPadding(ui.dp(12), 0, ui.dp(12), 0);
            add.setBackground(ui.background(ui.control, 9));
            shortcutStrip.addView(add, new LayoutParams(-2, ui.dp(keyHeight)));
        }
    }

    void invalidateShortcuts() { lastShortcutSignature = ""; }

    private void buildBottomRow(boolean viewOnly) {
        bottomRow.removeAllViews();
        mouseTab = keyboardTab = filesTab = videoTab = moreTab = displayTab = null;
        mouseIcon = keyboardIcon = filesIcon = videoIcon = moreIcon = displayIcon = null;
        mouseLabel = keyboardLabel = filesLabel = videoLabel = moreLabel = displayLabel = null;
        fileBadge = null;

        if (!viewOnly) {
            Tab ms = addTab("mouse", L10n.tr("鼠标"), callbacks::onMouseTap, callbacks::onMouseLongPress, false);
            mouseTab = ms.frame; mouseIcon = ms.icon; mouseLabel = ms.label;
            Tab kb = addTab("keyboard", L10n.tr("键盘"), callbacks::onKeyboardTap, null, false);
            keyboardTab = kb.frame; keyboardIcon = kb.icon; keyboardLabel = kb.label;
            Tab f = addTab("folder", L10n.tr("文件"), callbacks::onFilesTap, null, true);
            filesTab = f.frame; filesIcon = f.icon; filesLabel = f.label; fileBadge = f.badge;
        }
        if (displayCount > 1) {
            String number = (selectedDisplay + 1) + "/" + displayCount;
            String title = displaySwitching ? L10n.tr("切换中…") : (narrowLabels ? number : L10n.tr("屏") + number);
            Tab d = addTab("displays", title, callbacks::onDisplayTap, callbacks::onDisplayLongPress, false);
            displayTab = d.frame; displayIcon = d.icon; displayLabel = d.label;
            displayTab.setEnabled(!displaySwitching);
            displayTab.setContentDescription(displayDescription(selectedDisplay, displayCount, displaySwitching));
        }
        Tab v = addTab("sliders", L10n.tr("画面"), callbacks::onVideoTap, null, false);
        videoTab = v.frame; videoIcon = v.icon; videoLabel = v.label;
        Tab m = addTab("more_horiz", L10n.tr("更多"), callbacks::onMoreTap, null, false);
        moreTab = m.frame; moreIcon = m.icon; moreLabel = m.label;
        if (viewOnly && !wideMode) {
            LayoutParams cp = ui.size(40, 36);
            cp.setMarginStart(ui.dp(4));
            cp.setMarginEnd(ui.dp(4));
            bottomRow.addView(buildCollapseButton(), cp);
        }
    }

    static String displayDescription(int index, int count, boolean switching) {
        String current = L10n.format("当前屏幕 {0}，共 {1} 个屏幕", index + 1, count);
        if (switching) return current + "，" + L10n.tr("切换中…");
        return current + (count == 2 ? L10n.format("，点击切换至屏幕 {0}，长按选择屏幕", 2 - index)
                : L10n.tr("，点击选择屏幕"));
    }

    private static final class Tab {
        final FrameLayout frame;
        final MobileUi.Icon icon;
        final TextView label;
        final TextView badge;
        Tab(FrameLayout frame, MobileUi.Icon icon, TextView label, TextView badge) {
            this.frame = frame; this.icon = icon; this.label = label; this.badge = badge;
        }
    }

    private Tab addTab(String iconName, String title, Runnable tap, Runnable longPress, boolean withBadge) {
        FrameLayout frame = new FrameLayout(getContext());
        frame.setClickable(true);
        frame.setFocusable(true);
        frame.setContentDescription(title);
        frame.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            tap.run();
        });
        if (longPress != null) {
            frame.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                longPress.run();
                return true;
            });
        }
        LinearLayout content = ui.column();
        content.setGravity(Gravity.CENTER);
        MobileUi.Icon icon = ui.icon(iconName, ui.secondary);
        content.addView(icon, ui.size(wideMode ? 18 : 19, wideMode ? 18 : 19));
        ui.gap(content, wideMode ? 2 : 3);
        TextView label = ui.text(title, 10, true);
        label.setTextColor(ui.secondary);
        label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        label.setMaxLines(1);
        label.setGravity(Gravity.CENTER);
        label.setAutoSizeTextTypeUniformWithConfiguration(8, 10, 1, android.util.TypedValue.COMPLEX_UNIT_DIP);
        content.addView(label, new LayoutParams(-1, ui.dp(15)));
        frame.addView(content, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        TextView badge = null;
        if (withBadge) {
            badge = ui.text("", 9, true);
            badge.setTextColor(Color.WHITE);
            badge.setGravity(Gravity.CENTER);
            badge.setMinWidth(ui.dp(15));
            badge.setPadding(ui.dp(3), 0, ui.dp(3), 0);
            badge.setBackground(ui.background(ui.primaryFill, 8));
            badge.setVisibility(GONE);
            badge.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, ui.dp(15), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            bp.topMargin = ui.dp(2);
            bp.setMarginStart(ui.dp(13));
            frame.addView(badge, bp);
        }
        LayoutParams lp = wideMode
                ? new LayoutParams(ui.dp(48), ui.dp(42))
                : new LayoutParams(0, ui.dp(46), 1);
        lp.setMargins(ui.dp(2), ui.dp(1), ui.dp(2), ui.dp(1));
        bottomRow.addView(frame, lp);
        return new Tab(frame, icon, label, badge);
    }

    private void highlight(FrameLayout frame, MobileUi.Icon icon, TextView label, boolean active) {
        if (frame == null || frame.isSelected() == active) return;
        int color = active ? ui.blue : ui.secondary;
        icon.setColor(color);
        label.setTextColor(color);
        frame.setSelected(active);
        frame.setBackground(active ? ui.background(ui.accentSurface, 10) : null);
    }
}
