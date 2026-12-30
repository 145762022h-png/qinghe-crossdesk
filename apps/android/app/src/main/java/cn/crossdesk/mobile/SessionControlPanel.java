package cn.crossdesk.mobile;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import cn.crossdesk.mobile.VirtualMousePreference.Mode;

/** Builds the grouped bottom-sheet pages replacing the legacy flat 20-tile grid. */
final class SessionControlPanel {
    interface Host {
        MobileUi ui();
        SessionControls.Actions actions();
        NativeSession session();
        RemoteVideoView video();
        SharedPreferences inputDefaults();
        RemotePrivacyScreen privacy();
        RemoteNetworkStatistics.Snapshot network();
        RemoteVideoSettings videoSettings();
        String hostPlatform();
        String displayLabel();
        boolean knownHost();
        boolean gameActive();
        boolean mouseVisible();
        boolean relativeMouse();
        boolean muted();
        void openPage(String page, String backPage);
        void closePanel();
        void toggleKeyboard();
        void toggleMouse();
        void toggleViewOnly();
        void toggleGame();
        void editGameControls();
        void toggleNativeTouch();
        void openShortcutManager();
        void showTransfers();
        void refreshInputPage(View prevShackle, boolean wasPinned);
    }

    static final class PrivacyWidgets {
        MobileUi.Icon icon;
        TextView title, detail, feedback, actionButton;
        View card;
        TextView summaryStatus;
    }

    static final class TransferWidgets {
        TextView sendLabel, receiveLabel, transferButton;
    }

    private final Host host;

    SessionControlPanel(Host host) {
        this.host = host;
    }

