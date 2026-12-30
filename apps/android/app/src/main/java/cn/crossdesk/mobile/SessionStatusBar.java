package cn.crossdesk.mobile;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Persistent top floating pill showing real connection, view-only, mic, and host-confirmed privacy status. */
@android.annotation.SuppressLint("ViewConstructor")
final class SessionStatusBar extends LinearLayout {
    private final MobileUi ui;
    private final LinearLayout viewOnlyChip, micChip, networkChip, privacyChip;
    private final View networkDot, privacyDivider;
    private final TextView networkText, privacyText, displayChip;
    private boolean wantsDisplay;
    private final MobileUi.Icon privacyIcon;

    private String lastNetworkLabel = "", lastPrivacyLabel = "";
    private int lastDotColor, lastPrivacyColor, lastPrivacyBg;
    private boolean lastPrivacyAlert;

    SessionStatusBar(Context context, MobileUi ui, Runnable onNetworkClick,
                     Runnable onPrivacyClick, Runnable onStopMic,
                     Runnable onDisplayTap, Runnable onDisplayLongPress, OnGenericMotionListener consumeMouse) {
        super(context);
        this.ui = ui;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setMinimumHeight(ui.dp(36));
        setPadding(ui.dp(6), ui.dp(2), ui.dp(6), ui.dp(2));
        GradientDrawable bg = ui.background(0xD9161D29, 18);
        bg.setStroke(Math.max(1, ui.dp(0.75f)), 0x40FFFFFF);
        setBackground(bg);
        setElevation(ui.dp(4));
        setClickable(true);
        setOnGenericMotionListener(consumeMouse);

        viewOnlyChip = ui.row();
        viewOnlyChip.setPadding(ui.dp(6), 0, ui.dp(6), 0);
        viewOnlyChip.addView(ui.icon("monitor_eye", 0xFF93C5FD), ui.size(13, 13));
        TextView viewOnlyText = ui.text(L10n.tr("仅观看"), 11, true);
        viewOnlyText.setTextColor(0xFFBFDBFE);
        viewOnlyText.setSingleLine(true);
        viewOnlyText.setPadding(ui.dp(4), 0, 0, 0);
        viewOnlyChip.addView(viewOnlyText);
        viewOnlyChip.setVisibility(GONE);
        addView(viewOnlyChip, ui.size(-2, 32));

        micChip = ui.row();
        micChip.setPadding(ui.dp(7), 0, ui.dp(7), 0);
        micChip.setBackground(ui.background(0xD9D63026, 13));
        micChip.addView(ui.icon("microphone", Color.WHITE), ui.size(12, 12));
        TextView micText = ui.text(L10n.tr("麦开"), 11, true);
        micText.setTextColor(Color.WHITE);
        micText.setSingleLine(true);
        micText.setPadding(ui.dp(3), 0, 0, 0);
        micChip.addView(micText);
        micChip.setContentDescription(L10n.tr("停止共享麦克风"));
        micChip.setClickable(true);
        micChip.setFocusable(true);
        micChip.setOnClickListener(v -> onStopMic.run());
        micChip.setVisibility(GONE);
        LinearLayout.LayoutParams micParams = ui.size(-2, 26);
        micParams.setMarginStart(ui.dp(3));
        micParams.setMarginEnd(ui.dp(3));
        addView(micChip, micParams);

        networkChip = ui.row();
        networkChip.setPadding(ui.dp(8), 0, ui.dp(8), 0);
        networkChip.setClickable(true);
        networkChip.setFocusable(true);
        networkChip.setContentDescription(L10n.tr("查看网络状态"));
        networkChip.setOnClickListener(v -> onNetworkClick.run());
        networkDot = new View(context);
        networkChip.addView(networkDot, ui.size(7, 7));
        networkText = ui.text(L10n.tr("连接中"), 11, true);
        networkText.setTextColor(Color.WHITE);
        networkText.setFontFeatureSettings("tnum");
        networkText.setSingleLine(true);
        networkText.setPadding(ui.dp(5), 0, 0, 0);
        networkChip.addView(networkText);
        addView(networkChip, ui.size(-2, 32));

        privacyDivider = new View(context);
        privacyDivider.setBackgroundColor(0x38FFFFFF);
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(Math.max(1, ui.dp(1)), ui.dp(14));
        dividerParams.setMarginStart(ui.dp(2));
        dividerParams.setMarginEnd(ui.dp(2));
        addView(privacyDivider, dividerParams);

        privacyChip = ui.row();
        privacyChip.setPadding(ui.dp(8), 0, ui.dp(8), 0);
        privacyChip.setClickable(true);
        privacyChip.setFocusable(true);
        privacyChip.setOnClickListener(v -> onPrivacyClick.run());
        privacyIcon = ui.icon("eye", 0xFFCBD5E1);
        privacyChip.addView(privacyIcon, ui.size(13, 13));
        privacyText = ui.text(L10n.tr("待确认"), 11, true);
        privacyText.setTextColor(0xFFCBD5E1);
        privacyText.setSingleLine(true);
        privacyText.setPadding(ui.dp(4), 0, 0, 0);
        privacyChip.addView(privacyText);
        addView(privacyChip, ui.size(-2, 28));

        displayChip = ui.text("", 11, true);
        displayChip.setTextColor(Color.WHITE);
        displayChip.setGravity(Gravity.CENTER);
        displayChip.setSingleLine(true);
        displayChip.setPadding(ui.dp(8), 0, ui.dp(8), 0);
        displayChip.setBackground(ui.background(0x403B82F6, 13));
        displayChip.setFocusable(true);
        displayChip.setOnClickListener(v -> onDisplayTap.run());
        displayChip.setOnLongClickListener(v -> { onDisplayLongPress.run(); return true; });
        displayChip.setVisibility(GONE);
        addView(displayChip, ui.size(-2, 26));
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        // Measure natural widths first. Never take space from the mic or privacy controls.
        boolean fits = wantsDisplay;
        if (fits && MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED) {
            int available = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child != displayChip && child.getVisibility() == GONE) continue;
                LayoutParams lp = (LayoutParams) child.getLayoutParams();
                child.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), heightSpec);
                available -= (lp.width >= 0 ? lp.width : child.getMeasuredWidth())
                        + lp.getMarginStart() + lp.getMarginEnd();
            }
            fits = available >= 0;
        }
        displayChip.setVisibility(fits ? VISIBLE : GONE);
        super.onMeasure(widthSpec, heightSpec);
    }

    void update(RemoteNetworkStatistics.Snapshot net, RemotePrivacyScreen privacy,
                boolean viewOnly, boolean micSharing, long now, boolean collapsed,
                int displayCount, int selectedDisplay, boolean displaySwitching) {
        boolean show = collapsed && displayCount > 1;
        if (show != wantsDisplay) { wantsDisplay = show; requestLayout(); }
        if (show) {
            String label = displaySwitching ? L10n.tr("切换中…")
                    : L10n.format("屏{0}/{1}", selectedDisplay + 1, displayCount);
            if (!TextUtils.equals(displayChip.getText(), label)) {
                displayChip.setText(label);
                displayChip.setContentDescription(SessionQuickBar.displayDescription(
                        selectedDisplay, displayCount, displaySwitching));
                requestLayout();
            }
            displayChip.setEnabled(!displaySwitching);
        }
        viewOnlyChip.setVisibility(viewOnly ? VISIBLE : GONE);
        micChip.setVisibility(micSharing ? VISIBLE : GONE);

        String netLabel;
        int dotColor;
        if (net == null || net.report == null) {
            netLabel = L10n.tr("延迟 --");
            dotColor = 0xFF94A3B8;
        } else {
            String prefix = net.report.mode == 0 ? L10n.tr("直连")
                    : net.report.mode == 1 ? L10n.tr("中继") : L10n.tr("已连");
            boolean hasRtt = Double.isFinite(net.rtt) && net.rtt >= 0;
            netLabel = hasRtt ? prefix + " · " + RemoteNetworkStatistics.latency(net.rtt) : prefix;
            if (!hasRtt) dotColor = 0xFF34D399;
            else if (net.rtt < 80) dotColor = 0xFF34D399;
            else if (net.rtt < 160) dotColor = 0xFFFBBF24;
            else dotColor = 0xFFF87171;
        }
        if (!TextUtils.equals(lastNetworkLabel, netLabel)) {
            lastNetworkLabel = netLabel;
            networkText.setText(netLabel);
            networkChip.setContentDescription(L10n.tr("网络状态") + "，" + netLabel);
        }
        if (lastDotColor != dotColor) {
            lastDotColor = dotColor;
            networkDot.setBackground(ui.background(dotColor, 4));
        }

        boolean showPrivacy = privacy != null && privacy.desktopAvailable();
        privacyDivider.setVisibility(showPrivacy ? VISIBLE : GONE);
        privacyChip.setVisibility(showPrivacy ? VISIBLE : GONE);
        if (!showPrivacy) return;

        privacy.tick(now);
        boolean fresh = privacy.fresh(now);
        String pLabel;
        String iconName;
        int fg;
        int bgColor = Color.TRANSPARENT;
        boolean alert = false;

        if (privacy.unlockNotice) {
            pLabel = L10n.tr("已解除");
            iconName = "eye";
            fg = Color.WHITE;
            bgColor = 0xFFD97706;
            alert = true;
        } else if (privacy.enabled(now)) {
            pLabel = L10n.tr("已保护");
            iconName = "eye_off";
            fg = 0xFF34D399;
            bgColor = 0x2E10B981;
        } else if (fresh && privacy.state == 2) {
            pLabel = L10n.tr("开启中");
            iconName = "eye_off";
            fg = 0xFF93C5FD;
            bgColor = 0x2E3B82F6;
        } else if (fresh && privacy.state == 4) {
            pLabel = L10n.tr("关闭中");
            iconName = "eye";
            fg = 0xFFFBBF24;
            bgColor = 0x2EF59E0B;
        } else if (privacy.pending) {
            pLabel = L10n.tr("开启中");
            iconName = "eye_off";
            fg = 0xFF93C5FD;
            bgColor = 0x2E3B82F6;
        } else if (fresh && privacy.state == 5) {
            pLabel = L10n.tr("保护异常");
            iconName = "eye";
            fg = 0xFFFCA5A5;
            bgColor = 0x3DEF4444;
            alert = true;
        } else if (fresh && (!privacy.supported || privacy.state == 0)) {
            pLabel = L10n.tr("不支持");
            iconName = "eye";
            fg = 0xFF94A3B8;
        } else if (fresh && privacy.supported && privacy.state == 1 && !privacy.active()) {
            pLabel = L10n.tr("未保护");
            iconName = "eye";
            fg = 0xFFFBBF24;
            bgColor = 0x26F59E0B;
        } else {
            pLabel = L10n.tr("待确认");
            iconName = "eye";
            fg = 0xFFCBD5E1;
        }

        if (!TextUtils.equals(lastPrivacyLabel, pLabel) || lastPrivacyColor != fg
                || lastPrivacyBg != bgColor || lastPrivacyAlert != alert) {
            lastPrivacyLabel = pLabel;
            lastPrivacyColor = fg;
            lastPrivacyBg = bgColor;
            lastPrivacyAlert = alert;
            privacyIcon.setName(iconName);
            privacyIcon.setColor(fg);
            privacyText.setText(pLabel);
            privacyText.setTextColor(fg);
            privacyChip.setBackground(bgColor == Color.TRANSPARENT ? null : ui.background(bgColor, 14));
            privacyChip.setContentDescription(L10n.tr("隐私屏") + "，" + pLabel + "，" + L10n.tr("点击查看详情"));
        }
    }
}
