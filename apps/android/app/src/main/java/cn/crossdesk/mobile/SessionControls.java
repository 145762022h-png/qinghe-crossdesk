package cn.crossdesk.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import cn.crossdesk.mobile.VirtualMousePreference.Mode;
import static cn.crossdesk.mobile.MobileUi.DANGER_FILL;

/** Session overlay coordinating status pill, docked office shortcut bar, grouped bottom sheets, keyboard, and immersive orb. */
@android.annotation.SuppressLint("ViewConstructor")
final class SessionControls extends FrameLayout implements RemoteVideoView.DesktopMouseControls {
    interface Actions {
        default void keyboardMapping() {}
        void disconnect(); void display(); void quickDisplay(); void clipboard(); void key(int code);
        void chord(int code,int[] modifiers); void shortcut(int code); void text(String value); void mute(); void mouse();
        /** Toggles the virtual mouse bar and saves the choice for later sessions. */
        void virtualMouse();
        boolean autoRotate();
        void setAutoRotate(boolean enabled);
        default boolean layoutTextEnabled() { return false; }
        default boolean textEdit(int deletions,String value){return false;}
        void videoSettings(int field,int value);
        void videoPreset(int quality, int frameRate);
        void retryVideoSettings();
        default void followScreen(boolean enabled) { }
        default void displayResolution(RemoteDisplayResolutions.Mode mode) { }
        default void displayScale(int percent) { }
        default void viewOnlyChanged(boolean viewOnly) { }
        void sendFile();
        default void sendPhoto() { sendFile(); }
        void saveFile(File file); void secureAttention();
        default void releasePhysicalKeys() { }
        default boolean preImeKey(KeyEvent event) { return false; }
        default void toggleMicrophone() { }
        default void togglePrivacy() { }
        default void setPrivacy(boolean enable) { togglePrivacy(); }
        default void lockPrivacy() { }
        default String deviceLabel() { return ""; }
    }

    private final MobileUi ui;
    private final Actions actions;
    private final FrameLayout orb, orbFace;
    private final LinearLayout waiting;
    private final SessionStatusBar statusBar;
    private final SessionQuickBar quickBar;
    private final SessionControlPanel controlPanel;
    private View shield;
    private LinearLayout menu;
    static final String AUTO_KEYBOARD = "autoKeyboard";
    private final RemoteKeyboard keyboard;
    private final IntConsumer keyboardInsetChanged;
    private IntConsumer dockInsetChanged;
    private int lastReportedDockInset = -1;
    private static final String DOCK_COLLAPSED_KEY = "dockCollapsed";
    private VirtualMouseBar mouseBar;
    private boolean regularMouseVisible = true, gameMouseVisible, pictureInPicture;
    private boolean dockCollapsed;
    private ScrollView menuScroll;
    private final ViewTreeObserver.OnGlobalLayoutListener legacyKeyboardLayout=this::legacyKeyboardLayout;
    private void legacyKeyboardLayout(){
        if(android.os.Build.VERSION.SDK_INT>=30)return;
        android.graphics.Rect visible=new android.graphics.Rect();getWindowVisibleDisplayFrame(visible);
        int height=Math.max(0,getRootView().getHeight()-visible.bottom);
        keyboardInsets(height,height>ui.dp(80),0);
    }
    private TextView videoFeedback,resolutionButton,resolutionFeedback;
    private Switch followScreen;
    private ScaleRow scaleRow;
    private RemoteDisplayResolutions resolutions=new RemoteDisplayResolutions();
    private int displayCount, selectedDisplay, resolutionDisplay;
    private boolean displaySwitching;
    private PopupMenu orbMenu;
    private TextView displayNotice;
    private final Runnable hideDisplayNotice = this::clearDisplayFeedback;
    private final View resizeNotice;
    private View menuResizeNotice;
    private RemoteDisplayResolutions.Request resizeRequest;
    private long resizeAfterFrame;
    private final Runnable checkResize = this::checkResizeFrame;
    private final Runnable endResize = this::clearResizeNotice;
    private android.app.AlertDialog resolutionDialog;
    private RemotePrivacyScreen privacy=new RemotePrivacyScreen();
    private final LinearLayout privacyNotice;
    private final TextView privacyNoticeText;
    private TextView viewOnlyNotice;
    private int videoBottom;
    private View pointerShackle;
    private SessionControlPanel.PrivacyWidgets privacyRefs = new SessionControlPanel.PrivacyWidgets();
    private SessionControlPanel.TransferWidgets transferRefs = new SessionControlPanel.TransferWidgets();
    private SessionFileList fileList;
    private RemoteFileList remoteList;

    void closeFileBrowser() {
        if (remoteList != null) closeMenu();
    }

    void fileBrowserChanged(org.json.JSONObject event) {
        if (remoteList != null) remoteList.receive(event);
    }
    private String menuPage="controls", menuBackPage, filesBackPage;
    private String hostPlatform="unknown";
    private RemoteNetworkStatistics.Snapshot network=new RemoteNetworkStatistics().snapshot(0);
    private RemoteVideoSettings settings=new RemoteVideoSettings(1);
    private final java.util.List<SettingRow> settingRows=new java.util.ArrayList<>();
    private TextView[][] trafficCells;
    private LinearLayout[] trafficRows;
    private static final int CONNECTION_MODE = 4, LOCAL_ENDPOINT = 5, REMOTE_ENDPOINT = 6, ENCRYPTION = 7;
    private TextView[] networkDetails;
    private boolean endpointsExpanded;
    private View encryptionLock,encryptionOpen;
    private boolean muted,relative=true;
    private static final String ORB_LEFT = "orbDockedLeft";
    private static final String ORB_FRACTION = "orbVerticalFraction";
    private boolean orbDockedLeft, orbDragging, orbPressed, orbHovered, orbIdle;
    private final Rect desktopBounds = new Rect();
    private float orbDragX, orbDragY, orbFraction = -1;
    private final List<SessionCutout> cutouts = new ArrayList<>();
    private final Runnable hideIdleOrb = () -> setOrbIdle(true);

    // Android dispatches mouse button events separately from the DOWN/UP handled by local controls.
    static final OnGenericMotionListener CONSUME_MOUSE_BUTTONS = (v, event) -> {
        int action = event.getActionMasked();
        return (action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_BUTTON_RELEASE)
                && RemoteVideoView.isMouse(event);
    };