    void buildControls(LinearLayout body, PrivacyWidgets privacyRefs, TransferWidgets transferRefs) {
        MobileUi ui = host.ui();
        SessionControls.Actions actions = host.actions();
        NativeSession session = host.session();
        boolean viewOnly = session != null && session.isViewOnly();
        RemoteNetworkStatistics.Snapshot net = host.network();

        String deviceName = actions.deviceLabel();
        if (deviceName == null || deviceName.isEmpty()) deviceName = L10n.tr("远程电脑");
        String osLabel = host.hostPlatform().isEmpty() || "unknown".equals(host.hostPlatform())
                ? "" : RemoteShortcuts.platformName(host.hostPlatform()) + " · ";
        String netBrief = net == null || net.report == null ? L10n.tr("已连接")
                : (net.report.mode == 0 ? L10n.tr("直连") : L10n.tr("中继"))
                + (Double.isFinite(net.rtt) && net.rtt >= 0 ? " · " + RemoteNetworkStatistics.latency(net.rtt) : "");

        LinearLayout info = ui.column();
        info.setPadding(ui.dp(4), 0, ui.dp(4), ui.dp(8));
        TextView title = ui.text(deviceName, 15, true);
        title.setSingleLine(true);
        info.addView(title);
        TextView sub = ui.text(osLabel + netBrief, 12, false);
        sub.setTextColor(ui.secondary);
        info.addView(sub);
        body.addView(info);

        // Group 1: Session & Security
        LinearLayout securityCard = groupCard(ui);
        boolean hasPrivacy = host.privacy().desktopAvailable();
        if (hasPrivacy) {
            LinearLayout pRow = ui.row();
            pRow.setPadding(ui.dp(12), ui.dp(11), ui.dp(10), ui.dp(11));
            pRow.setClickable(true);
            pRow.setFocusable(true);
            pRow.setOnClickListener(v -> host.openPage("privacy", "controls"));
            MobileUi.Icon pIcon = ui.icon("eye", ui.ink);
            pRow.addView(pIcon, ui.size(18, 18));
            TextView pLabel = ui.text(L10n.tr("隐私屏"), 14, true);
            pLabel.setPadding(ui.dp(10), 0, 0, 0);
            pRow.addView(pLabel, new LinearLayout.LayoutParams(0, -2, 1));
            TextView pStatus = ui.text("", 12, true);
            pStatus.setPadding(ui.dp(8), ui.dp(3), ui.dp(8), ui.dp(3));
            pRow.addView(pStatus);
            TextView pChev = ui.text(" ›", 18, false);
            pChev.setTextColor(ui.mutedIcon);
            pRow.addView(pChev);
            securityCard.addView(pRow, ui.size(-1, 48));
            privacyRefs.summaryStatus = pStatus;
            privacyRefs.icon = pIcon;
            ui.divider(securityCard);
        }
        if (session != null) {
            LinearLayout vRow = ui.row();
            vRow.setPadding(ui.dp(12), ui.dp(11), ui.dp(12), ui.dp(11));
            vRow.setClickable(true);
            vRow.setFocusable(true);
            vRow.setOnClickListener(v -> host.toggleViewOnly());
            vRow.addView(ui.icon("monitor_eye", viewOnly ? ui.blue : ui.ink), ui.size(18, 18));
            TextView vLabel = ui.text(L10n.tr("仅观看模式"), 14, true);
            vLabel.setPadding(ui.dp(10), 0, 0, 0);
            vRow.addView(vLabel, new LinearLayout.LayoutParams(0, -2, 1));
            TextView vState = ui.text(L10n.tr(viewOnly ? "已开启" : "已关闭"), 12, true);
            vState.setTextColor(viewOnly ? ui.blue : ui.secondary);
            vRow.addView(vState);
            securityCard.addView(vRow, ui.size(-1, 48));
        }
        body.addView(securityCard);
        ui.gap(body, 10);

        // Group 2: Common Office 2-column grid
        TextView officeHead = sectionHeader(ui, L10n.tr("常用办公"));
        body.addView(officeHead);
        ui.gap(body, 6);
        java.util.List<TileSpec> tiles = new java.util.ArrayList<>();
        tiles.add(new TileSpec("displays", host.displayLabel(), false, actions::display));
        tiles.add(new TileSpec("sliders", L10n.tr("画面设置"), false, () -> host.openPage("video", "controls")));
        tiles.add(new TileSpec("audio", L10n.tr(host.muted() ? "声音已静音" : "声音已开启"), !host.muted(), actions::mute));
        if (!viewOnly) {
            if (session != null && session.supportsMicrophone) {
                String micLabel = session.microphoneSharing ? "停止共享麦克风"
                        : session.microphonePending() ? "连接中…" : "共享麦克风";
                tiles.add(new TileSpec("microphone", L10n.tr(micLabel), session.microphoneSharing, actions::toggleMicrophone));
            }
            tiles.add(new TileSpec("clipboard", L10n.tr("剪贴板"),
                    session != null && session.clipboardSync.enabled(), actions::clipboard));
            int fileCount = session == null ? 0 : session.files.size();
            tiles.add(new TileSpec("folder", fileCount > 0 ? L10n.tr("文件传输") + " (" + fileCount + ")" : L10n.tr("文件传输"),
                    false, () -> host.openPage("files", "controls")));
        }
        addTileGrid(ui, body, tiles);
        ui.gap(body, 10);

        // Group 3: Navigation list
        LinearLayout navCard = groupCard(ui);
        if (!viewOnly) {
            addNavRow(ui, navCard, "mouse", L10n.tr("输入与鼠标设置"), "", () -> host.openPage("input", "controls"));
            ui.divider(navCard);
            addNavRow(ui, navCard, "keyboard", L10n.tr("快捷键管理"), "", host::openShortcutManager);
            ui.divider(navCard);
        }
        addNavRow(ui, navCard, "chart", L10n.tr("网络详情"), netBrief, () -> host.openPage("network", "controls"));
        body.addView(navCard);

        // Group 4: Advanced (collapsed / low-frequency)
        if (!viewOnly) {
            ui.gap(body, 10);
            body.addView(sectionHeader(ui, L10n.tr("高级功能")));
            ui.gap(body, 6);
            LinearLayout advCard = groupCard(ui);
            addNavRow(ui, advCard, "gamepad", L10n.tr(host.gameActive() ? "退出游戏模式" : "游戏模式"),
                    host.gameActive() ? L10n.tr("开启") : "", host::toggleGame);
            if (host.gameActive()) {
                ui.divider(advCard);
                addNavRow(ui, advCard, "settings", L10n.tr("编辑游戏按键"), "", host::editGameControls);
            }
            body.addView(advCard);
        }

        // Inline transfer status summary
        transferRefs.sendLabel = ui.text("", 11, false);
        transferRefs.sendLabel.setTextColor(ui.secondary);
        transferRefs.sendLabel.setPadding(ui.dp(4), ui.dp(6), ui.dp(4), 0);
        transferRefs.sendLabel.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(transferRefs.sendLabel);
        transferRefs.receiveLabel = ui.text("", 11, false);
        transferRefs.receiveLabel.setTextColor(ui.secondary);
        transferRefs.receiveLabel.setPadding(ui.dp(4), ui.dp(2), ui.dp(4), 0);
        transferRefs.receiveLabel.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(transferRefs.receiveLabel);
        transferRefs.transferButton = ui.action("", ui.blue, host::showTransfers);
        transferRefs.transferButton.setTextSize(13);
        body.addView(transferRefs.transferButton);
    }

