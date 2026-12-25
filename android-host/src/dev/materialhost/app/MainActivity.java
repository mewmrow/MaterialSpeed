package dev.materialhost.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class MainActivity extends Activity {

    private static final String PREFS = "materialhost_prefs";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private M3Palette pal;
    private String accentKey = "dynamic";
    private int port = 9000;

    private LinearLayout rootFrame, topBar, mainCol;
    private HostViews.EmblemView emblemView;
    private TextView titleTv, badgeTv;
    private HostViews.GearIconView settingsBtn;

    private LinearLayout statusCard, telCard, nicsCard;
    private TextView statusPill, activePill, toggleBtn, errTv;
    private HostViews.WavyView wavyView;

    private LinearLayout txPill, rxPill;
    private TextView txLbl, txVal, rxLbl, rxVal;
    private HostViews.DualSparklineView sparkView;

    private TextView nicsTitleTv, copyAllBtn;
    private LinearLayout nicsContainer;

    private long lastTickMs = 0, lastTx = 0, lastRx = 0;
    private final Map<String, Long> prevNicTx = new HashMap<>();
    private final Map<String, Long> prevNicRx = new HashMap<>();

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            onTelemetryTick();
            ui.postDelayed(this, 400);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        accentKey = prefs.getString("accent", M3Palette.supportsDynamic() ? "dynamic" : "violet");
        port = prefs.getInt("port", 9000);

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 101);
        }

        pal = M3Palette.resolve(this, accentKey, isSystemDark());
        setupEdgeToEdge();
        buildUi();
        applyTheme();

        HostServer srv = HostService.getServer();
        lastTickMs = System.currentTimeMillis();
        lastTx = srv.getTotalTx();
        lastRx = srv.getTotalRx();

        if (!srv.isRunning()) {
            startHostService(port);
        } else {
            port = srv.getPort();
            updateStatusUi();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        M3Palette fresh = M3Palette.resolve(this, accentKey, isSystemDark());
        if (fresh.primary != pal.primary || fresh.surface != pal.surface || fresh.dark != pal.dark) {
            pal = fresh;
            setupEdgeToEdge();
            applyTheme();
        }
        ui.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(tick);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        pal = M3Palette.resolve(this, accentKey, isSystemDark());
        setupEdgeToEdge();
        applyTheme();
    }

    private boolean isSystemDark() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    private void setupEdgeToEdge() {
        Window w = getWindow();
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) w.setNavigationBarContrastEnforced(false);
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (!pal.dark) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        w.getDecorView().setSystemUiVisibility(flags);
    }

    private int dp(float v) { return HostViews.dpx(this, v); }

    private GradientDrawable rounded(int color, float r) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(HostViews.dp(this, r));
        return gd;
    }

    private GradientDrawable roundedStroke(int color, float r, int stroke, float sw) {
        GradientDrawable gd = rounded(color, r);
        gd.setStroke(dp(sw), stroke);
        return gd;
    }

    private void addSpringPress(View v) {
        v.setOnTouchListener((view, ev) -> {
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                view.animate().scaleX(0.95f).scaleY(0.95f).setDuration(90).setInterpolator(new DecelerateInterpolator()).start();
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                view.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(new OvershootInterpolator(2.0f)).start();
            }
            return false;
        });
    }

    private void startHostService(int p) {
        Intent i = new Intent(this, HostService.class);
        i.setAction(HostService.ACTION_START);
        i.putExtra(HostService.EXTRA_PORT, p);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        ui.postDelayed(this::updateStatusUi, 300);
    }

    private void stopHostService() {
        Intent i = new Intent(this, HostService.class);
        i.setAction(HostService.ACTION_STOP);
        startService(i);
        ui.postDelayed(this::updateStatusUi, 200);
    }

    private void buildUi() {
        rootFrame = new LinearLayout(this);
        rootFrame.setOrientation(LinearLayout.VERTICAL);

        // PINNED TOP BAR
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(16), dp(12), dp(16), dp(10));
        rootFrame.addView(topBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        emblemView = new HostViews.EmblemView(this);
        LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        eLp.rightMargin = dp(10);
        topBar.addView(emblemView, eLp);

        titleTv = new TextView(this);
        titleTv.setText("MaterialHost");
        titleTv.setSingleLine(true);
        titleTv.setTextSize(19.5f);
        titleTv.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        topBar.addView(titleTv);

        badgeTv = new TextView(this);
        badgeTv.setText("Multi-NIC");
        badgeTv.setSingleLine(true);
        badgeTv.setTextSize(11f);
        badgeTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        badgeTv.setPadding(dp(9), dp(4), dp(9), dp(4));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.leftMargin = dp(8);
        topBar.addView(badgeTv, bLp);

        topBar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        settingsBtn = new HostViews.GearIconView(this);
        settingsBtn.setClickable(true);
        addSpringPress(settingsBtn);
        settingsBtn.setOnClickListener(v -> showSettingsDialog());
        topBar.addView(settingsBtn, new LinearLayout.LayoutParams(dp(38), dp(38)));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);

        mainCol = new LinearLayout(this);
        mainCol.setOrientation(LinearLayout.VERTICAL);
        mainCol.setPadding(dp(16), dp(4), dp(16), dp(28));
        scroll.addView(mainCol, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rootFrame.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        rootFrame.setOnApplyWindowInsetsListener((v, insets) -> {
            int top, bot, left, right;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                top = bars.top; bot = bars.bottom; left = bars.left; right = bars.right;
            } else {
                top = insets.getSystemWindowInsetTop(); bot = insets.getSystemWindowInsetBottom();
                left = insets.getSystemWindowInsetLeft(); right = insets.getSystemWindowInsetRight();
            }
            topBar.setPadding(left + dp(16), top + dp(10), right + dp(16), dp(10));
            mainCol.setPadding(left + dp(16), dp(4), right + dp(16), bot + dp(24));
            return insets;
        });

        // STATUS CARD
        statusCard = makeCard();
        LinearLayout stTop = new LinearLayout(this);
        stTop.setOrientation(LinearLayout.HORIZONTAL);
        stTop.setGravity(Gravity.CENTER_VERTICAL);

        statusPill = new TextView(this);
        statusPill.setSingleLine(true);
        statusPill.setTextSize(12.5f);
        statusPill.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        statusPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        stTop.addView(statusPill);

        stTop.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        activePill = new TextView(this);
        activePill.setText("0 active");
        activePill.setSingleLine(true);
        activePill.setTextSize(12f);
        activePill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        activePill.setPadding(dp(11), dp(6), dp(11), dp(6));
        stTop.addView(activePill);
        statusCard.addView(stTop);

        wavyView = new HostViews.WavyView(this);
        LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(24));
        wLp.topMargin = dp(12); wLp.bottomMargin = dp(14);
        statusCard.addView(wavyView, wLp);

        toggleBtn = new TextView(this);
        toggleBtn.setGravity(Gravity.CENTER);
        toggleBtn.setTextSize(15.5f);
        toggleBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        toggleBtn.setClickable(true);
        addSpringPress(toggleBtn);
        toggleBtn.setOnClickListener(v -> {
            if (HostService.getServer().isRunning()) stopHostService();
            else startHostService(port);
        });
        statusCard.addView(toggleBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));

        errTv = new TextView(this);
        errTv.setTextSize(12f);
        errTv.setVisibility(View.GONE);
        errTv.setPadding(0, dp(8), 0, 0);
        statusCard.addView(errTv);
        mainCol.addView(statusCard);

        // TELEMETRY CARD
        telCard = makeCard();
        LinearLayout pRow = new LinearLayout(this);
        pRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.bottomMargin = dp(12);
        telCard.addView(pRow, prLp);

        txPill = makeTelPill(pRow, "\u2193 TX (DL)", true);
        rxPill = makeTelPill(pRow, "\u2191 RX (UL)", false);

        sparkView = new HostViews.DualSparklineView(this);
        telCard.addView(sparkView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(88)));
        mainCol.addView(telCard);

        // ACTIVE ADAPTERS CARD
        nicsCard = makeCard();
        LinearLayout nHdr = new LinearLayout(this);
        nHdr.setOrientation(LinearLayout.HORIZONTAL);
        nHdr.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams nhLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nhLp.bottomMargin = dp(10);
        nicsCard.addView(nHdr, nhLp);

        nicsTitleTv = new TextView(this);
        nicsTitleTv.setText("Active Adapters");
        nicsTitleTv.setTextSize(16f);
        nicsTitleTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        nHdr.addView(nicsTitleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        copyAllBtn = new TextView(this);
        copyAllBtn.setText("Copy All IPs");
        copyAllBtn.setSingleLine(true);
        copyAllBtn.setTextSize(12f);
        copyAllBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        copyAllBtn.setPadding(dp(12), dp(7), dp(12), dp(7));
        copyAllBtn.setClickable(true);
        addSpringPress(copyAllBtn);
        copyAllBtn.setOnClickListener(v -> copyAllIps());
        nHdr.addView(copyAllBtn);

        nicsContainer = new LinearLayout(this);
        nicsContainer.setOrientation(LinearLayout.VERTICAL);
        nicsCard.addView(nicsContainer);
        mainCol.addView(nicsCard);

        setContentView(rootFrame);
        rootFrame.requestApplyInsets();
    }

    private LinearLayout makeCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        c.setLayoutParams(lp);
        return c;
    }

    private LinearLayout makeTelPill(LinearLayout parent, String label, boolean isTx) {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.VERTICAL);
        pill.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (isTx) lp.rightMargin = dp(10);
        parent.addView(pill, lp);

        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(11.5f);
        l.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        pill.addView(l);

        TextView v = new TextView(this);
        v.setText("0.0 Mbps");
        v.setSingleLine(true);
        v.setTextSize(18f);
        v.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        v.setFontFeatureSettings("tnum");
        v.setPadding(0, dp(4), 0, 0);
        pill.addView(v);

        if (isTx) { txLbl = l; txVal = v; } else { rxLbl = l; rxVal = v; }
        return pill;
    }

    private void copyAllIps() {
        List<HostServer.NicInfo> nics = HostService.getServer().getLocalNics();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < nics.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(nics.get(i).ip);
        }
        if (sb.length() > 0) {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("ips", sb.toString()));
            Toast.makeText(this, "Copied: " + sb, Toast.LENGTH_SHORT).show();
        }
    }

    private void onTelemetryTick() {
        HostServer srv = HostService.getServer();
        long now = System.currentTimeMillis();
        double dt = (now - lastTickMs) / 1000.0;
        if (dt < 0.08) return;
        lastTickMs = now;

        long tx = srv.getTotalTx(), rx = srv.getTotalRx();
        float txMbps = (float) (Math.max(0, tx - lastTx) * 8.0 / (dt * 1e6));
        float rxMbps = (float) (Math.max(0, rx - lastRx) * 8.0 / (dt * 1e6));
        lastTx = tx; lastRx = rx;

        txVal.setText(fmtSpeed(txMbps));
        rxVal.setText(fmtSpeed(rxMbps));
        activePill.setText(srv.getActiveConns() + " active");
        sparkView.push(txMbps, rxMbps);
        wavyView.setState(srv.isRunning(), txMbps + rxMbps, rxMbps > txMbps ? pal.tertiary : pal.primary);
        updateStatusUi();

        List<HostServer.NicInfo> nics = srv.getLocalNics();
        nicsContainer.removeAllViews();
        if (nics.isEmpty()) {
            TextView emp = new TextView(this);
            emp.setText("No active LAN interfaces");
            emp.setTextSize(13f);
            emp.setTextColor(pal.onSurfaceVariant);
            emp.setPadding(dp(4), dp(8), dp(4), dp(8));
            nicsContainer.addView(emp);
            return;
        }
        for (HostServer.NicInfo n : nics) {
            long ptx = prevNicTx.containsKey(n.ip) ? prevNicTx.get(n.ip) : n.txBytes;
            long prx = prevNicRx.containsKey(n.ip) ? prevNicRx.get(n.ip) : n.rxBytes;
            float nTx = (float) (Math.max(0, n.txBytes - ptx) * 8.0 / (dt * 1e6));
            float nRx = (float) (Math.max(0, n.rxBytes - prx) * 8.0 / (dt * 1e6));
            prevNicTx.put(n.ip, n.txBytes);
            prevNicRx.put(n.ip, n.rxBytes);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            row.setBackground(rounded(pal.surfaceHigh, 16));
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.bottomMargin = dp(8);
            row.setLayoutParams(rLp);

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            TextView ipTv = new TextView(this);
            ipTv.setText(n.ip);
            ipTv.setSingleLine(true);
            ipTv.setTextSize(14f);
            ipTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            ipTv.setFontFeatureSettings("tnum");
            ipTv.setTextColor(pal.onSurface);
            left.addView(ipTv);

            TextView ifTv = new TextView(this);
            ifTv.setText(n.iface + "  ·  tap to copy");
            ifTv.setSingleLine(true);
            ifTv.setTextSize(11f);
            ifTv.setTextColor(pal.onSurfaceVariant);
            left.addView(ifTv);
            row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout right = new LinearLayout(this);
            right.setOrientation(LinearLayout.VERTICAL);
            right.setGravity(Gravity.END);
            TextView tTv = new TextView(this);
            tTv.setText("\u2193 " + fmtSpeed(nTx));
            tTv.setTextSize(12f);
            tTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tTv.setFontFeatureSettings("tnum");
            tTv.setTextColor(pal.primary);
            right.addView(tTv);

            TextView rTv = new TextView(this);
            rTv.setText("\u2191 " + fmtSpeed(nRx));
            rTv.setTextSize(12f);
            rTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            rTv.setFontFeatureSettings("tnum");
            rTv.setTextColor(pal.tertiary);
            right.addView(rTv);
            row.addView(right);

            final String copyIp = n.ip;
            row.setClickable(true);
            row.setOnClickListener(v -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("ip", copyIp));
                Toast.makeText(this, "Copied " + copyIp, Toast.LENGTH_SHORT).show();
            });
            nicsContainer.addView(row);
        }
    }

    private void updateStatusUi() {
        HostServer srv = HostService.getServer();
        boolean run = srv.isRunning();
        if (run) {
            statusPill.setText("\u25CF Running \u00B7 :" + srv.getPort());
            statusPill.setBackground(rounded(pal.primaryContainer, 16));
            statusPill.setTextColor(pal.onPrimaryContainer);
            toggleBtn.setText("\u25A0  Stop Host");
            toggleBtn.setBackground(rounded(pal.tertiaryContainer, 16));
            toggleBtn.setTextColor(pal.onTertiaryContainer);
        } else {
            statusPill.setText("\u25CF Stopped");
            statusPill.setBackground(rounded(pal.surfaceHigh, 16));
            statusPill.setTextColor(pal.onSurfaceVariant);
            toggleBtn.setText("\u25B6  Start Host");
            toggleBtn.setBackground(rounded(pal.primary, 26));
            toggleBtn.setTextColor(pal.onPrimary);
        }
        if (srv.getLastError() != null) {
            errTv.setText(srv.getLastError());
            errTv.setVisibility(View.VISIBLE);
        } else {
            errTv.setVisibility(View.GONE);
        }
    }

    private void applyTheme() {
        rootFrame.setBackgroundColor(pal.surface);
        emblemView.setColors(pal.primaryContainer, pal.onPrimaryContainer, pal.primary);
        titleTv.setTextColor(pal.onSurface);
        badgeTv.setBackground(rounded(pal.secondaryContainer, 12));
        badgeTv.setTextColor(pal.onSecondaryContainer);
        settingsBtn.setColors(pal.surfaceHigh, pal.onSurface);

        statusCard.setBackground(rounded(pal.surfaceContainer, 28));
        telCard.setBackground(rounded(pal.surfaceContainer, 28));
        nicsCard.setBackground(rounded(pal.surfaceContainer, 28));

        activePill.setBackground(rounded(pal.surfaceHigh, 16));
        activePill.setTextColor(pal.onSurfaceVariant);
        errTv.setTextColor(pal.tertiary);

        txPill.setBackground(rounded(pal.primaryContainer, 18));
        txLbl.setTextColor(pal.onPrimaryContainer);
        txVal.setTextColor(pal.onPrimaryContainer);
        rxPill.setBackground(rounded(pal.tertiaryContainer, 18));
        rxLbl.setTextColor(pal.onTertiaryContainer);
        rxVal.setTextColor(pal.onTertiaryContainer);
        sparkView.setColors(pal.surfaceHigh, pal.primary, pal.tertiary);

        nicsTitleTv.setTextColor(pal.onSurface);
        copyAllBtn.setBackground(rounded(pal.primaryContainer, 16));
        copyAllBtn.setTextColor(pal.onPrimaryContainer);

        updateStatusUi();
    }

    private void showSettingsDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(22), dp(14), dp(22), dp(26));

        final View handle = new View(this);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(dp(38), dp(4));
        hLp.gravity = Gravity.CENTER_HORIZONTAL; hLp.bottomMargin = dp(16);
        sheet.addView(handle, hLp);

        final TextView hdr = new TextView(this);
        hdr.setText("Settings");
        hdr.setTextSize(20f);
        hdr.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.bottomMargin = dp(18);
        sheet.addView(hdr, tLp);

        final List<TextView> labels = new ArrayList<>();
        labels.add(addLbl(sheet, "THEME COLOR"));
        LinearLayout swRow = new LinearLayout(this);
        swRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swLp.bottomMargin = dp(18);
        sheet.addView(swRow, swLp);

        final String[] keys = M3Palette.supportsDynamic()
            ? new String[]{"dynamic", "violet", "blue", "teal", "coral", "green"}
            : new String[]{"violet", "blue", "teal", "coral", "green"};
        final String[] names = M3Palette.supportsDynamic()
            ? new String[]{"System", "Violet", "Blue", "Teal", "Coral", "Green"}
            : new String[]{"Violet", "Blue", "Teal", "Coral", "Green"};
        final List<View> circles = new ArrayList<>();
        final List<TextView> cNames = new ArrayList<>();

        labels.add(addLbl(sheet, "HOST PORT"));
        LinearLayout pRow = new LinearLayout(this);
        pRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pLp.bottomMargin = dp(20);
        sheet.addView(pRow, pLp);

        final EditText portEt = new EditText(this);
        portEt.setText(String.valueOf(port));
        portEt.setInputType(InputType.TYPE_CLASS_NUMBER);
        portEt.setSingleLine(true);
        portEt.setTextSize(14f);
        portEt.setFontFeatureSettings("tnum");
        portEt.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams peLp = new LinearLayout.LayoutParams(dp(96), ViewGroup.LayoutParams.WRAP_CONTENT);
        peLp.rightMargin = dp(8);
        pRow.addView(portEt, peLp);

        final int[] presets = {9000, 8989, 5201};
        final List<TextView> pChips = new ArrayList<>();
        for (int pp : presets) {
            final int pv = pp;
            TextView ch = new TextView(this);
            ch.setText(String.valueOf(pp));
            ch.setGravity(Gravity.CENTER);
            ch.setSingleLine(true);
            ch.setTextSize(13f);
            ch.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            ch.setPadding(dp(8), dp(10), dp(8), dp(10));
            ch.setClickable(true);
            ch.setOnClickListener(v -> {
                port = pv;
                portEt.setText(String.valueOf(pv));
                for (int j = 0; j < pChips.size(); j++) {
                    boolean s = presets[j] == port;
                    pChips.get(j).setBackground(rounded(s ? pal.primary : pal.surfaceHigh, 14));
                    pChips.get(j).setTextColor(s ? pal.onPrimary : pal.onSurface);
                }
            });
            pChips.add(ch);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.rightMargin = dp(6);
            pRow.addView(ch, clp);
        }

        final TextView doneBtn = new TextView(this);
        doneBtn.setText("Apply & Save");
        doneBtn.setGravity(Gravity.CENTER);
        doneBtn.setTextSize(15f);
        doneBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        doneBtn.setPadding(dp(16), dp(14), dp(16), dp(14));
        doneBtn.setClickable(true);
        addSpringPress(doneBtn);
        doneBtn.setOnClickListener(v -> {
            try {
                int parsed = Integer.parseInt(portEt.getText().toString().trim());
                if (parsed >= 1 && parsed <= 65535 && parsed != port) {
                    port = parsed;
                    prefs.edit().putInt("port", port).apply();
                    if (HostService.getServer().isRunning()) startHostService(port);
                } else if (parsed >= 1 && parsed <= 65535) {
                    prefs.edit().putInt("port", port).apply();
                    if (HostService.getServer().isRunning() && HostService.getServer().getPort() != port) startHostService(port);
                }
            } catch (Throwable ignored) {}
            dlg.dismiss();
        });
        sheet.addView(doneBtn);

        final Runnable styleSheet = () -> {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(pal.surfaceContainer);
            float r = HostViews.dp(this, 28f);
            bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
            sheet.setBackground(bg);
            handle.setBackground(rounded(pal.outlineVariant, 3));
            hdr.setTextColor(pal.onSurface);
            for (TextView l : labels) l.setTextColor(pal.onSurfaceVariant);
            for (int i = 0; i < keys.length; i++) {
                M3Palette sm = M3Palette.resolve(this, keys[i], pal.dark);
                boolean sel = keys[i].equals(accentKey);
                circles.get(i).setBackground(sel ? roundedStroke(sm.primary, 17, pal.onSurface, 2.5f) : rounded(sm.primary, 17));
                cNames.get(i).setTextColor(sel ? pal.onSurface : pal.onSurfaceVariant);
            }
            portEt.setBackground(rounded(pal.surfaceHigh, 14));
            portEt.setTextColor(pal.onSurface);
            for (int j = 0; j < pChips.size(); j++) {
                boolean s = presets[j] == port;
                pChips.get(j).setBackground(rounded(s ? pal.primary : pal.surfaceHigh, 14));
                pChips.get(j).setTextColor(s ? pal.onPrimary : pal.onSurface);
            }
            doneBtn.setBackground(rounded(pal.primary, 24));
            doneBtn.setTextColor(pal.onPrimary);
        };

        for (int i = 0; i < keys.length; i++) {
            final String k = keys[i];
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setClickable(true);
            View c = new View(this);
            item.addView(c, new LinearLayout.LayoutParams(dp(34), dp(34)));
            circles.add(c);
            TextView nm = new TextView(this);
            nm.setText(names[i]); nm.setSingleLine(true); nm.setTextSize(10.5f); nm.setPadding(0, dp(5), 0, 0);
            item.addView(nm);
            cNames.add(nm);
            item.setOnClickListener(v -> {
                accentKey = k;
                prefs.edit().putString("accent", k).apply();
                pal = M3Palette.resolve(this, accentKey, isSystemDark());
                applyTheme();
                styleSheet.run();
            });
            swRow.addView(item, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        styleSheet.run();
        dlg.setContentView(sheet);
        Window dw = dlg.getWindow();
        if (dw != null) {
            dw.setBackgroundDrawableResource(android.R.color.transparent);
            dw.setGravity(Gravity.BOTTOM);
            dw.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
        }
        dlg.show();
    }

    private TextView addLbl(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(11f);
        tv.setLetterSpacing(0.08f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        parent.addView(tv, lp);
        return tv;
    }

    private static String fmtSpeed(float m) {
        if (m >= 1000f) return String.format(Locale.US, "%.2f Gbps", m / 1000.0);
        return String.format(Locale.US, "%.1f Mbps", m);
    }
}