    SessionControls(Context context,MobileUi ui,IntConsumer keyboardInsetChanged,Actions actions){
        super(context);this.ui=ui;this.actions=actions;
        this.keyboardInsetChanged = keyboardInsetChanged;
        keyboard=new RemoteKeyboard(context,ui,actions,this::keyboardChanged);
        addView(keyboard,new LayoutParams(-1,ui.dp(44),Gravity.BOTTOM));

        // This container must remain transparent to remote touch outside its controls.
        waiting=ui.column();waiting.setMinimumWidth(ui.dp(200));waiting.setGravity(Gravity.CENTER);waiting.setPadding(ui.dp(20),ui.dp(20),ui.dp(20),ui.dp(20));waiting.setBackground(sessionStatusBackground());
        ProgressBar progress=new ProgressBar(context);progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));waiting.addView(progress,ui.size(28,28));ui.gap(waiting,12);TextView message=ui.text(L10n.tr("等待远端画面…"),14,false);message.setTextColor(Color.WHITE);message.setGravity(Gravity.CENTER);waiting.addView(message);addView(waiting,new LayoutParams(-2,-2,Gravity.CENTER));
        statusBar = new SessionStatusBar(context, ui,
                () -> openOrToggleSheet("network"),
                () -> openOrToggleSheet("privacy"),
                () -> {
                    if (gameSession != null && (gameSession.microphoneSharing || gameSession.microphonePending())) {
                        actions.toggleMicrophone();
                    }
                },
                actions::quickDisplay, actions::display, CONSUME_MOUSE_BUTTONS);
        LayoutParams statusLayout = new LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        statusLayout.topMargin = ui.dp(6);
        statusLayout.leftMargin = ui.dp(10);
        statusLayout.rightMargin = ui.dp(10);
        statusBar.setVisibility(GONE);
        addView(statusBar, statusLayout);

        resizeNotice = makeResizeNotice();
        LayoutParams resizeLayout = new LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        resizeLayout.setMargins(ui.dp(16), ui.dp(12), ui.dp(16), 0);
        addView(resizeNotice, resizeLayout);
        privacyNotice = ui.row();
        android.graphics.drawable.GradientDrawable noticeBackground = ui.background(0xF224262B, 14);
        noticeBackground.setStroke(ui.dp(1), 0xFF46494F);
        privacyNotice.setBackground(noticeBackground);
        privacyNotice.setPadding(ui.dp(14), 0, 0, 0);
        // Taps on the warning must not reach the remote desktop behind it.
        privacyNotice.setClickable(true);
        privacyNotice.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        privacyNoticeText = ui.text("", 14, false);
        privacyNotice.addView(ui.icon("eye", 0xFFFFC56D), ui.size(20, 20));
        privacyNoticeText.setTextColor(Color.WHITE);
        privacyNoticeText.setPadding(ui.dp(10), ui.dp(9), 0, ui.dp(9));
        privacyNoticeText.setMaxWidth(ui.dp(420));
        privacyNoticeText.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        privacyNotice.addView(privacyNoticeText, new LinearLayout.LayoutParams(0, -2, 1));
        ImageButton dismissNotice = new ImageButton(context, null, android.R.attr.borderlessButtonStyle);
        dismissNotice.setImageResource(android.R.drawable.ic_menu_close_clear_cancel);
        dismissNotice.setColorFilter(0xFFD4D6DA);
        dismissNotice.setScaleType(ImageView.ScaleType.FIT_CENTER);
        dismissNotice.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16));
        dismissNotice.setContentDescription(L10n.tr("知道了"));
        dismissNotice.setOnClickListener(v -> { privacyNotice.setVisibility(GONE); renderResizeNotice(); });
        privacyNotice.addView(dismissNotice, ui.size(48, 48));
        LayoutParams noticeLayout = new LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        noticeLayout.setMargins(ui.dp(12), 0, ui.dp(12), 0);
        privacyNotice.setVisibility(GONE);
        addView(privacyNotice, noticeLayout);

        quickBar = new SessionQuickBar(context, ui, keyboard.shortcutStore(), new SessionQuickBar.Callbacks() {
            @Override public void onCollapse() {
                setDockCollapsed(true);
            }
            @Override public void onShortcut(RemoteShortcuts.Item item) { dispatchShortcut(item); }
            @Override public void onManageShortcuts() { openShortcutManager(); }
            @Override public void onMouseTap() { toggleMouse(); }
            @Override public void onMouseLongPress() { openMenu("input", "controls"); }
            @Override public void onKeyboardTap() { closeMenu(); toggleKeyboard(); }
            @Override public void onFilesTap() { openOrToggleSheet("files"); }
            @Override public void onVideoTap() { openOrToggleSheet("video"); }
            @Override public void onDisplayTap() { actions.quickDisplay(); }
            @Override public void onDisplayLongPress() { actions.display(); }
            @Override public void onMoreTap() { openOrToggleSheet("controls"); }
        }, CONSUME_MOUSE_BUTTONS);
        quickBar.setVisibility(GONE);
        addView(quickBar, new LayoutParams(-1, -2, Gravity.BOTTOM));

        controlPanel = new SessionControlPanel(new SessionControlPanel.Host() {
            @Override public MobileUi ui() { return ui; }
            @Override public Actions actions() { return actions; }
            @Override public NativeSession session() { return gameSession; }
            @Override public RemoteVideoView video() { return gameVideo; }
            @Override public SharedPreferences inputDefaults() { return inputDefaults; }
            @Override public RemotePrivacyScreen privacy() { return privacy; }
            @Override public RemoteNetworkStatistics.Snapshot network() { return network; }
            @Override public RemoteVideoSettings videoSettings() { return settings; }
            @Override public String hostPlatform() { return hostPlatform; }
            @Override public String displayLabel() {
                if (displaySwitching) return L10n.tr("切换中…");
                return displayCount > 0 ? L10n.format("屏幕 {0}/{1}", selectedDisplay + 1, displayCount)
                        : L10n.tr("显示器");
            }
            @Override public boolean knownHost() { return knownHost; }
            @Override public boolean gameActive() { return gameActive; }
            @Override public boolean mouseVisible() { return SessionControls.this.mouseVisible(); }
            @Override public boolean relativeMouse() { return relative; }
            @Override public boolean muted() { return muted; }
            @Override public void openPage(String page, String backPage) { openMenu(page, backPage); }
            @Override public void closePanel() { closeMenu(); }
            @Override public void toggleKeyboard() { closeMenu(); SessionControls.this.toggleKeyboard(); }
            @Override public void toggleMouse() { SessionControls.this.toggleMouse(); }
            @Override public void toggleViewOnly() { SessionControls.this.toggleViewOnly(); }
            @Override public void toggleGame() { SessionControls.this.toggleGame(); }
            @Override public void editGameControls() { closeMenu(); if (gamePad != null) gamePad.setEditing(true); }
            @Override public void toggleNativeTouch() { SessionControls.this.toggleNativeTouch(); }
            @Override public void openShortcutManager() { SessionControls.this.openShortcutManager(); }
            @Override public void showTransfers() { SessionControls.this.showTransfers(); }
            @Override public void refreshInputPage(View prevShackle, boolean wasPinned) {
                float startAngle = prevShackle != null ? prevShackle.getRotationY() : (wasPinned ? 0 : 180);
                openMenu("input", "controls");
                if (pointerShackle != null) {
                    pointerShackle.setRotationY(startAngle);
                    pointerShackle.animate().rotationY(wasPinned ? 180 : 0).setDuration(200).start();
                }
            }
        });

        orb = new FrameLayout(context);
        orb.setContentDescription(L10n.tr("展开远程控制菜单"));
        orb.setFocusable(true);
        orb.setClipChildren(false);
        orb.setElevation(ui.dp(7));
        addView(orb, new LayoutParams(ui.dp(54), ui.dp(54)));
        // The face retracts at idle while the full button stays available for input.
        orbFace = new FrameLayout(context);
        orbFace.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        orbFace.setBackground(ui.background(Color.WHITE, 27));
        orbFace.setElevation(ui.dp(7));
        orb.addView(orbFace, new LayoutParams(-1, -1));
        ImageView brand = new ImageView(context);
        brand.setImageResource(R.drawable.mobile_orb_brand);
        brand.setScaleType(ImageView.ScaleType.FIT_CENTER);
        orbFace.addView(brand, new LayoutParams(-1, -1, Gravity.CENTER));
        orb.setOnLongClickListener(v -> showOrbMenu());
        drag(orb,orb,()->{
            if (menu != null) {
                closeMenu();
            } else if (dockCollapsed && !gameActive && waiting.getVisibility() == GONE) {
                setDockCollapsed(false);
            } else {
                openMenu("controls", null);
            }
        });
        orb.setOnGenericMotionListener(CONSUME_MOUSE_BUTTONS);
        orb.setOnHoverListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER ||
                    event.getActionMasked() == MotionEvent.ACTION_HOVER_EXIT) {
                setOrbHover(event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER);
            }
            return false;
        });
    }

    private boolean showOrbMenu() {
        if (gameSession == null || gameSession.isClosed() || pictureInPicture || orbDragging
                || orbMenu != null || !orb.isShown()) return false;
        actions.releasePhysicalKeys();
        cancelMouseInput();
        if (menu != null) closeMenu();
        PopupMenu popup = new PopupMenu(getContext(), orb);
        orbMenu = popup;
        Menu items = popup.getMenu();
        if (displayCount > 1) {
            items.add(displaySwitching ? L10n.tr("切换中…") : L10n.tr("切换显示器"))
                    .setEnabled(!displaySwitching).setOnMenuItemClickListener(item -> {
                        actions.display();
                        return true;
                    });
        }
        if (!gameActive && waiting.getVisibility() == GONE) {
            items.add(L10n.tr("展开快捷栏")).setOnMenuItemClickListener(item -> {
                setDockCollapsed(false);
                return true;
            });
        }
        boolean active = privacy.active();
        if (!gameSession.isViewOnly() && !privacy.unlockNotice
                && privacy.canToggle(android.os.SystemClock.elapsedRealtime())) {
            items.add(L10n.tr(active ? "关闭隐私屏" : "开启隐私屏")).setOnMenuItemClickListener(item -> {
                if (privacy.active() == active && !privacy.unlockNotice) controlPanel.onPrivacyAction(ui);
                else openMenu("privacy", null);
                return true;
            });
        }
        items.add(L10n.tr("隐私屏详情")).setOnMenuItemClickListener(item -> {
            openMenu("privacy", null);
            return true;
        });
        items.add(L10n.tr("断开连接")).setOnMenuItemClickListener(item -> {
            actions.disconnect();
            return true;
        });
        popup.setOnDismissListener(ignored -> { orbMenu = null; updateOrbIdleTimer(); });
        popup.show();
        return true;
    }

    private void openOrToggleSheet(String target) {
        if (menu != null && target.equals(menuPage)) closeMenu();
        else openMenu(target, null);
    }

    private void dispatchShortcut(RemoteShortcuts.Item item) {
        if (displaySwitching || gameSession == null || gameSession.isViewOnly() || privacy.unlockNotice) return;
        if (!item.platform.equals(hostPlatform)) return;
        if (!keyboard.prepareShortcutExternal()) return;
        if (item.service) actions.secureAttention();
        else actions.chord(item.key, item.modifiers);
    }

    private void openShortcutManager() {
        actions.releasePhysicalKeys();
        keyboard.openShortcutManager();
    }

    void setDockInsetListener(IntConsumer listener) {
        dockInsetChanged = listener;
        lastReportedDockInset = -1;
        notifyDockInset();
    }

    private void setDockCollapsed(boolean collapsed) {
        dockCollapsed = collapsed;
        if (inputDefaults != null) {
            inputDefaults.edit().putBoolean(DOCK_COLLAPSED_KEY, collapsed).apply();
        }
        updateDockAndOrb();
        positionMouse();
        positionPrivacyNotice();
    }

    private void notifyDockInset() {
        if (dockInsetChanged == null) return;
        int inset = 0;
        if (dockShown()) {
            inset = quickBar.getHeight();
            if (inset <= 0) inset = quickBar.getMeasuredHeight();
        }
        if (inset != lastReportedDockInset) {
            lastReportedDockInset = inset;
            dockInsetChanged.accept(inset);
        }
    }

    private boolean dockShown() {
        return !pictureInPicture && !gameActive && !keyboard.isOpen()
                && !dockCollapsed
                && waiting.getVisibility() == GONE;
    }

    private void updateDockAndOrb() {
        boolean showStatus = !pictureInPicture && waiting.getVisibility() == GONE;
        statusBar.setVisibility(showStatus ? VISIBLE : GONE);
        if (showStatus) updateStatusBar();

        boolean showDock = dockShown();
        quickBar.setVisibility(showDock ? VISIBLE : GONE);
        if (showDock) refreshQuickBar();

        boolean showOrb = !pictureInPicture && !keyboard.isOpen() && !showDock;
        orb.setVisibility(showOrb ? VISIBLE : GONE);
        if (showOrb) updateOrbIdleTimer();
        else {
            if (orbMenu != null) orbMenu.dismiss();
            removeCallbacks(orbLongPress);
            removeCallbacks(hideIdleOrb);
        }
        notifyDockInset();
    }

    private void updateStatusBar() {
        if (statusBar == null) return;
        long now = android.os.SystemClock.elapsedRealtime();
        boolean viewOnly = gameSession != null && gameSession.isViewOnly();
        boolean micSharing = gameSession != null && gameSession.microphoneSharing;
        statusBar.update(network, privacy, viewOnly, micSharing, now,
                dockCollapsed && !keyboard.isOpen(), displayCount, selectedDisplay, displaySwitching);
    }

    private void refreshQuickBar() {
        refreshQuickBar(getMeasuredWidth(), getMeasuredHeight());
    }

    private void refreshQuickBar(int width, int height) {
        if (quickBar == null || width <= 0 || height <= 0) return;
        boolean compactLandscape = width >= ui.dp(480) && height < ui.dp(420);
        boolean viewOnly = gameSession != null && gameSession.isViewOnly();
        quickBar.render(hostPlatform, viewOnly, mouseVisible(), menu != null ? menuPage : "",
                activeTransferCount(), displayCount, selectedDisplay, displaySwitching, compactLandscape, width);
    }

    private int activeTransferCount() {
        if (gameSession == null) return 0;
        int count = 0;
        for (int i = 0; i < gameSession.files.size(); i++) {
            SessionFiles.Transfer t = gameSession.files.get(i);
            if (t.state == SessionFiles.State.QUEUED || t.state == SessionFiles.State.READING
                    || t.state == SessionFiles.State.TRANSFERRING || t.state == SessionFiles.State.SAVING
                    || t.canSave()) {
                count++;
            }
        }
        return count;
    }

    void setRelative(boolean value){
        relative=value;
        if(menu!=null&&(menuPage.equals("controls")||menuPage.equals("input")))openMenu(menuPage,menuBackPage);
    }
    void setHostPlatform(String platform){
        hostPlatform = RemoteShortcuts.platform(platform);
        keyboard.setPlatform(platform);
        macHost = "macos".equals(platform);
        knownHost = !platform.isEmpty() && !"unknown".equals(platform);
        refreshQuickBar();
    }
    private boolean macHost, knownHost;
    static final String SWAP_MAC_CTRL_CMD_KEY = "swapMacCtrlCmd";
    boolean swapMacCtrlCmd() {
        return macHost && !gameActive && inputDefaults != null && inputDefaults.getBoolean(SWAP_MAC_CTRL_CMD_KEY, false);
    }
    @Override public boolean dispatchKeyEventPreIme(KeyEvent event) {
        // A local IME may consume a hardware key before Activity.dispatchKeyEvent.
        return (keyboard.editor.isFocused() && actions.preImeKey(event)) || super.dispatchKeyEventPreIme(event);
    }
    private NativeSession gameSession;
    private RemoteVideoView gameVideo;
    private GamePadView gamePad;
    private boolean gameActive;
    boolean gameModeActive() { return gameActive; }
    boolean toggleMouseCapture() {
        return gameActive ? gamePad.toggleMouseCapture() : gameVideo != null && gameVideo.toggleMouseCapture();
    }
    @Override public boolean allowsMouseCapture() {
        return acceptsTouchpadScroll() && !pictureInPicture && !orbPressed && !keyboard.isOpen()
                && privacyNotice.getVisibility() != VISIBLE;
    }
    @Override public void desktopCaptureChanged(boolean captured) {
        if (!captured) setOrbHover(false);
        layoutOrb();
        positionMouse();
    }
    private void setOrbHover(boolean hovered) {
        if (orbHovered == hovered) return;
        orbHovered = hovered;
        // Keep the software cursor visible through the floating button.
        orb.setAlpha(hovered && gameVideo != null && gameVideo.desktopMouseCaptured() ? .5f : 1f);
        updateOrbIdleTimer();
    }
    @Override public boolean handleCapturedMouse(float px, float py, MotionEvent event) {
        // Captured buttons bypass Android's normal hit testing. A drag already
        // started on the desktop keeps its button until release.
        boolean overOrb = px >= orb.getLeft() && px < orb.getRight() &&
                py >= orb.getTop() && py < orb.getBottom();
        setOrbHover(overOrb);
        if (!overOrb) return false;
        int action = event.getActionMasked();
        if ((action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_BUTTON_PRESS) &&
                ((event.getButtonState() | event.getActionButton()) & MotionEvent.BUTTON_PRIMARY) != 0)
            orb.performClick();
        return true;
    }
    private boolean acceptsGameInput() {
        return gameActive && !displaySwitching && !pictureInPicture && !orbPressed && !keyboard.isOpen()
                && menu == null && waiting.getVisibility() == GONE;
    }
    private SharedPreferences inputDefaults;

    static void copyOrbPlacement(SharedPreferences defaults, SharedPreferences.Editor edit) {
        if (defaults.contains(ORB_FRACTION)) {
            edit.putBoolean(ORB_LEFT, defaults.getBoolean(ORB_LEFT, false))
                    .putFloat(ORB_FRACTION, defaults.getFloat(ORB_FRACTION, -1));
        }
    }

    void attachGamePad(NativeSession session, RemoteVideoView video, SharedPreferences defaults) {
        gameSession = session;
        gameVideo = video;
        renderResizeNotice();
        video.desktopControls = this;
        inputDefaults = defaults;
        dockCollapsed = defaults != null && defaults.getBoolean(DOCK_COLLAPSED_KEY, false);
        orbDockedLeft = defaults.getBoolean(ORB_LEFT, false);
        orbFraction = defaults.getFloat(ORB_FRACTION, -1);
        updateAutoKeyboard();
        gameMouseVisible = defaults.getBoolean(VirtualMousePreference.GAME_KEY, false);
        if (!session.isViewOnly() && defaults.getBoolean("gameMode", false)) setGameActive(true);
        refreshTouchCapability();
        video.setStreamFrameRate(settings.applied.frameRate);
        updateDockAndOrb();
    }
    private void toggleNativeTouch() {
        inputDefaults.edit().putBoolean("nativeTouch", !gameVideo.nativeTouchEnabled()).apply();
        refreshTouchCapability();
    }
    void refreshTouchCapability() {
        if (gameVideo == null) return;
        gameVideo.setNativeTouch(!gameSession.isViewOnly() && inputDefaults.getBoolean("nativeTouch", false));
        positionMouse();
        if (menu != null && (menuPage.equals("controls") || menuPage.equals("input"))) openMenu(menuPage, menuBackPage);
    }
    private GradientDrawable sessionStatusBackground() {
        return ui.background(0xB0202024, 14);
    }
    void showViewOnlyNotice() {
        TextView notice = ui.text(L10n.tr("当前处于仅观看模式"), 20, false);
        notice.setGravity(Gravity.CENTER);
        notice.setTextColor(Color.WHITE);
        notice.setBackground(sessionStatusBackground());
        notice.setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(12));
        LayoutParams layout = new LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        layout.setMargins(ui.dp(16), ui.dp(64), ui.dp(16), 0);
        addView(notice, layout);
        viewOnlyNotice = notice;
        notice.postDelayed(this::hideViewOnlyNotice, 3000);
    }
    private void hideViewOnlyNotice() {
        if (viewOnlyNotice == null) return;
        removeView(viewOnlyNotice);
        viewOnlyNotice = null;
    }
    private void toggleViewOnly() {
        if (gameSession == null) return;
        boolean enable = !gameSession.isViewOnly();
        actions.releasePhysicalKeys();
        if (enable) closeMenu();
        closeKeyboard();
        cancelMouseInput();
        gameSession.setViewOnly(enable);
        renderResizeNotice();
        actions.viewOnlyChanged(enable);
        if (!enable) hideViewOnlyNotice();
        gameVideo.updateGestureExclusion();
        setGameActive(!enable && inputDefaults.getBoolean("gameMode", false));
        refreshTouchCapability();
        updateDockAndOrb();
    }
    private void toggleGame() {
        closeMenu(); closeKeyboard(); cancelMouseInput();
        setGameActive(!gameActive);
        inputDefaults.edit().putBoolean("gameMode", gameActive).apply();
        refreshTouchCapability();
        updateDockAndOrb();
    }
    private void setGameActive(boolean active) {
        if (active != gameActive) actions.releasePhysicalKeys();
        gameActive = active;
        updateAutoKeyboard();
        gameVideo.setGameMode(gameActive);
        gameVideo.setMouseBarMode(active ? Mode.FOLLOW : new VirtualMousePreference(inputDefaults).mode());
        if (gamePad == null) {
            gamePad = new GamePadView(getContext(), gameSession, gameVideo, this::acceptsGameInput, this::positionMouse);
            updateGamePadInsets();
            // Sibling layers let Android split simultaneous touches between the bar and the pad.
            FrameLayout safeArea = (FrameLayout) gameVideo.getParent();
            safeArea.addView(gamePad, safeArea.indexOfChild(gameVideo) + 1, new LayoutParams(-1, -1));
        }
        if (!active) gamePad.setEditing(false);
        updateGamePadVisibility();
        updateDockAndOrb();
    }
    private void updateGamePadInsets() {
        if (gamePad != null)
            gamePad.setControlInsets(getPaddingLeft(), getPaddingTop(), getPaddingRight(), getPaddingBottom());
    }
    private void updateGamePadVisibility() {
        if (gamePad != null)
            gamePad.setVisibility(gameActive && !pictureInPicture && waiting.getVisibility() == GONE ? VISIBLE : GONE);
    }
    void attachMouseBar(FrameLayout safeArea, int controlsIndex, VirtualMouseBar bar) {
        mouseBar=bar;
        // Keep the bar above the video for split touch, and below the orb and menu.
        safeArea.addView(bar,controlsIndex,new FrameLayout.LayoutParams(ui.dp(VirtualMouseBar.WIDTH_DP),ui.dp(VirtualMouseBar.HEIGHT_DP),Gravity.TOP|Gravity.LEFT));
        drag(bar.dragHandle,bar,null);
        bar.setVisibility(GONE);
    }
    void cancelMouseInput(){if(gameVideo!=null)gameVideo.releaseMouse();if(mouseBar!=null)mouseBar.cancelInput(); if(gameActive)gamePad.release();}
    void setPictureInPicture(boolean value){
        pictureInPicture=value;
        if(value){cancelMouseInput();closeMenu();closeKeyboard();}
        setVisibility(value?GONE:VISIBLE);updateGamePadVisibility();updateDockAndOrb();positionMouse();updateOrbIdleTimer();
    }
    private boolean mouseVisible() { return gameActive ? gameMouseVisible : regularMouseVisible; }
    private void toggleMouse() {
        cancelMouseInput();
        if (gameActive) {
            gameMouseVisible = !gameMouseVisible;
            inputDefaults.edit().putBoolean(VirtualMousePreference.GAME_KEY, gameMouseVisible).apply();
        } else {
            actions.virtualMouse();
        }
        if (menu != null && menuPage.equals("input")) openMenu("input", menuBackPage);
        else if (menu != null) closeMenu();
        refreshQuickBar();
    }
    /** Outside games the activity shares this preference with the settings page. */
    void setVirtualMouseVisible(boolean value) {
        if (regularMouseVisible == value) return;
        regularMouseVisible = value;
        positionMouse();
        refreshQuickBar();
    }
    private void positionMouse(){
        if(mouseBar==null)return;
        boolean visible = gameSession != null && !gameSession.isViewOnly() &&
                VirtualMousePreference.shown(mouseVisible(), gameActive && gamePad.isEditing(),
                        pictureInPicture, waiting.getVisibility() != GONE);
        if (!visible) {
            if (mouseBar.getVisibility() == VISIBLE) cancelMouseInput();
            mouseBar.setVisibility(GONE);
            gameVideo.positionMouseBar(null, 0, 0);
            return;
        }
        float height = ui.dp(gameVideo.mouseBarHeightDp());
        int bottomReserve = dockShown() ? Math.max(quickBar.getHeight(), quickBar.getMeasuredHeight()) : 0;
        float maxY = getHeight() - Math.max(bottomReserve, getPaddingBottom()) - height - ui.dp(8);
        float maxX = getWidth() - getPaddingRight() - ui.dp(VirtualMouseBar.WIDTH_DP + 8);
        gameVideo.positionMouseBar(mouseBar, getPaddingLeft(), getPaddingTop(), maxX, maxY);
        // Keep the pointer and viewport geometry while the panel temporarily hides the bar.
        mouseBar.setVisibility(menu == null && !displaySwitching && !gameVideo.desktopMouseCaptured() ? VISIBLE : INVISIBLE);
    }
    void refreshSessionControls() {
        updateStatusBar();
        refreshQuickBar();
        if (menu != null && (menuPage.equals("controls") || menuPage.equals("input") || menuPage.equals("privacy"))) {
            openMenu(menuPage, menuBackPage);
        }
    }
    void setMuted(boolean value){
        muted=value;
        if(menu!=null&&menuPage.equals("controls"))openMenu("controls", menuBackPage);
    }
    boolean acceptsTouchpadScroll() { return !displaySwitching && menu == null && waiting.getVisibility() == GONE; }
    boolean acceptsRemappedMouseButton() {
        return acceptsTouchpadScroll() && !keyboard.isOpen() && !orbHovered && (!gameActive || gameVideo.mouseCaptured());
    }
    boolean menuOpen() { return menu != null; }
    /** Returns true if Back dismissed a panel or released mouse capture. */
    boolean dismissPanelOnBack() {
        if (remoteList != null) { openMenu("files", filesBackPage); return true; }
        if (menuOpen()) {
            if (menuBackPage != null) openMenu(menuBackPage, menuBackPage.equals("files") ? filesBackPage : null);
            else closeMenu();
            return true;
        }
        if (gameVideo != null && gameVideo.releaseMouseCapture()) return true;
        return closeKeyboard();
    }
    void showControlsMenu() { if (menu == null) openMenu("controls"); }
    void videoSize(int width,int height){waiting.setVisibility(GONE);updateGamePadVisibility();updateDockAndOrb();positionMouse();}
    void resetVideoStatistics(){statistics(new RemoteNetworkStatistics.Snapshot(network.report,0,0,0,Double.NaN,network.rtt,network.remoteEncoder,network.localDecoder,network.host,network.captureMethod));}
    void statistics(RemoteNetworkStatistics.Snapshot value){
        network=value;
        updateStatusBar();
        renderNetwork();
    }
    void videoSettings(RemoteVideoSettings value){
        settings=value;
        if(gameVideo!=null)gameVideo.setStreamFrameRate(value.applied.frameRate);
        renderVideoSettings();
    }
    void prepareDisplaySwitch() {
        if (menu != null) closeMenu();
        closeKeyboard();
        cancelMouseInput();
        resetKeyboardContext();
        resetVideoStatistics();
        clearDisplayFeedback();
    }

    void displayState(RemoteDisplayResolutions value, int count, int display, boolean switching) {
        boolean changed = displayCount != count || selectedDisplay != display || displaySwitching != switching;
        resolutions = value;
        displayCount = count;
        selectedDisplay = display;
        resolutionDisplay = display;
        displaySwitching = switching;
        RemoteDisplayResolutions.Display current = value.display(display);
        if (value.pending && value.requested.scalePercent != 0) {
            if (resizeRequest != null) clearResizeNotice();
        } else if (value.pending && value.requested.displayId == display) {
            if (resizeRequest != value.requested) {
                clearResizeNotice();
                resizeRequest = value.requested;
            }
        } else if (resizeRequest != null) {
            if (value.failed || !resizeRequest.confirms(current)) {
                clearResizeNotice();
            } else if (resizeAfterFrame < 0 && gameSession != null) {
                resizeAfterFrame = gameSession.submittedFrameId();
                postDelayed(checkResize, 300);
                postDelayed(endResize, 5000);
            }
        }
        renderResolutions();
        if (!changed) return;
        if (gameVideo != null) gameVideo.setDisplaySwitching(switching);
        positionMouse();
        if (orbMenu != null) orbMenu.dismiss();
        if (menu != null && "controls".equals(menuPage)) openMenu(menuPage, menuBackPage);
        refreshQuickBar();
        updateStatusBar();
        if (switching) displayFeedback(L10n.tr("切换中…"));
        else clearDisplayFeedback();
    }

    void displayResolutions(RemoteDisplayResolutions value, int display) {
        displayState(value, displayCount, display, displaySwitching);
    }

    void displayFeedback(String message) {
        clearDisplayFeedback();
        if (pictureInPicture) return;
        displayNotice = ui.text(message, 13, true);
        displayNotice.setGravity(Gravity.CENTER);
        displayNotice.setTextColor(Color.WHITE);
        displayNotice.setBackground(sessionStatusBackground());
        displayNotice.setPadding(ui.dp(14), ui.dp(9), ui.dp(14), ui.dp(9));
        displayNotice.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        LayoutParams lp = new LayoutParams(-2, -2, Gravity.CENTER);
        lp.setMargins(ui.dp(12), 0, ui.dp(12), 0);
        addView(displayNotice, lp);
        if (!displaySwitching) postDelayed(hideDisplayNotice, 1200);
    }

    void clearDisplayFeedback() {
        removeCallbacks(hideDisplayNotice);
        if (displayNotice != null) { removeView(displayNotice); displayNotice = null; }
    }

    private void checkResizeFrame() {
        RemoteDisplayResolutions.Request request = resizeRequest;
        if (request == null || gameSession == null || gameVideo == null) return;
        if (gameSession.submittedFrameId() <= resizeAfterFrame || pictureInPicture || !isShown()) {
            postDelayed(checkResize, 200);
            return;
        }
        gameVideo.checkResizeFrame(request, visible -> {
            if (resizeRequest != request) return;
            if (visible) clearResizeNotice();
            else postDelayed(checkResize, 200);
        });
    }
    private void clearResizeNotice() {
        removeCallbacks(checkResize);
        removeCallbacks(endResize);
        resizeAfterFrame = -1;
        resizeRequest = null;
        renderResizeNotice();
    }
    private View makeResizeNotice() {
        LinearLayout row = ui.row();
        GradientDrawable background = ui.background(ui.dark ? 0xE62C2C2E : 0xEDF9F9FB, 22);
        background.setStroke(ui.dp(.5f), ui.dark ? 0x30FFFFFF : 0x80FFFFFF);
        row.setBackground(background);
        row.setElevation(ui.dp(4));
        row.setMinimumHeight(ui.dp(44));
        row.setPadding(ui.dp(18), ui.dp(11), ui.dp(18), ui.dp(11));
        ProgressBar spinner = new ProgressBar(getContext());
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ui.secondary));
        spinner.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams size = ui.size(16, 16);
        size.setMarginEnd(ui.dp(10));
        row.addView(spinner, size);
        TextView label = ui.text(L10n.tr("屏幕尺寸自适应调整中"), 15, false);
        label.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        row.addView(label, new LinearLayout.LayoutParams(-2, -2, 1));
        row.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        row.setVisibility(GONE);
        return row;
    }
    private void renderResizeNotice() {
        boolean active = resizeRequest != null && gameSession != null && !gameSession.isViewOnly();
        resizeNotice.setVisibility(active && menu == null && privacyNotice.getVisibility() != VISIBLE ? VISIBLE : GONE);
        if (menuResizeNotice != null) menuResizeNotice.setVisibility(active ? VISIBLE : GONE);
    }
    void privacyScreen(RemotePrivacyScreen value){privacy=value;renderPrivacy();}
    void videoBottomChanged(int bottom) {
        if (bottom == videoBottom) return;
        videoBottom = bottom;
        positionPrivacyNotice();
    }

    private void positionPrivacyNotice() {
        if (privacyNotice.getVisibility() != VISIBLE || privacyNotice.getHeight() == 0) return;
        int gap = ui.dp(10);
        int topFloor = Math.max(getPaddingTop(), statusBar.getVisibility() == VISIBLE ? statusBar.getBottom() + ui.dp(6) : ui.dp(8));
        int bottomReserve = keyboard.isOpen() ? getHeight() - keyboard.getTop()
                : Math.max(getPaddingBottom(), dockShown() ? Math.max(quickBar.getHeight(), quickBar.getMeasuredHeight()) : 0);
        int limit = getHeight() - bottomReserve;
        int lowestTop = limit - privacyNotice.getHeight() - gap;
        // Use the letterbox below the video when available, or overlay its lower edge.
        float y = videoBottom > 0 ? Math.min(videoBottom + gap, lowestTop) : lowestTop;
        y = aboveOverlappingControl(y, mouseBar, gap);
        y = aboveOverlappingControl(y, orb, gap);
        privacyNotice.setY(Math.max(topFloor, y));
    }

    private float aboveOverlappingControl(float y, View control, int gap) {
        if (control != null && control.getVisibility() == VISIBLE &&
                privacyNotice.getRight() > control.getX() && privacyNotice.getLeft() < control.getX() + control.getWidth() &&
                y + privacyNotice.getHeight() > control.getY() && y < control.getY() + control.getHeight()) {
            return control.getY() - privacyNotice.getHeight() - gap;
        }
        return y;
    }
    void filesChanged() {
        if (gameSession == null) return;
        refreshQuickBar();
        if (fileList != null) fileList.notifyDataSetChanged();
        if (transferRefs.transferButton == null) return;
        SessionFiles files = gameSession.files;
        transferLabel(transferRefs.sendLabel, files.sendStatus());
        transferLabel(transferRefs.receiveLabel, files.receiveStatus());
        SessionFiles.Transfer only = files.size() == 1 ? files.get(0) : null;
        String title = files.size() == 0 ? "" : L10n.tr("文件传输") + " (" + files.size() + ")";
        if (only != null && only.canSave())
            title = L10n.tr(only.state == SessionFiles.State.SAVE_FAILED ? "重试" : "保存收到的文件");
        transferLabel(transferRefs.transferButton, title);
    }

    private void showTransfers() {
        SessionFiles files = gameSession.files;
        if (files.size() == 1 && files.get(0).canSave()) actions.saveFile(files.get(0).file);
        else if (files.size() > 0) openMenu("files", "controls");
    }

    private void transferLabel(TextView label, String status) {
        if (!status.contentEquals(label.getText())) label.setText(status);
        label.setVisibility(status.isEmpty() ? GONE : VISIBLE);
    }

    private void closeMenu(){closeMenu(true);}
    private void closeMenu(boolean restoreMouse){
        if (remoteList != null) { remoteList.close(); remoteList = null; }
        if (resolutionDialog != null) { resolutionDialog.dismiss(); resolutionDialog = null; }
        resolutionButton = resolutionFeedback = null;
        followScreen = null;
        scaleRow = null;
        menuResizeNotice = null;
        if (menu != null) { removeView(menu); menu = null; menuScroll = null; }
        if (shield != null) { removeView(shield); shield = null; }
        videoFeedback = null;
        privacyRefs = new SessionControlPanel.PrivacyWidgets();
        transferRefs = new SessionControlPanel.TransferWidgets();
        fileList = null;
        pointerShackle = null;
        trafficCells = null;
        trafficRows = null;
        networkDetails = null;
        encryptionLock = encryptionOpen = null;
        settingRows.clear();
        controlPanel.clearVideoPresets();
        orb.setContentDescription(L10n.tr("展开远程控制菜单"));
        if (restoreMouse) { positionMouse(); renderResizeNotice(); }
        refreshQuickBar();
        updateOrbIdleTimer();
    }

    private void openMenu(String page){
        openMenu(page, page.equals("browser") ? "files" : page.equals("controls") ? null : "controls");
    }

    private void openMenu(String page, String backPage){
        if (gameSession != null) gameSession.cancelTextFocus();
        cancelMouseInput();
        closeMenu(false);
        menuPage = page;
        menuBackPage = backPage;
        if (page.equals("files")) filesBackPage = backPage;

        shield=new View(getContext());
        // Light scrim keeps the remote desktop clearly visible while still preventing tap-through.
        shield.setBackgroundColor(0x1A000000);
        shield.setOnGenericMotionListener(CONSUME_MOUSE_BUTTONS);
        shield.setOnClickListener(v->closeMenu());
        addView(shield,new LayoutParams(-1,-1));

        menu=ui.column();
        menu.setPadding(ui.dp(14),ui.dp(12),ui.dp(14),ui.dp(12));
        ui.card(menu,18);
        menu.setElevation(ui.dp(12));
        menu.setClickable(true);
        renderResizeNotice();
        menu.setOnGenericMotionListener(CONSUME_MOUSE_BUTTONS);
        menu.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);

        LinearLayout header=ui.row();
        if (backPage != null) {
            String targetBack = backPage;
            String backDesc = targetBack.equals("files") ? "文件传输" : "返回";
            header.addView(ui.iconButton("back", L10n.tr(backDesc),
                    () -> openMenu(targetBack, targetBack.equals("files") ? filesBackPage : null)), ui.size(30, 32));
            header.addView(new View(getContext()), ui.size(8, 1));
        }
        String label = switch (page) {
            case "controls" -> "更多控制";
            case "input" -> "输入与鼠标设置";
            case "privacy" -> "隐私屏详情";
            case "video" -> "画面与显示";
            case "browser" -> "远端文件";
            case "files" -> "文件传输";
            default -> "网络详情";
        };
        boolean filePage = page.equals("files") || page.equals("browser");
        TextView title = ui.text(L10n.tr(label), filePage ? 16 : 15, true);
        header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        header.addView(ui.iconButton("close",L10n.tr("关闭控制栏"),this::closeMenu),ui.size(30,32));
        menu.addView(header);
        ui.gap(menu,10);

        if(page.equals("video")){
            videoFeedback=ui.text("",12,false);
            videoFeedback.setOnClickListener(v -> actions.retryVideoSettings());
            videoFeedback.setPadding(0,0,0,ui.dp(8));
            menu.addView(videoFeedback);
        }

        LinearLayout body = ui.column();
        if (page.equals("browser")) {
            remoteList = new RemoteFileList(ui, menu, gameSession, () -> openMenu("files", filesBackPage));
        } else if (page.equals("files")) {
            if (gameSession != null && !gameSession.isViewOnly()) {
                controlPanel.buildFilesActions(menu);
            }
            fileList = new SessionFileList(ui, gameSession.files, actions::saveFile,
                    gameSession.isViewOnly() ? null : gameSession::retryFile);
            fileList.attach(menu);
        } else {
            menuScroll = new ScrollView(getContext());
            menu.addView(menuScroll, new LinearLayout.LayoutParams(-1, 0, 1));
            menuScroll.addView(body);
            if (page.equals("network")) {
                // Reserve the scrollbar's width plus a gap before right-aligned statistics.
                menuScroll.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_INSET);
                body.setPadding(0, 0, ui.dp(6), 0);
            }
        }

        if (page.equals("controls")) {
            controlPanel.buildControls(body, privacyRefs, transferRefs);
            renderPrivacy();
            filesChanged();
        } else if (page.equals("input")) {
            pointerShackle = controlPanel.buildInput(body);
        } else if (page.equals("privacy")) {
            controlPanel.buildPrivacy(body, privacyRefs);
            renderPrivacy();
        } else if (page.equals("network")) {
            networkPage(body);
        } else if (page.equals("video")) {
            controlPanel.buildVideoPresets(body);
            TextView resolutionTitle=ui.text(L10n.tr("被控端分辨率"),12,false);resolutionTitle.setTextColor(ui.secondary);body.addView(resolutionTitle);ui.gap(body,5);
            resolutionButton=ui.action("",ui.ink,this::chooseResolution);resolutionButton.setTextSize(13);resolutionButton.setBackground(ui.background(ui.control,8));body.addView(resolutionButton,ui.size(-1,36));
            followScreen = new Switch(getContext());
            followScreen.setText(L10n.tr("跟随本机屏幕"));
            followScreen.setTextSize(13);
            followScreen.setTextColor(ui.ink);
            followScreen.setMinHeight(ui.dp(44));
            followScreen.setPaddingRelative(ui.dp(12), 0, 0, 0);
            followScreen.setSwitchPadding(ui.dp(8));
            followScreen.setOnCheckedChangeListener((button, checked) -> {
                RemoteDisplayResolutions.Display display = resolutions.display(resolutionDisplay);
                if (display == null || checked == resolutions.following.contains(display.key)) return;
                actions.followScreen(checked);
                // A fixed mode on a virtual display needs host confirmation.
                renderResolutions();
            });
            body.addView(followScreen, ui.size(-1, -2));
            menuResizeNotice = makeResizeNotice();
            body.addView(menuResizeNotice, ui.size(-2, -2));
            scaleRow = new ScaleRow(body);
            resolutionFeedback=ui.text("",12,false);resolutionFeedback.setTextColor(ui.secondary);resolutionFeedback.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);body.addView(resolutionFeedback);ui.gap(body,12);renderResolutions();
            settingRows.add(new SettingRow(body,0,L10n.tr("画面质量"),new String[]{L10n.tr("低"),L10n.tr("中"),L10n.tr("高")},new int[]{0,1,2}));ui.gap(body,12);
            settingRows.add(new SettingRow(body,1,L10n.tr("画面采集帧率"),new String[]{"30 fps","60 fps","120 fps","144 fps"},new int[]{30,60,120,144}));ui.gap(body,12);
            settingRows.add(new SettingRow(body,2,L10n.tr("画面偏好"),RemoteVideoSettings.preferences(),new int[]{0,1,2}));
            renderVideoSettings();
            controlPanel.buildVideoFooter(body);
        }

        if (page.equals("controls")) {
            ui.gap(menu, 10);
            ui.divider(menu);
            ui.gap(menu, 10);
            TextView disconnect = ui.action(L10n.tr("断开连接"), Color.WHITE, () -> {
                closeMenu(); closeKeyboard(); actions.disconnect();
            });
            disconnect.setMinHeight(ui.dp(40));
            disconnect.setTextSize(14);
            disconnect.setBackground(ui.background(DANGER_FILL, 10));
            menu.addView(disconnect, ui.size(-1, 40));
        }

        addView(menu,new LayoutParams(panelWidth(getWidth()),panelHeight(getHeight())));
        if (orb.getVisibility() == VISIBLE) {
            orb.setContentDescription(L10n.tr("收起远程控制菜单"));
        }
        refreshQuickBar();
        positionMouse();
        updateOrbIdleTimer();
    }

    private void renderPrivacy(){
        updateStatusBar();
        long now=android.os.SystemClock.elapsedRealtime();
        privacy.tick(now);
        String warning = privacy.sessionWarning(now);
        // Acknowledging a warning hides it until the privacy state changes.
        if (!android.text.TextUtils.equals(privacyNoticeText.getText(), warning)) {
            privacyNotice.setVisibility(warning.isEmpty() ? GONE : VISIBLE);
            if (!warning.isEmpty() && gameVideo != null && gameVideo.desktopMouseCaptured())
                gameVideo.releaseMouse();
            privacyNoticeText.setText(warning);
            renderResizeNotice();
        }

        boolean fresh = privacy.fresh(now);
        boolean enabled = privacy.enabled(now);
        String badgeText;
        int badgeColor;
        int badgeBg;
        if (privacy.unlockNotice) {
            badgeText = L10n.tr("已解除");
            badgeColor = Color.WHITE;
            badgeBg = 0xFFD97706;
        } else if (enabled) {
            badgeText = L10n.tr("已保护");
            badgeColor = ui.green;
            badgeBg = ui.successSurface;
        } else if (privacy.pending || (fresh && privacy.state == 2)) {
            badgeText = L10n.tr("开启中");
            badgeColor = ui.blue;
            badgeBg = ui.accentSurface;
        } else if (fresh && privacy.state == 4) {
            badgeText = L10n.tr("关闭中");
            badgeColor = ui.warning;
            badgeBg = ui.warningSurface;
        } else if (fresh && privacy.state == 5) {
            badgeText = L10n.tr("保护异常");
            badgeColor = ui.red;
            badgeBg = ui.errorSurface;
        } else if (fresh && (!privacy.supported || privacy.state == 0)) {
            badgeText = L10n.tr("不支持");
            badgeColor = ui.secondary;
            badgeBg = ui.control;
        } else if (fresh && privacy.supported && privacy.state == 1 && !privacy.active()) {
            badgeText = L10n.tr("未保护");
            badgeColor = ui.warning;
            badgeBg = ui.warningSurface;
        } else {
            badgeText = L10n.tr("待确认");
            badgeColor = ui.secondary;
            badgeBg = ui.control;
        }

        if (privacyRefs.summaryStatus != null) {
            privacyRefs.summaryStatus.setText(badgeText);
            privacyRefs.summaryStatus.setTextColor(badgeColor);
            privacyRefs.summaryStatus.setBackground(ui.background(badgeBg, 8));
            if (privacyRefs.icon != null) {
                privacyRefs.icon.setName(enabled ? "eye_off" : "eye");
                privacyRefs.icon.setColor(privacy.unlockNotice ? ui.warning : enabled ? ui.green : ui.ink);
            }
        }

        if (privacyRefs.title != null) {
            privacyRefs.icon.setName(enabled ? "eye_off" : "eye");
            privacyRefs.icon.setColor(privacy.unlockNotice ? ui.warning : enabled ? ui.green : badgeColor);
            privacyRefs.title.setText(privacy.unlockNotice ? L10n.tr("隐私屏已被本地解除")
                    : enabled ? L10n.tr("隐私屏已开启")
                    : privacy.status(now));
            String desc = privacy.unlockNotice
                    ? L10n.tr("现场人员可能看到你的操作。点击下方按钮将重新开启隐私屏，并禁止本机使用组合键解除。")
                    : enabled ? L10n.tr("被控电脑显示器正在显示隐私保护画面，现场人员无法看到你的操作。")
                    : (fresh && privacy.supported && privacy.state == 1 && !privacy.active())
                    ? L10n.tr("当前未遮挡被控电脑显示器，办公室电脑前的人可能看到你的操作。")
                    : L10n.tr("隐私保护状态严格以被控电脑最新回执为准，不会在未确认前显示为已保护。");
            privacyRefs.detail.setText(desc);
            String fb = privacy.feedback(now);
            privacyRefs.feedback.setText(fb);
            privacyRefs.feedback.setVisibility(fb.isEmpty() ? GONE : VISIBLE);

            boolean viewOnly = gameSession != null && gameSession.isViewOnly();
            if (viewOnly) {
                privacyRefs.actionButton.setText(L10n.tr("仅观看模式不可修改"));
                privacyRefs.actionButton.setTextColor(ui.secondary);
                privacyRefs.actionButton.setBackground(ui.background(ui.control, 10));
                privacyRefs.actionButton.setEnabled(false);
                privacyRefs.actionButton.setAlpha(0.75f);
            } else if (privacy.unlockNotice) {
                privacyRefs.actionButton.setText(L10n.tr("重新开启并锁定隐私屏"));
                privacyRefs.actionButton.setTextColor(Color.WHITE);
                privacyRefs.actionButton.setBackground(ui.background(ui.primaryFill, 10));
                privacyRefs.actionButton.setEnabled(privacy.canLock(now));
                privacyRefs.actionButton.setAlpha(privacyRefs.actionButton.isEnabled() ? 1f : 0.45f);
            } else if (privacy.active()) {
                privacyRefs.actionButton.setText(L10n.tr("关闭隐私屏"));
                privacyRefs.actionButton.setTextColor(ui.red);
                GradientDrawable out = ui.background(ui.errorSurface, 10);
                out.setStroke(Math.max(1, ui.dp(1)), ui.red);
                privacyRefs.actionButton.setBackground(out);
                privacyRefs.actionButton.setEnabled(privacy.canToggle(now));
                privacyRefs.actionButton.setAlpha(privacyRefs.actionButton.isEnabled() ? 1f : 0.45f);
            } else {
                privacyRefs.actionButton.setText(L10n.tr("开启隐私屏"));
                privacyRefs.actionButton.setTextColor(Color.WHITE);
                privacyRefs.actionButton.setBackground(ui.background(ui.primaryFill, 10));
                privacyRefs.actionButton.setEnabled(privacy.canToggle(now));
                privacyRefs.actionButton.setAlpha(privacyRefs.actionButton.isEnabled() ? 1f : 0.45f);
            }
        }
    }

    private final class SettingRow {
        final int field;final int[] values;final SegmentedControl group;
        SettingRow(LinearLayout body,int field,String title,String[] labels,int[] values){
            this.field=field;this.values=values;
            TextView label=ui.text(title,12,false);label.setTextColor(ui.secondary);body.addView(label);ui.gap(body,5);
            group=new SegmentedControl(ui,labels,selectionIndex(),settings.supported,index->actions.videoSettings(field,values[index]));
            group.setPadding(ui.dp(2),ui.dp(2),ui.dp(2),ui.dp(2));body.addView(group);
            for(int i=0;i<labels.length;i++){
                TextView button=(TextView)group.getChildAt(i);button.setTextSize(12);button.setMinHeight(ui.dp(28));button.setSingleLine();button.setAutoSizeTextTypeUniformWithConfiguration(9,12,1,android.util.TypedValue.COMPLEX_UNIT_SP);button.setContentDescription(title+"，"+labels[i]);
                button.setLayoutParams(new LinearLayout.LayoutParams(0,ui.dp(28),1));
            }
        }
        int selectionIndex(){
            if (!settings.pending && settings.appliedRequestId < 0) return -1;
            int selected=field==0?settings.selection.quality:field==1?settings.selection.frameRate:settings.selection.preference;
            for(int i=0;i<values.length;i++)if(values[i]==selected)return i;return 0;
        }
        void render(){
            group.setSelection(selectionIndex());group.setOptionsEnabled(settings.supported);
            if(field==1) for(int i=0;i<values.length;i++)
                group.getChildAt(i).setVisibility(values[i]<=60||settings.highFrameRate?VISIBLE:GONE);
        }
    }
    private final class ScaleRow implements SeekBar.OnSeekBarChangeListener {
        final LinearLayout row = ui.row();
        final TextView value = ui.text("", 12, false);
        final SeekBar slider = new SeekBar(getContext()) {
            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                // A vertical scroll cancels the drag but still calls onStopTrackingTouch.
                if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) dragging = null;
                return super.dispatchTouchEvent(event);
            }
        };
        RemoteDisplayResolutions.Display dragging;

        ScaleRow(LinearLayout body) {
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView label = ui.text("DPI", 12, false);
            label.setTextColor(ui.secondary);
            row.addView(label);
            slider.setOnSeekBarChangeListener(this);
            row.addView(slider, new LinearLayout.LayoutParams(0, ui.dp(44), 1));
            value.setGravity(Gravity.END);
            value.setMinWidth(ui.dp(40));
            row.addView(value);
            body.addView(row);
        }
        void render(RemoteDisplayResolutions.Display display, boolean enabled) {
            boolean visible = display != null && !display.scaleOptions.isEmpty();
            row.setVisibility(visible ? VISIBLE : GONE);
            slider.setEnabled(visible && enabled);
            row.setAlpha(enabled ? 1f : .45f);
            if (!visible || dragging != null) return;
            int percent = display.scalePercent;
            if (resolutions.pending && resolutions.requested.displayId == display.id
                    && display.scaleOptions.contains(resolutions.requested.scalePercent))
                percent = resolutions.requested.scalePercent;
            slider.setMax(display.scaleOptions.size() - 1);
            slider.setProgress(display.scaleOptions.indexOf(percent));
            show(percent);
        }
        private void show(int percent) {
            String label = String.format(java.util.Locale.ROOT, "%d%%", percent);
            value.setText(label);
            slider.setContentDescription("DPI " + label);
            if (android.os.Build.VERSION.SDK_INT >= 30) slider.setStateDescription(label);
        }
        @Override public void onStartTrackingTouch(SeekBar bar) {
            dragging = resolutions.display(resolutionDisplay);
        }
        @Override public void onProgressChanged(SeekBar bar, int index, boolean fromUser) {
            if (!fromUser || !bar.isEnabled()) return;
            RemoteDisplayResolutions.Display display = dragging != null ? dragging : resolutions.display(resolutionDisplay);
            if (display == null || index >= display.scaleOptions.size()) return;
            int percent = display.scaleOptions.get(index);
            show(percent);
            if (dragging == null) actions.displayScale(percent); // Keyboard or accessibility action.
        }
        @Override public void onStopTrackingTouch(SeekBar bar) {
            RemoteDisplayResolutions.Display start = dragging, current = resolutions.display(resolutionDisplay);
            dragging = null;
            if (start != null && current != null && start.id == current.id && start.scaleKey.equals(current.scaleKey)
                    && start.scaleOptions.equals(current.scaleOptions) && bar.isEnabled())
                actions.displayScale(start.scaleOptions.get(bar.getProgress()));
            renderResolutions();
        }
    }
    private void renderResolutions(){
        renderResizeNotice();
        if(resolutionButton==null)return;
        RemoteDisplayResolutions.Display display=resolutions.display(resolutionDisplay);
        boolean canAdjust = !displaySwitching && (gameSession == null || !gameSession.isViewOnly()) && resolutions.desktopAvailable && !resolutions.pending;
        scaleRow.render(display, canAdjust);
        boolean supported = display != null && !display.modes.isEmpty();
        boolean enabled = canAdjust && supported;
        followScreen.setVisibility(supported ? VISIBLE : GONE);
        followScreen.setEnabled(enabled);
        followScreen.setChecked(display != null && resolutions.following.contains(display.key));
        resolutionButton.setText(display==null?L10n.tr("设备不支持"):display.current.label()+" ▾");
        resolutionButton.setEnabled(enabled);resolutionButton.setAlpha(enabled?1f:.45f);
        String feedback = resolutions.pending && (resolutions.requested.scalePercent == 0 ||
                resolutions.requested.displayId != resolutionDisplay) ? "" : resolutions.feedback();
        resolutionFeedback.setText(feedback);
        resolutionFeedback.setVisibility(feedback.isEmpty() ? GONE : VISIBLE);
    }
    private void chooseResolution(){
        RemoteDisplayResolutions.Display display=resolutions.display(selectedDisplay);
        if(display==null||resolutions.pending||display.modes.isEmpty())return;
        String[] labels=new String[display.modes.size()];
        int selected=-1;
        for(int i=0;i<display.modes.size();i++){
            labels[i]=display.modes.get(i).label();
            if(display.current.same(display.modes.get(i)))selected=i;
        }
        resolutionDialog=new android.app.AlertDialog.Builder(getContext())
            .setTitle(L10n.tr("被控端分辨率"))
            .setSingleChoiceItems(labels,selected,(dialog,index)->{
                dialog.dismiss();resolutionDialog=null;
                RemoteDisplayResolutions.Display current=resolutions.display(selectedDisplay);
                if(current!=null&&current.id==display.id&&current.key.equals(display.key))actions.displayResolution(display.modes.get(index));
            }).setNegativeButton(L10n.tr("取消"),null).show();
    }
    private void renderVideoSettings(){
        if (videoFeedback != null) {
            String feedback = settings.feedback();
            videoFeedback.setText(feedback);
            videoFeedback.setEnabled(settings.failed);
            videoFeedback.setTextColor(settings.failed ? ui.blue : ui.secondary);
            videoFeedback.setVisibility(feedback.isEmpty() ? GONE : VISIBLE);
        }
        controlPanel.renderVideoPresets();
        for(SettingRow row:settingRows)row.render();
    }
    private void networkPage(LinearLayout body){
        endpointsExpanded = false;
        trafficCells=new TextView[4][3];trafficRows=new LinearLayout[4];String[] names={L10n.tr("视频"),L10n.tr("音频"),L10n.tr("数据"),L10n.tr("合计")};
        LinearLayout heading=trafficRow(body,"",new TextView[3],false);((TextView)heading.getChildAt(1)).setText(L10n.tr("接收"));((TextView)heading.getChildAt(2)).setText(L10n.tr("发送"));((TextView)heading.getChildAt(3)).setText(L10n.tr("丢包率"));
        for(int i=0;i<heading.getChildCount();i++)((TextView)heading.getChildAt(i)).setTextColor(ui.secondary);
        for(int i=0;i<4;i++)trafficRows[i]=trafficRow(body,names[i],trafficCells[i],i==3);
        ui.gap(body,10);ui.divider(body);ui.gap(body,10);
        String[] titles={L10n.tr("帧率"),L10n.tr("分辨率"),L10n.tr("画面延时"),L10n.tr("连接延时（RTT）"),L10n.tr("连接方式"),L10n.tr("本端地址"),L10n.tr("对端地址"),L10n.tr("媒体加密"),L10n.tr("控制端"),L10n.tr("被控端"),L10n.tr("采集方式"),L10n.tr("被控端编码器"),L10n.tr("控制端解码器")};networkDetails=new TextView[titles.length];
        for(int i=0;i<titles.length;i++){LinearLayout row=ui.row();
            boolean longValue=i>=LOCAL_ENDPOINT && i!=ENCRYPTION;
            TextView title=ui.text(titles[i],12,false);title.setTextColor(ui.secondary);row.addView(title,longValue?new LinearLayout.LayoutParams(-2,-2):new LinearLayout.LayoutParams(0,-2,1));
            if(i==ENCRYPTION){encryptionLock=ui.icon("lock",ui.green);encryptionOpen=ui.icon("unlock",ui.secondary);for(View icon:new View[]{encryptionLock,encryptionOpen}){LinearLayout.LayoutParams p=ui.size(14,14);p.rightMargin=ui.dp(4);row.addView(icon,p);}}
            TextView value=ui.text("—",12,false);value.setFontFeatureSettings("tnum");
            if(longValue){value.setGravity(Gravity.END);value.setSingleLine();value.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);value.setMarqueeRepeatLimit(-1);value.setSelected(true);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);p.leftMargin=ui.dp(8);row.addView(value,p);}else row.addView(value);
            if(i==CONNECTION_MODE) {
                row.setOnClickListener(v -> { endpointsExpanded=!endpointsExpanded; renderNetwork(); });
            }
            networkDetails[i]=value;
            LinearLayout.LayoutParams layout=new LinearLayout.LayoutParams(-1,-2);
            if(i>0)layout.topMargin=ui.dp(7);
            body.addView(row,layout);
        }
        renderNetwork();
    }
    private LinearLayout trafficRow(LinearLayout body,String title,TextView[] cells,boolean total){
        LinearLayout row=ui.row();row.setPadding(ui.dp(4),ui.dp(5),ui.dp(4),ui.dp(5));body.addView(row);if(total)row.setBackground(ui.background(ui.dark?ui.control:0x122E7ADB,5));
        TextView label=ui.text(title,11,total);row.addView(label,ui.size(28,-2));
        for(int i=0;i<3;i++){TextView cell=ui.text("—",11,total);cell.setGravity(Gravity.END);cell.setSingleLine();cell.setFontFeatureSettings("tnum");cell.setAutoSizeTextTypeUniformWithConfiguration(8,11,1,android.util.TypedValue.COMPLEX_UNIT_SP);
            LinearLayout.LayoutParams p=i==2?ui.size(46,16):new LinearLayout.LayoutParams(0,ui.dp(16),1);p.leftMargin=ui.dp(4);row.addView(cell,p);cells[i]=cell;}
        return row;
    }
    private void renderNetwork(){
        if(trafficCells==null)return;
        String[] names={L10n.tr("视频"),L10n.tr("音频"),L10n.tr("数据"),L10n.tr("合计")};
        for(int i=0;i<4;i++){
            RemoteNetworkStatistics.Traffic traffic=network.report==null?null:network.report.traffic[i];
            String in=RemoteNetworkStatistics.bitrate(traffic==null?-1:traffic.inbound),out=RemoteNetworkStatistics.bitrate(traffic==null?-1:traffic.outbound),loss=RemoteNetworkStatistics.loss(traffic==null?Double.NaN:traffic.loss);
            trafficCells[i][0].setText(in);trafficCells[i][1].setText(out);trafficCells[i][2].setText(loss);trafficRows[i].setContentDescription(L10n.format("{0}，接收 {1}，发送 {2}，丢包率 {3}",names[i],in,out,loss));
        }
        boolean direct=network.report!=null && network.report.mode==0
                && !network.report.localEndpoint.isEmpty() && !network.report.remoteEndpoint.isEmpty();
        if(!direct) endpointsExpanded=false;
        View modeRow=(View)networkDetails[CONNECTION_MODE].getParent();
        modeRow.setClickable(direct);
        modeRow.setFocusable(direct);
        String mode=network.mode();
        if(direct) mode+=endpointsExpanded?"  ▾":"  ▸";
        String[] values={network.fps+" FPS",network.resolution(),RemoteNetworkStatistics.latency(network.latency),
                RemoteNetworkStatistics.latency(network.rtt),mode,direct?network.report.localEndpoint:"",
                direct?network.report.remoteEndpoint:"",network.report==null?"—":network.report.srtp?L10n.tr("SRTP 已启用"):L10n.tr("未启用"),
                "Android / "+BuildConfig.VERSION_NAME,network.host,network.captureMethod.isEmpty()?"—":network.captureMethod,
                network.remoteEncoder.isEmpty()?"—":network.remoteEncoder,network.localDecoder.isEmpty()?"—":network.localDecoder};
        for(int i=LOCAL_ENDPOINT;i<=REMOTE_ENDPOINT;i++)
            ((View)networkDetails[i].getParent()).setVisibility(endpointsExpanded?VISIBLE:GONE);
        // Reassigning identical text every statistics tick restarts the marquee.
        for(int i=0;i<values.length;i++)if(!android.text.TextUtils.equals(networkDetails[i].getText(),values[i]))networkDetails[i].setText(values[i]);
        networkDetails[CONNECTION_MODE].setTextColor(direct?ui.blue:ui.ink);
        networkDetails[ENCRYPTION].setTextColor(network.report!=null&&network.report.srtp?ui.green:ui.secondary);
        encryptionLock.setVisibility(network.report!=null&&network.report.srtp?VISIBLE:GONE);encryptionOpen.setVisibility(network.report!=null&&!network.report.srtp?VISIBLE:GONE);
    }

    private int panelWidth(int width){
        width -= getPaddingLeft() + getPaddingRight();
        return Math.max(1, Math.min(width - ui.dp(16), ui.dp(440)));
    }
    private int panelHeight(int height){
        height -= getPaddingTop() + getPaddingBottom();
        float maxFrac = height < ui.dp(420) ? 0.82f : 0.64f;
        int cap = Math.max(1, Math.min(height - ui.dp(16), Math.round(height * maxFrac)));
        if (remoteList != null) return Math.min(ui.dp(566), cap);
        if (fileList != null) {
            int rows = Math.max(2, Math.min(6, fileList.getCount()));
            return Math.min(ui.dp((gameSession.isViewOnly() ? 104 : 162) + 70 * rows), cap);
        }
        // First measure every row at its natural height, then cap only to the
        // safe lower viewport so the upper remote desktop remains visible.
        LinearLayout.LayoutParams scrollParams=(LinearLayout.LayoutParams)menuScroll.getLayoutParams();
        scrollParams.height=LayoutParams.WRAP_CONTENT;scrollParams.weight=0;
        menu.measure(MeasureSpec.makeMeasureSpec(panelWidth(getMeasuredWidth()),MeasureSpec.EXACTLY),
                     MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
        int contentHeight=menu.getMeasuredHeight();
        scrollParams.height=0;scrollParams.weight=1;
        menu.forceLayout();menuScroll.forceLayout();
        return Math.min(contentHeight, cap);
    }
    private void positionMenu(){
        if(menu==null)return;
        float x = (getWidth() - menu.getWidth()) / 2f;
        float y = getHeight() - menu.getHeight() - ui.dp(8);
        menu.setX(bound(x, ui.dp(8), getWidth() - menu.getWidth() - ui.dp(8)));
        menu.setY(bound(y, ui.dp(8), getHeight() - menu.getHeight() - ui.dp(8)));
    }
    // Keep panels inside the safe area. The orb can dock beside the camera.
    @android.annotation.TargetApi(30)
    void setCutouts(DisplayCutout display, android.graphics.Insets safe, android.graphics.Insets pad) {
        setClipToPadding(false);
        setPadding(safe.left - pad.left, safe.top - pad.top, safe.right - pad.right, safe.bottom - pad.bottom);
        updateGamePadInsets();
        List<SessionCutout> next = new ArrayList<>();
        if (display != null) {
            int gap = ui.dp(4);
            for (Rect r : display.getBoundingRects()) {
                next.add(new SessionCutout(r.left - pad.left - gap, r.top - pad.top - gap,
                        r.right - pad.left + gap, r.bottom - pad.top + gap));
            }
        }
        if (!cutouts.equals(next)) {
            cutouts.clear();
            cutouts.addAll(next);
            requestLayout();
        }
    }

    private int orbTravel() {
        return Math.max(0, getHeight() - orb.getMeasuredHeight() - 2 * ui.dp(8));
    }
    private void layoutOrb() {
        int width = orb.getMeasuredWidth(), height = orb.getMeasuredHeight();
        int maxX = Math.max(0, getWidth() - width);
        int left = orbDragging ? Math.round(bound(orbDragX, 0, maxX)) : (orbDockedLeft ? 0 : maxX);
        int minTop = ui.dp(48), travel = orbTravel(), maxTop = Math.max(minTop, ui.dp(8) + travel);
        float restingY = orbFraction < 0 ? ui.dp(60) : ui.dp(8) + orbFraction * travel;
        // Avoid cutouts for this layout without changing the user's saved position.
        int top = Math.round(bound(orbDragging ? orbDragY : restingY, minTop, maxTop));
        if (gameVideo != null && gameVideo.desktopMouseCaptured()) {
            gameVideo.visibleDesktopBounds(desktopBounds);
            if (desktopBounds.width() >= width)
                left = orbDockedLeft ? desktopBounds.left : desktopBounds.right - width;
            if (desktopBounds.height() >= 3 * height) {
                minTop = desktopBounds.top + height;
                maxTop = desktopBounds.bottom - 2 * height;
                top = Math.max(minTop, Math.min(top, maxTop));
            }
        }
        if (!cutouts.isEmpty()) {
            int free = SessionCutout.orbTop(cutouts, left, top, width, height, minTop, maxTop);
            if (free >= 0) top = free;
            else {
                left = Math.max(getPaddingLeft(), Math.min(left, maxX - getPaddingRight()));
                top = Math.max(getPaddingTop(), Math.min(top, getHeight() - height - getPaddingBottom()));
            }
        }
        orb.layout(left, top, left + width, top + height);
    }
    private void setOrbIdle(boolean idle) {
        if (orbIdle == idle) return;
        orbIdle = idle;
        float halfWidth = orb.getWidth() / 2f;
        orbFace.animate().translationX(idle ? (orbDockedLeft ? -halfWidth : halfWidth) : 0)
                .alpha(idle ? 0.5f : 1f).setDuration(160)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }
    private void updateOrbIdleTimer() {
        removeCallbacks(hideIdleOrb);
        if (isAttachedToWindow() && hasWindowFocus() && !pictureInPicture &&
                orb.getVisibility() == VISIBLE && menu == null && orbMenu == null && !orbPressed && !orbHovered) {
            if (!orbIdle) postDelayed(hideIdleOrb, 3000);
        } else {
            setOrbIdle(false);
        }
    }
    private boolean orbLongPressed;
    private final Runnable orbLongPress = this::triggerOrbLongPress;
    private void triggerOrbLongPress() {
        if (!orbPressed || orbDragging || !hasWindowFocus() || !orb.isShown()) return;
        orbLongPressed = true;
        orb.performLongClick();
    }

    private void finishOrbTouch(boolean released) {
        removeCallbacks(orbLongPress);
        if (orbDragging) {
            // A resize or a cancelled gesture must not overwrite a deliberate placement.
            int travel = orbTravel();
            if (released && travel > 0) {
                orbDockedLeft = orb.getLeft() + orb.getWidth() / 2f < getWidth() / 2f;
                orbFraction = bound((orbDragY - ui.dp(8)) / travel, 0, 1);
                inputDefaults.edit().putBoolean(ORB_LEFT, orbDockedLeft).putFloat(ORB_FRACTION, orbFraction).apply();
            }
            orbDragging = false;
            layoutOrb();
            positionPrivacyNotice();
        }
        orbPressed = false;
        updateOrbIdleTimer();
    }
    private void updateAutoKeyboard() {
        if (gameSession == null) return;
        gameSession.cancelTextFocus();
        gameSession.autoKeyboard = !gameActive && !keyboard.isOpen() && inputDefaults.getBoolean(AUTO_KEYBOARD, false);
    }

    private void keyboardChanged() {
        updateAutoKeyboard();
        refreshQuickBar();
        updateDockAndOrb();
        requestLayout();
        positionMouse();
    }

    void showKeyboardForTextField() {
        if (keyboard.isOpen() || gameActive || pictureInPicture || menu != null || gameSession == null ||
                gameSession.isViewOnly() || !gameSession.autoKeyboard) return;
        android.content.res.Configuration config = getResources().getConfiguration();
        if (config.keyboard == android.content.res.Configuration.KEYBOARD_QWERTY &&
                config.hardKeyboardHidden == android.content.res.Configuration.HARDKEYBOARDHIDDEN_NO) return;
        keyboard.bringToFront();
        keyboard.open();
    }

    boolean closeKeyboard(){return keyboard.close();}
    void resetKeyboardContext(){keyboard.resetContext();}
    void keyboardInsets(int height,boolean visible,int navigation){keyboard.updateInsets(height,visible,navigation);}
    private void toggleKeyboard() {
        if (displaySwitching) return;
        keyboard.bringToFront();
        keyboard.toggle();
        updateDockAndOrb();
    }
    @android.annotation.SuppressLint("ClickableViewAccessibility") // Tap dispatches performClick; dragging is an additional action.
    private void drag(View handle,View target,Runnable tap){
        if (tap != null) handle.setOnClickListener(v -> tap.run());
        final int orbDragThreshold = Math.max(ui.dp(10), ViewConfiguration.get(getContext()).getScaledTouchSlop());
        handle.setOnTouchListener(new View.OnTouchListener() {
            float startX, startY, originX, originY;
            boolean moved;
            int pointer = -1;

            private void updateDrag(MotionEvent event, int index) {
                // Indexed raw coordinates require API 29. Both handles use translation only.
                float rawX = event.getRawX() + (event.getX(index) - event.getX());
                float rawY = event.getRawY() + (event.getY(index) - event.getY());
                float dx = rawX - startX, dy = rawY - startY;
                double distance = Math.hypot(dx, dy);
                if (target == orb) {
                    if (!orbPressed || orbLongPressed || (!moved && distance < orbDragThreshold)) return;
                    removeCallbacks(orbLongPress);
                    orbDragging = true;
                    orbDragX = originX + dx;
                    orbDragY = originY + dy;
                    if (menu != null) closeMenu();
                    layoutOrb();
                } else {
                    if (!moved && distance <= ui.dp(4)) return;
                    gameVideo.dragMouseGrip(dx, dy);
                    startX = rawX; startY = rawY;
                }
                moved = true;
                positionPrivacyNotice();
            }

            @Override public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        if (target == orb) {
                            cancelMouseInput();
                            orbPressed = true;
                            orbLongPressed = false;
                            postDelayed(orbLongPress, ViewConfiguration.getLongPressTimeout());
                            updateOrbIdleTimer();
                            originX = orb.getLeft(); originY = orb.getTop();
                        }
                        pointer = event.getPointerId(0);
                        startX = event.getRawX(); startY = event.getRawY();
                        moved = false;
                        break;
                    case MotionEvent.ACTION_POINTER_DOWN:
                        if (target == orb) { finishOrbTouch(false); pointer = -1; }
                        break;
                    case MotionEvent.ACTION_MOVE:
                        int index = event.findPointerIndex(pointer);
                        if (index >= 0) updateDrag(event, index);
                        break;
                    case MotionEvent.ACTION_POINTER_UP:
                    case MotionEvent.ACTION_UP:
                        if (event.getPointerId(event.getActionIndex()) == pointer) {
                            updateDrag(event, event.getActionIndex());
                            if (!moved && tap != null && (target != orb || (orbPressed && !orbLongPressed))) v.performClick();
                            if (target == orb) finishOrbTouch(true);
                            pointer = -1;
                        }
                        break;
                    case MotionEvent.ACTION_CANCEL:
                        if (target == orb) finishOrbTouch(false);
                        pointer = -1;
                        break;
                }
                return true;
            }
        });
    }
    void constrainPanels(){
        cancelMouseInput();
        updateDockAndOrb();
        layoutOrb();
        if(menu!=null||keyboard.isOpen())requestLayout();
        positionMouse();
        positionPrivacyNotice();
    }
    @Override protected void onMeasure(int widthSpec,int heightSpec){
        // Build the correct row count before measuring the dock and reporting its video inset.
        int availableWidth = MeasureSpec.getSize(widthSpec), availableHeight = MeasureSpec.getSize(heightSpec);
        if (dockShown() && (availableWidth != getMeasuredWidth() || availableHeight != getMeasuredHeight()))
            refreshQuickBar(availableWidth, availableHeight);
        super.onMeasure(widthSpec,heightSpec);
        boolean resized=false;
        if(menu!=null){
            // Use this traversal's viewport, including rotation/inset changes, before drawing.
            ViewGroup.LayoutParams p=menu.getLayoutParams();int width=panelWidth(getMeasuredWidth()),height=panelHeight(getMeasuredHeight());
            // panelHeight performed an unconstrained measurement; always
            // measure again with the final cap, even when it did not change.
            p.width=width;p.height=height;resized=true;
        }
        if(keyboard.isOpen()){
            LayoutParams p=(LayoutParams)keyboard.getLayoutParams();
            int height=keyboard.preferredHeight(),inset=keyboard.bottomInset();
            if(p.height!=height||p.bottomMargin!=inset){p.height=height;p.bottomMargin=inset;resized=true;}
        }
        if(resized)super.onMeasure(widthSpec,heightSpec);
    }
    @Override protected void onLayout(boolean changed,int left,int top,int right,int bottom){
        super.onLayout(changed,left,top,right,bottom);
        // Keep keyboardInset strictly tied to the soft/PC keyboard so RemoteViewport anchor math stays intact.
        // Taps beside the camera must dismiss the menu without reaching the desktop.
        if (shield != null) shield.layout(0, 0, getWidth(), getHeight());
        keyboardInsetChanged.accept(keyboard.isOpen() ? getHeight() - keyboard.getTop() : 0);
        updateDockAndOrb();
        notifyDockInset();
        layoutOrb();
        // New/rebuilt menus have real dimensions now; position them in the same frame.
        positionMenu();
        positionMouse();
        positionPrivacyNotice();
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused) { setOrbHover(false); finishOrbTouch(false); }
        else updateOrbIdleTimer();
    }
    @Override protected void onAttachedToWindow(){super.onAttachedToWindow();if(android.os.Build.VERSION.SDK_INT<30)getViewTreeObserver().addOnGlobalLayoutListener(legacyKeyboardLayout);updateOrbIdleTimer();}
    @Override protected void onDetachedFromWindow(){
        if (orbMenu != null) orbMenu.dismiss();
        orbPressed = orbDragging = orbLongPressed = false;
        removeCallbacks(orbLongPress);
        clearResizeNotice();
        removeCallbacks(hideIdleOrb);
        clearDisplayFeedback();
        getViewTreeObserver().removeOnGlobalLayoutListener(legacyKeyboardLayout);
        cancelMouseInput();
        super.onDetachedFromWindow();
    }
    @Override protected void onSizeChanged(int width,int height,int oldWidth,int oldHeight){super.onSizeChanged(width,height,oldWidth,oldHeight);post(this::constrainPanels);}
    private static float bound(float value,float min,float max){return Math.max(min,Math.min(value,Math.max(min,max)));}
}