    View buildInput(LinearLayout body) {
        MobileUi ui = host.ui();
        SessionControls.Actions actions = host.actions();
        NativeSession session = host.session();
        RemoteVideoView video = host.video();
        SharedPreferences defaults = host.inputDefaults();
        VirtualMousePreference mouse = new VirtualMousePreference(defaults);
        Mode mode = defaults == null ? Mode.MANUAL : mouse.mode();
        boolean pinned = mode == Mode.PINNED;
        boolean follows = mode == Mode.FOLLOW;
        boolean inverted = defaults != null && defaults.getBoolean(VirtualMousePreference.INVERT_WHEEL_KEY, false);

        body.addView(sectionHeader(ui, L10n.tr("指针与触控")));
        ui.gap(body, 6);
        java.util.List<TileSpec> pointerTiles = new java.util.ArrayList<>();
        pointerTiles.add(new TileSpec("mouse", L10n.tr(host.mouseVisible() ? "隐藏虚拟鼠标" : "显示虚拟鼠标"),
                host.mouseVisible(), host::toggleMouse));
        if (video != null && !video.nativeTouchEnabled() && !video.pointerPinned() && !host.gameActive()) {
            pointerTiles.add(new TileSpec("mouse", L10n.tr(host.relativeMouse() ? "相对鼠标" : "绝对鼠标"),
                    false, actions::mouse));
        }
        if (session != null && session.supportsNativeTouch()) {
            boolean nativeTouch = video != null && video.nativeTouchEnabled();
            pointerTiles.add(new TileSpec("mouse", L10n.tr("原生触控"), nativeTouch, host::toggleNativeTouch));
        }
        addTileGrid(ui, body, pointerTiles);

        View shackleRef = null;
        if (!host.gameActive() && video != null) {
            ui.gap(body, 10);
            body.addView(sectionHeader(ui, L10n.tr("虚拟鼠标行为")));
            ui.gap(body, 6);
            LinearLayout row = ui.row();

            FrameLayout pinTile = new FrameLayout(ui.context);
            LinearLayout pinContent = ui.column();
            pinContent.setGravity(Gravity.CENTER);
            pinContent.setBackground(ui.background(pinned ? ui.accentSurface : ui.control, 10));
            FrameLayout lockIcon = new FrameLayout(ui.context);
            MobileUi.Icon lockBody = ui.icon("cursor_lock", pinned ? ui.blue : ui.ink);
            lockIcon.addView(lockBody);
            View shackle = ui.icon("cursor_shackle", pinned ? ui.blue : ui.ink);
            shackle.setPivotX(ui.dp(19) * 18.5f / 24);
            shackle.setRotationY(pinned ? 0 : 180);
            lockIcon.addView(shackle);
            shackleRef = shackle;
            pinContent.addView(lockIcon, ui.size(19, 19));
            ui.gap(pinContent, 4);
            TextView pinText = ui.text(L10n.tr("固定指针"), 11, true);
            pinText.setTextColor(pinned ? ui.blue : ui.ink);
            pinContent.addView(pinText);
            pinTile.addView(pinContent, new FrameLayout.LayoutParams(-1, ui.dp(54)));
            pinTile.setClickable(true);
            pinTile.setFocusable(true);
            final View capturedShackle = shackle;
            pinTile.setOnClickListener(v -> {
                video.setFixedMousePointer(!pinned);
                mouse.setMode(pinned ? Mode.MANUAL : Mode.PINNED);
                host.refreshInputPage(capturedShackle, pinned);
            });
            LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, ui.dp(54), 1);
            row.addView(pinTile, lp1);

            LinearLayout followTile = makeTile(ui, "cursor_follow", L10n.tr("跟随指针"), follows, () -> {
                Mode next = follows ? Mode.MANUAL : Mode.FOLLOW;
                video.setMouseBarMode(next);
                mouse.setMode(next);
                host.openPage("input", "controls");
            });
            LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, ui.dp(54), 1);
            lp2.setMarginStart(ui.dp(8));
            row.addView(followTile, lp2);
            body.addView(row);

            ui.gap(body, 8);
            LinearLayout wheelCard = groupCard(ui);
            addNavRow(ui, wheelCard, "invert_wheel", L10n.tr("翻转滚轮方向"),
                    L10n.tr(inverted ? "已开启" : "已关闭"), () -> {
                        video.setInvertWheel(!inverted);
                        if (defaults != null) {
                            defaults.edit().putBoolean(VirtualMousePreference.INVERT_WHEEL_KEY, !inverted).apply();
                        }
                        host.openPage("input", "controls");
                    });
            body.addView(wheelCard);
        }

        ui.gap(body, 10);
        body.addView(sectionHeader(ui, L10n.tr("键盘与映射")));
        ui.gap(body, 6);
        LinearLayout keyCard = groupCard(ui);
        if (host.knownHost() && !host.gameActive()) {
            addNavRow(ui, keyCard, "keyboard", L10n.tr("按键映射"), "", () -> {
                host.closePanel();
                actions.releasePhysicalKeys();
                actions.keyboardMapping();
            });
            ui.divider(keyCard);
        }
        addNavRow(ui, keyCard, "keyboard", L10n.tr("管理常用快捷键"), "", host::openShortcutManager);
        body.addView(keyCard);
        return shackleRef;
    }

    void buildPrivacy(LinearLayout body, PrivacyWidgets refs) {
        MobileUi ui = host.ui();
        LinearLayout card = groupCard(ui);
        card.setPadding(ui.dp(16), ui.dp(18), ui.dp(16), ui.dp(16));
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        refs.card = card;

        refs.icon = ui.icon("eye", ui.ink);
        card.addView(refs.icon, ui.size(34, 34));
        ui.gap(card, 10);
        refs.title = ui.text("", 17, true);
        refs.title.setGravity(Gravity.CENTER);
        card.addView(refs.title);
        ui.gap(card, 6);
        refs.detail = ui.text("", 13, false);
        refs.detail.setTextColor(ui.secondary);
        refs.detail.setGravity(Gravity.CENTER);
        refs.detail.setLineSpacing(ui.dp(2), 1f);
        card.addView(refs.detail);
        ui.gap(card, 8);
        refs.feedback = ui.text("", 12, false);
        refs.feedback.setTextColor(ui.secondary);
        refs.feedback.setGravity(Gravity.CENTER);
        refs.feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        card.addView(refs.feedback);
        body.addView(card);

        ui.gap(body, 12);
        refs.actionButton = ui.action("", Color.WHITE, () -> onPrivacyAction(ui));
        refs.actionButton.setMinHeight(ui.dp(44));
        refs.actionButton.setTextSize(14);
        body.addView(refs.actionButton, ui.size(-1, 44));
    }

    void onPrivacyAction(MobileUi ui) {
        NativeSession session = host.session();
        if (session == null || session.isViewOnly()) return;
        RemotePrivacyScreen ps = host.privacy();
        long now = android.os.SystemClock.elapsedRealtime();
        if (ps.unlockNotice) {
            if (ps.canLock(now)) host.actions().lockPrivacy();
            return;
        }
        if (!ps.canToggle(now)) return;
        if (ps.active()) {
            new AlertDialog.Builder(ui.context)
                    .setTitle(L10n.tr("关闭隐私屏？"))
                    .setMessage(L10n.tr("关闭后，办公室电脑前的人可能看到你正在查看的文件和操作内容。"))
                    .setNegativeButton(L10n.tr("保持开启"), null)
                    .setPositiveButton(L10n.tr("确认关闭"), (d, w) -> host.actions().setPrivacy(false))
                    .show();
        } else {
            host.actions().setPrivacy(true);
        }
    }

    private static final RemoteVideoSettings.Values[] PRESETS = {
            new RemoteVideoSettings.Values(0, 30, 0), new RemoteVideoSettings.Values(2, 30, 1),
            new RemoteVideoSettings.Values(2, 60, 2)
    };
    private final TextView[] presetButtons = new TextView[PRESETS.length];

    void buildVideoPresets(LinearLayout body) {
        MobileUi ui = host.ui();
        body.addView(sectionHeader(ui, L10n.tr("办公画质预设（不改动远端分辨率）")));
        ui.gap(body, 6);
        LinearLayout presets = ui.row();
        String[] names = {L10n.tr("流畅"), L10n.tr("高清办公"), L10n.tr("高刷")};
        for (int i = 0; i < PRESETS.length; i++) {
            RemoteVideoSettings.Values preset = PRESETS[i];
            TextView btn = ui.action(names[i], ui.ink,
                    () -> host.actions().videoPreset(preset.quality, preset.frameRate));
            btn.setMaxLines(1);
            btn.setAutoSizeTextTypeUniformWithConfiguration(10, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            btn.setMinHeight(ui.dp(36));
            btn.setContentDescription(names[i] + " · " + preset.frameRate + " fps");
            presetButtons[i] = btn;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(36), 1);
            if (i > 0) lp.setMarginStart(ui.dp(6));
            presets.addView(btn, lp);
        }
        body.addView(presets);
        ui.gap(body, 12);
    }

    void clearVideoPresets() { java.util.Arrays.fill(presetButtons, null); }

    void renderVideoPresets() {
        MobileUi ui = host.ui();
        RemoteVideoSettings vs = host.videoSettings();
        for (int i = 0; i < PRESETS.length; i++) {
            TextView btn = presetButtons[i];
            if (btn == null) continue;
            RemoteVideoSettings.Values preset = PRESETS[i];
            boolean selected = vs.supported && vs.selection.quality == preset.quality
                    && vs.selection.frameRate == preset.frameRate;
            btn.setSelected(selected);
            btn.setTextColor(selected ? ui.blue : ui.ink);
            GradientDrawable bg = ui.background(selected ? ui.accentSurface : ui.control, 9);
            if (selected) bg.setStroke(Math.max(1, ui.dp(1)), ui.blue);
            btn.setBackground(bg);
            btn.setEnabled(vs.supported && !vs.pending);
            btn.setAlpha(vs.supported ? 1f : 0.45f);
        }
    }

    void buildVideoFooter(LinearLayout body) {
        MobileUi ui = host.ui();
        SessionControls.Actions actions = host.actions();
        ui.gap(body, 12);
        LinearLayout extraCard = groupCard(ui);
        addNavRow(ui, extraCard, "display", L10n.tr("切换显示器"), "", actions::display);
        ui.divider(extraCard);
        boolean rotate = actions.autoRotate();
        addNavRow(ui, extraCard, "rotate", L10n.tr("自动旋转屏幕"),
                L10n.tr(rotate ? "已开启" : "已关闭"), () -> {
                    actions.setAutoRotate(!rotate);
                    host.openPage("video", null);
                });
        ui.divider(extraCard);
        RemoteNetworkStatistics.Snapshot net = host.network();
        String summary = net == null || net.report == null ? L10n.tr("查看网络详情")
                : (net.report.mode == 0 ? L10n.tr("直连") : L10n.tr("中继"))
                + " · " + RemoteNetworkStatistics.latency(net.rtt)
                + " · " + net.fps + " FPS"
                + (net.width > 0 ? " · " + net.resolution() : "");
        addNavRow(ui, extraCard, "chart", L10n.tr("网络详情"), summary, () -> host.openPage("network", "video"));
        body.addView(extraCard);
    }

    void buildFilesActions(LinearLayout menu) {
        MobileUi ui = host.ui();
        SessionControls.Actions actions = host.actions();
        int teal = FileUi.teal(ui);
        int purple = ui.dark ? 0xFFA78BFA : 0xFF6D28D9;
        LinearLayout buttons = ui.row();
        buttons.addView(FileUi.button(ui, "photo", L10n.tr("传照片"), purple,
                FileUi.tint(purple), actions::sendPhoto), new LinearLayout.LayoutParams(0, ui.dp(46), 1));
        buttons.addView(new View(ui.context), ui.size(7, 1));
        buttons.addView(FileUi.button(ui, "upload", L10n.tr("传文件"), ui.blue,
                FileUi.tint(ui.blue), actions::sendFile), new LinearLayout.LayoutParams(0, ui.dp(46), 1));
        buttons.addView(new View(ui.context), ui.size(7, 1));
        buttons.addView(FileUi.button(ui, "display", L10n.tr("远端文件"), teal,
                FileUi.tint(teal), () -> host.openPage("browser", "files")), new LinearLayout.LayoutParams(0, ui.dp(46), 1));
        menu.addView(buttons);
        ui.gap(menu, 8);
    }

    private static final class TileSpec {
        final String icon, label;
        final boolean selected;
        final Runnable click;
        TileSpec(String icon, String label, boolean selected, Runnable click) {
            this.icon = icon; this.label = label; this.selected = selected; this.click = click;
        }
    }

    private void addTileGrid(MobileUi ui, LinearLayout body, java.util.List<TileSpec> tiles) {
        for (int i = 0; i < tiles.size(); i += 2) {
            LinearLayout line = ui.row();
            TileSpec left = tiles.get(i);
            line.addView(makeTile(ui, left.icon, left.label, left.selected, left.click),
                    new LinearLayout.LayoutParams(0, ui.dp(46), 1));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, ui.dp(46), 1);
            rp.setMarginStart(ui.dp(8));
            if (i + 1 < tiles.size()) {
                TileSpec right = tiles.get(i + 1);
                line.addView(makeTile(ui, right.icon, right.label, right.selected, right.click), rp);
            } else {
                line.addView(new View(ui.context), rp);
            }
            body.addView(line);
            if (i + 2 < tiles.size()) ui.gap(body, 8);
        }
    }

    private LinearLayout makeTile(MobileUi ui, String iconName, String label, boolean selected, Runnable click) {
        LinearLayout tile = ui.row();
        tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setPadding(ui.dp(12), 0, ui.dp(10), 0);
        GradientDrawable bg = ui.background(selected ? ui.accentSurface : ui.control, 10);
        if (selected) bg.setStroke(Math.max(1, ui.dp(0.75f)), ui.blue);
        tile.setBackground(bg);
        int fg = selected ? ui.blue : ui.ink;
        tile.addView(ui.icon(iconName, fg), ui.size(17, 17));
        TextView text = ui.text(label, 12, true);
        text.setTextColor(fg);
        text.setSingleLine(true);
        text.setAutoSizeTextTypeUniformWithConfiguration(10, 12, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        text.setPadding(ui.dp(8), 0, 0, 0);
        tile.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        tile.setContentDescription(label);
        tile.setClickable(true);
        tile.setFocusable(true);
        tile.setOnClickListener(v -> click.run());
        return tile;
    }

    private LinearLayout groupCard(MobileUi ui) {
        LinearLayout card = ui.column();
        GradientDrawable bg = ui.background(ui.dark ? 0xFF182231 : 0xFFF5F7FA, 12);
        bg.setStroke(Math.max(1, ui.dp(0.5f)), ui.line);
        card.setBackground(bg);
        return card;
    }

    private TextView sectionHeader(MobileUi ui, String text) {
        TextView header = ui.text(text, 11, true);
        header.setTextColor(ui.secondary);
        header.setPadding(ui.dp(4), 0, ui.dp(4), 0);
        return header;
    }

    private void addNavRow(MobileUi ui, LinearLayout card, String iconName, String title, String value, Runnable click) {
        LinearLayout row = ui.row();
        row.setPadding(ui.dp(12), ui.dp(10), ui.dp(10), ui.dp(10));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> click.run());
        row.addView(ui.icon(iconName, ui.ink), ui.size(17, 17));
        TextView label = ui.text(title, 13, true);
        label.setPadding(ui.dp(10), 0, ui.dp(8), 0);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        if (!value.isEmpty()) {
            TextView detail = ui.text(value, 11, false);
            detail.setTextColor(ui.secondary);
            detail.setSingleLine(true);
            detail.setMaxWidth(ui.dp(150));
            detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(detail);
        }
        TextView chev = ui.text(" ›", 18, false);
        chev.setTextColor(ui.mutedIcon);
        row.addView(chev);
        card.addView(row, ui.size(-1, 44));
    }
}
