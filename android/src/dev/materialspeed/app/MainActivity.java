package dev.materialspeed.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsetsController;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class MainActivity extends Activity {
    private static final String PREFS = "materialspeed_prefs";

    private SpeedHttpServer server;
    private M3Palette pal;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private String paletteKey = "violet";
    private String selectedBindIp = "0.0.0.0";
    private String selectedQrUrl = "";
    private long lastTx = 0, lastRx = 0, lastTickMs = 0;
    private float curTxMbps = 0f, curRxMbps = 0f;

    // UI References
    private LinearLayout rootLayout;
    private CustomViews.EmblemView emblemView;
    private TextView titleView, serverPillView, settingsBtnView;

    private LinearLayout statusCard, netCard, cfgCard, accessCard, telCard, histCard;
    private TextView statusPillView, activePillView, toggleBtnView;
    private CustomViews.WavyView wavyView;

    private TextView netTitleView, lblBindView, bindPickerView, refreshBtnView, lblPortView, applyBtnView, errView;
    private EditText portInput;
    private final List<TextView> portChips = new ArrayList<>();

    private TextView cfgTitleView, lblStreamsView, lblDurView, lblChunkView;
    private final Map<Integer, TextView> streamChips = new LinkedHashMap<>();
    private final Map<Integer, TextView> durChips = new LinkedHashMap<>();
    private final Map<Integer, TextView> chunkChips = new LinkedHashMap<>();

    private TextView accessTitleView, qrCaptionView;
    private LinearLayout urlListLayout;
    private FrameLayout qrCardFrame;
    private CustomViews.QrView qrView;

    private LinearLayout txPill, rxPill;
    private TextView txLbl, txVal, rxLbl, rxVal;
    private CustomViews.SparklineView sparkView;

    private TextView histTitleView, clearHistBtnView;
    private LinearLayout histListLayout;

    private final Runnable waveTick = new Runnable() {
        @Override public void run() {
            if (wavyView != null && pal != null) {
                int col = curRxMbps > curTxMbps ? pal.tertiary : pal.primary;
                wavyView.setState(server.isRunning(), curTxMbps + curRxMbps, col, pal.surfaceHighest);
            }
            handler.postDelayed(this, 33);
        }
    };

    private final Runnable telemetryTick = new Runnable() {
        @Override public void run() {
            long now = System.currentTimeMillis();
            double dt = (now - lastTickMs) / 1000.0;
            if (dt >= 0.08) {
                lastTickMs = now;
                long tx = server.getTotalTx();
                long rx = server.getTotalRx();
                curTxMbps = (float) ((Math.max(0, tx - lastTx) * 8.0) / (dt * 1e6));
                curRxMbps = (float) ((Math.max(0, rx - lastRx) * 8.0) / (dt * 1e6));
                lastTx = tx; lastRx = rx;

                txVal.setText(formatMbps(curTxMbps));
                rxVal.setText(formatMbps(curRxMbps));
                activePillView.setText(server.getActiveConns() + " active");
                sparkView.push(curTxMbps, curRxMbps);
                updateStatusUi();
                if (SpeedService.getLastError() != null) {
                    errView.setText(SpeedService.getLastError());
                    errView.setVisibility(View.VISIBLE);
                } else {
                    errView.setVisibility(View.GONE);
                }
            }
            handler.postDelayed(this, 400);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        server = SpeedService.getServer(this);
        loadPrefs();
        server.setOnResultListener(() -> handler.post(this::refreshHistory));

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 101);
        }

        pal = M3Palette.resolve(this, paletteKey, isSystemDark());
        server.config.palette = pal.closestWebKey();
        buildUi();
        applyTheme();

        lastTickMs = System.currentTimeMillis();
        lastTx = server.getTotalTx();
        lastRx = server.getTotalRx();

        if (!server.isRunning()) {
            startServer(selectedBindIp, getPortFromInput());
        } else {
            selectedBindIp = server.getBindIp();
            portInput.setText(String.valueOf(server.getPort()));
            updateStatusUi();
            refreshUrls();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if ("dynamic".equals(paletteKey)) {
            applyTheme();
        }
        handler.post(waveTick);
        handler.post(telemetryTick);
        refreshHistory();
        refreshUrls();
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(waveTick);
        handler.removeCallbacks(telemetryTick);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyTheme();
    }

    private boolean isSystemDark() {
        int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable roundBg(int color, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(dp(radiusDp));
        return gd;
    }

    private void loadPrefs() {
        try {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            paletteKey = p.getString("palette", M3Palette.supportsDynamic() ? "dynamic" : "violet");
            selectedBindIp = p.getString("bind", "0.0.0.0");
            if (selectedBindIp == null || selectedBindIp.trim().isEmpty()) selectedBindIp = "0.0.0.0";
            server.config.palette = M3Palette.resolve(this, paletteKey, isSystemDark()).closestWebKey();
            server.config.pageTitle = p.getString("title", "MaterialSpeed");
            server.config.serverBadge = p.getString("badge", "");
            server.config.defaultUnit = p.getString("unit", "mbps");
            server.config.streams = p.getInt("streams", 8);
            server.config.duration = p.getInt("duration", 10);
            server.config.dlChunkMb = p.getInt("chunk", 32);
        } catch (Throwable ignored) {
            paletteKey = M3Palette.supportsDynamic() ? "dynamic" : "violet";
            selectedBindIp = "0.0.0.0";
        }
    }

    private void savePrefs() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString("palette", paletteKey)
            .putString("bind", selectedBindIp)
            .putString("title", server.config.pageTitle)
            .putString("badge", server.config.serverBadge)
            .putString("unit", server.config.defaultUnit)
            .putInt("streams", server.config.streams)
            .putInt("duration", server.config.duration)
            .putInt("chunk", server.config.dlChunkMb)
            .putInt("port", getPortFromInput())
            .apply();
    }

    private int getPortFromInput() {
        if (portInput == null) return getSharedPreferences(PREFS, MODE_PRIVATE).getInt("port", 8989);
        try {
            int p = Integer.parseInt(portInput.getText().toString().trim());
            return (p >= 1 && p <= 65535) ? p : 8989;
        } catch (Exception e) {
            return 8989;
        }
    }

    private void startServer(String bind, int port) {
        Intent i = new Intent(this, SpeedService.class);
        i.setAction(SpeedService.ACTION_START);
        i.putExtra(SpeedService.EXTRA_BIND, bind);
        i.putExtra(SpeedService.EXTRA_PORT, port);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        } catch (Throwable ignored) {
            try { startService(i); } catch (Throwable ignored2) {}
        }
        handler.postDelayed(() -> {
            if (server.isRunning()) {
                selectedBindIp = server.getBindIp();
                if (bindPickerView != null) bindPickerView.setText(selectedBindIp);
            }
            updateStatusUi();
            refreshUrls();
        }, 350);
    }

    private void stopServer() {
        Intent i = new Intent(this, SpeedService.class);
        i.setAction(SpeedService.ACTION_STOP);
        try { startService(i); } catch (Throwable ignored) { server.stop(); }
        handler.postDelayed(this::updateStatusUi, 200);
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setFitsSystemWindows(true);

        rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);
        rootLayout.setPadding(dp(16), dp(14), dp(16), dp(28));
        scroll.addView(rootLayout);

        // ---------- TOP APP BAR ----------
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.bottomMargin = dp(14);
        topBar.setLayoutParams(topLp);

        emblemView = new CustomViews.EmblemView(this);
        LinearLayout.LayoutParams embLp = new LinearLayout.LayoutParams(dp(42), dp(42));
        embLp.rightMargin = dp(12);
        topBar.addView(emblemView, embLp);

        titleView = new TextView(this);
        titleView.setText("MaterialSpeed");
        titleView.setTextSize(21);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        topBar.addView(titleView);

        serverPillView = new TextView(this);
        serverPillView.setText("Server");
        serverPillView.setTextSize(11);
        serverPillView.setTypeface(Typeface.DEFAULT_BOLD);
        serverPillView.setPadding(dp(10), dp(4), dp(10), dp(4));
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spLp.leftMargin = dp(10);
        topBar.addView(serverPillView, spLp);

        View spacer = new View(this);
        topBar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        settingsBtnView = new TextView(this);
        settingsBtnView.setText("\u2699");
        settingsBtnView.setTextSize(20);
        settingsBtnView.setGravity(Gravity.CENTER);
        settingsBtnView.setOnClickListener(v -> showSettingsDialog());
        topBar.addView(settingsBtnView, new LinearLayout.LayoutParams(dp(42), dp(42)));
        rootLayout.addView(topBar);

        // ---------- STATUS CARD ----------
        statusCard = makeCard();
        LinearLayout stTop = new LinearLayout(this);
        stTop.setOrientation(LinearLayout.HORIZONTAL);
        stTop.setGravity(Gravity.CENTER_VERTICAL);

        statusPillView = new TextView(this);
        statusPillView.setText("Stopped");
        statusPillView.setTextSize(12.5f);
        statusPillView.setTypeface(Typeface.DEFAULT_BOLD);
        statusPillView.setPadding(dp(14), dp(6), dp(14), dp(6));
        stTop.addView(statusPillView);

        stTop.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        activePillView = new TextView(this);
        activePillView.setText("0 active");
        activePillView.setTextSize(11.5f);
        activePillView.setTypeface(Typeface.DEFAULT_BOLD);
        activePillView.setPadding(dp(11), dp(6), dp(11), dp(6));
        stTop.addView(activePillView);
        statusCard.addView(stTop);

        wavyView = new CustomViews.WavyView(this);
        LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(26));
        wLp.topMargin = dp(12);
        wLp.bottomMargin = dp(12);
        statusCard.addView(wavyView, wLp);

        toggleBtnView = new TextView(this);
        toggleBtnView.setText("Start Server");
        toggleBtnView.setTextSize(15.5f);
        toggleBtnView.setTypeface(Typeface.DEFAULT_BOLD);
        toggleBtnView.setGravity(Gravity.CENTER);
        toggleBtnView.setOnClickListener(v -> {
            if (server.isRunning()) stopServer();
            else { savePrefs(); startServer(selectedBindIp, getPortFromInput()); }
        });
        statusCard.addView(toggleBtnView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
        rootLayout.addView(statusCard);

        // ---------- ACCESS & QR CARD ----------
        accessCard = makeCard();
        accessTitleView = makeCardTitle("URLs");
        accessCard.addView(accessTitleView);

        urlListLayout = new LinearLayout(this);
        urlListLayout.setOrientation(LinearLayout.VERTICAL);
        accessCard.addView(urlListLayout);

        LinearLayout qrCenter = new LinearLayout(this);
        qrCenter.setOrientation(LinearLayout.VERTICAL);
        qrCenter.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams qcLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qcLp.topMargin = dp(10);
        qrCenter.setLayoutParams(qcLp);

        qrCardFrame = new FrameLayout(this);
        qrCardFrame.setPadding(dp(10), dp(10), dp(10), dp(10));
        qrCardFrame.setBackground(roundBg(Color.WHITE, 20));
        qrView = new CustomViews.QrView(this);
        qrCardFrame.addView(qrView, new FrameLayout.LayoutParams(dp(146), dp(146)));
        qrCenter.addView(qrCardFrame, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        qrCaptionView = new TextView(this);
        qrCaptionView.setTextSize(11.5f);
        qrCaptionView.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams capLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        capLp.topMargin = dp(6);
        qrCenter.addView(qrCaptionView, capLp);
        accessCard.addView(qrCenter);
        rootLayout.addView(accessCard);

        // ---------- LIVE TRAFFIC CARD ----------
        telCard = makeCard();
        LinearLayout pillsRow = new LinearLayout(this);
        pillsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.bottomMargin = dp(10);
        pillsRow.setLayoutParams(prLp);

        txPill = new LinearLayout(this);
        txPill.setOrientation(LinearLayout.VERTICAL);
        txPill.setPadding(dp(14), dp(10), dp(14), dp(10));
        txLbl = new TextView(this); txLbl.setText("\u2193 TX"); txLbl.setTextSize(11); txLbl.setTypeface(Typeface.DEFAULT_BOLD);
        txVal = new TextView(this); txVal.setText("0.0 Mbps"); txVal.setTextSize(17); txVal.setTypeface(Typeface.DEFAULT_BOLD);
        txPill.addView(txLbl); txPill.addView(txVal);
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p1.rightMargin = dp(8);
        pillsRow.addView(txPill, p1);

        rxPill = new LinearLayout(this);
        rxPill.setOrientation(LinearLayout.VERTICAL);
        rxPill.setPadding(dp(14), dp(10), dp(14), dp(10));
        rxLbl = new TextView(this); rxLbl.setText("\u2191 RX"); rxLbl.setTextSize(11); rxLbl.setTypeface(Typeface.DEFAULT_BOLD);
        rxVal = new TextView(this); rxVal.setText("0.0 Mbps"); rxVal.setTextSize(17); rxVal.setTypeface(Typeface.DEFAULT_BOLD);
        rxPill.addView(rxLbl); rxPill.addView(rxVal);
        pillsRow.addView(rxPill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        telCard.addView(pillsRow);

        sparkView = new CustomViews.SparklineView(this);
        telCard.addView(sparkView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)));
        rootLayout.addView(telCard);

        // ---------- NETWORK CARD ----------
        netCard = makeCard();
        LinearLayout netHdr = new LinearLayout(this);
        netHdr.setOrientation(LinearLayout.HORIZONTAL);
        netHdr.setGravity(Gravity.CENTER_VERTICAL);
        netTitleView = makeCardTitle("Network");
        netTitleView.setPadding(0, 0, 0, 0);
        netHdr.addView(netTitleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        refreshBtnView = new TextView(this);
        refreshBtnView.setText("\u21BB");
        refreshBtnView.setTextSize(16);
        refreshBtnView.setTypeface(Typeface.DEFAULT_BOLD);
        refreshBtnView.setGravity(Gravity.CENTER);
        refreshBtnView.setOnClickListener(v -> { refreshUrls(); Toast.makeText(this, "Interfaces refreshed", Toast.LENGTH_SHORT).show(); });
        netHdr.addView(refreshBtnView, new LinearLayout.LayoutParams(dp(34), dp(34)));
        LinearLayout.LayoutParams nhLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nhLp.bottomMargin = dp(10);
        netCard.addView(netHdr, nhLp);

        lblBindView = makeLabel("BIND ADDRESS");
        netCard.addView(lblBindView);

        bindPickerView = new TextView(this);
        bindPickerView.setText(selectedBindIp);
        bindPickerView.setTextSize(13.5f);
        bindPickerView.setTypeface(Typeface.DEFAULT_BOLD);
        bindPickerView.setPadding(dp(14), dp(11), dp(14), dp(11));
        bindPickerView.setOnClickListener(v -> showBindPicker());
        LinearLayout.LayoutParams bpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bpLp.bottomMargin = dp(12);
        netCard.addView(bindPickerView, bpLp);

        lblPortView = makeLabel("PORT");
        netCard.addView(lblPortView);

        LinearLayout portRow = new LinearLayout(this);
        portRow.setOrientation(LinearLayout.HORIZONTAL);
        portRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams pr2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pr2.bottomMargin = dp(12);
        portRow.setLayoutParams(pr2);

        portInput = new EditText(this);
        portInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        portInput.setText(String.valueOf(getSharedPreferences(PREFS, MODE_PRIVATE).getInt("port", 8989)));
        portInput.setTextSize(14.5f);
        portInput.setTypeface(Typeface.DEFAULT_BOLD);
        portInput.setSingleLine(true);
        portInput.setPadding(dp(12), dp(9), dp(12), dp(9));
        LinearLayout.LayoutParams piLp = new LinearLayout.LayoutParams(dp(92), ViewGroup.LayoutParams.WRAP_CONTENT);
        piLp.rightMargin = dp(8);
        portRow.addView(portInput, piLp);

        for (int preset : new int[]{8989, 8080, 3000}) {
            TextView chip = makeChip(String.valueOf(preset));
            chip.setOnClickListener(v -> {
                portInput.setText(String.valueOf(preset));
                savePrefs();
                startServer(selectedBindIp, preset);
            });
            portChips.add(chip);
            portRow.addView(chip);
        }
        netCard.addView(portRow);

        applyBtnView = new TextView(this);
        applyBtnView.setText("Apply");
        applyBtnView.setTextSize(14);
        applyBtnView.setTypeface(Typeface.DEFAULT_BOLD);
        applyBtnView.setGravity(Gravity.CENTER);
        applyBtnView.setOnClickListener(v -> {
            savePrefs();
            startServer(selectedBindIp, getPortFromInput());
        });
        netCard.addView(applyBtnView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));

        errView = new TextView(this);
        errView.setTextSize(12);
        errView.setVisibility(View.GONE);
        LinearLayout.LayoutParams evLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        evLp.topMargin = dp(8);
        netCard.addView(errView, evLp);
        rootLayout.addView(netCard);

        // ---------- TEST CONFIG CARD ----------
        cfgCard = makeCard();
        cfgTitleView = makeCardTitle("Test Config");
        cfgCard.addView(cfgTitleView);

        lblStreamsView = makeLabel("STREAMS");
        cfgCard.addView(lblStreamsView);
        LinearLayout sRow = makeChipRow();
        for (int v : new int[]{1, 4, 8, 16}) {
            TextView c = makeChip(String.valueOf(v));
            c.setOnClickListener(x -> { server.config.streams = v; savePrefs(); styleConfigChips(); });
            streamChips.put(v, c);
            sRow.addView(c);
        }
        cfgCard.addView(sRow);

        lblDurView = makeLabel("PHASE DURATION");
        cfgCard.addView(lblDurView);
        LinearLayout dRow = makeChipRow();
        for (int v : new int[]{5, 10, 15, 20}) {
            TextView c = makeChip(v + "s");
            c.setOnClickListener(x -> { server.config.duration = v; savePrefs(); styleConfigChips(); });
            durChips.put(v, c);
            dRow.addView(c);
        }
        cfgCard.addView(dRow);

        lblChunkView = makeLabel("CHUNK SIZE");
        cfgCard.addView(lblChunkView);
        LinearLayout cRow = makeChipRow();
        for (int v : new int[]{16, 32, 64}) {
            TextView c = makeChip(v + "M");
            c.setOnClickListener(x -> { server.config.dlChunkMb = v; savePrefs(); styleConfigChips(); });
            chunkChips.put(v, c);
            cRow.addView(c);
        }
        cfgCard.addView(cRow);
        rootLayout.addView(cfgCard);

        // ---------- RECENT TESTS CARD ----------
        histCard = makeCard();
        LinearLayout hHdr = new LinearLayout(this);
        hHdr.setOrientation(LinearLayout.HORIZONTAL);
        hHdr.setGravity(Gravity.CENTER_VERTICAL);
        histTitleView = makeCardTitle("Recent Tests");
        histTitleView.setPadding(0, 0, 0, 0);
        hHdr.addView(histTitleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        clearHistBtnView = new TextView(this);
        clearHistBtnView.setText("Clear");
        clearHistBtnView.setTextSize(12);
        clearHistBtnView.setTypeface(Typeface.DEFAULT_BOLD);
        clearHistBtnView.setPadding(dp(12), dp(6), dp(12), dp(6));
        clearHistBtnView.setOnClickListener(v -> { server.clearRecentTests(); refreshHistory(); });
        hHdr.addView(clearHistBtnView);

        LinearLayout.LayoutParams hhLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hhLp.bottomMargin = dp(10);
        histCard.addView(hHdr, hhLp);

        histListLayout = new LinearLayout(this);
        histListLayout.setOrientation(LinearLayout.VERTICAL);
        histCard.addView(histListLayout);
        rootLayout.addView(histCard);

        setContentView(scroll);
    }

    private LinearLayout makeCard() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(18), dp(16), dp(18), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        l.setLayoutParams(lp);
        return l;
    }

    private TextView makeCardTitle(String t) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextSize(16);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, 0, 0, dp(10));
        return tv;
    }

    private TextView makeLabel(String t) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextSize(10.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private LinearLayout makeChipRow() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        r.setLayoutParams(lp);
        return r;
    }

    private TextView makeChip(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(14), dp(8), dp(14), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(7);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void showBindPicker() {
        List<SpeedHttpServer.BindOption> opts = SpeedHttpServer.getBindOptions();
        String[] labels = new String[opts.size()];
        for (int i = 0; i < opts.size(); i++) labels[i] = opts.get(i).label;
        new AlertDialog.Builder(this)
            .setTitle("Bind Address")
            .setItems(labels, (d, which) -> {
                selectedBindIp = opts.get(which).ip;
                bindPickerView.setText(opts.get(which).label);
                savePrefs();
                startServer(selectedBindIp, getPortFromInput());
            }).show();
    }

    private void showSettingsDialog() {
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(22), dp(20), dp(22), dp(18));
        sheet.setBackground(roundBg(pal.surfaceHigh, 28));

        TextView hdr = new TextView(this);
        hdr.setText("Settings");
        hdr.setTextSize(20);
        hdr.setTypeface(Typeface.DEFAULT_BOLD);
        hdr.setTextColor(pal.onSurface);
        hdr.setPadding(0, 0, 0, dp(14));
        sheet.addView(hdr);

        TextView lCol = makeLabel("ACCENT COLOR (APP + WEB)");
        lCol.setTextColor(pal.onSurfaceVariant);
        sheet.addView(lCol);

        LinearLayout pRow = new LinearLayout(this);
        pRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.bottomMargin = dp(14);
        pRow.setLayoutParams(prLp);

        String[] keys = M3Palette.supportsDynamic()
            ? new String[]{"dynamic", "violet", "blue", "teal", "coral", "green"}
            : new String[]{"violet", "blue", "teal", "coral", "green"};
        String[] names = M3Palette.supportsDynamic()
            ? new String[]{"Auto", "Violet", "Blue", "Teal", "Coral", "Green"}
            : new String[]{"Violet", "Blue", "Teal", "Coral", "Green"};
        final TextView[] pViews = new TextView[keys.length];

        Runnable stylePalettes = () -> {
            for (int i = 0; i < keys.length; i++) {
                boolean act = keys[i].equals(paletteKey);
                pViews[i].setBackground(roundBg(act ? pal.primary : pal.surfaceLow, act ? 11 : 16));
                pViews[i].setTextColor(act ? pal.onPrimary : pal.onSurface);
            }
        };

        for (int i = 0; i < keys.length; i++) {
            final String k = keys[i];
            TextView tv = new TextView(this);
            tv.setText(names[i]);
            tv.setTextSize(10.5f);
            tv.setSingleLine(true);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setPadding(dp(4), dp(8), dp(4), dp(8));
            tv.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < keys.length - 1) lp.rightMargin = dp(4);
            tv.setLayoutParams(lp);
            tv.setOnClickListener(v -> {
                paletteKey = k;
                applyTheme();
                server.config.palette = pal.closestWebKey();
                savePrefs();
                sheet.setBackground(roundBg(pal.surfaceHigh, 28));
                hdr.setTextColor(pal.onSurface);
                stylePalettes.run();
            });
            pViews[i] = tv;
            pRow.addView(tv);
        }
        stylePalettes.run();
        sheet.addView(pRow);

        TextView lTitle = makeLabel("WEB PAGE TITLE");
        lTitle.setTextColor(pal.onSurfaceVariant);
        sheet.addView(lTitle);
        EditText edTitle = new EditText(this);
        edTitle.setText(server.config.pageTitle);
        edTitle.setTextColor(pal.onSurface);
        edTitle.setBackground(roundBg(pal.surfaceLow, 14));
        edTitle.setPadding(dp(12), dp(10), dp(12), dp(10));
        edTitle.setSingleLine(true);
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        etLp.bottomMargin = dp(12);
        sheet.addView(edTitle, etLp);

        TextView lBadge = makeLabel("WEB SERVER BADGE (EMPTY = AUTO)");
        lBadge.setTextColor(pal.onSurfaceVariant);
        sheet.addView(lBadge);
        EditText edBadge = new EditText(this);
        edBadge.setText(server.config.serverBadge);
        edBadge.setHint("Android \u00B7 " + Build.MODEL);
        edBadge.setHintTextColor(pal.onSurfaceVariant);
        edBadge.setTextColor(pal.onSurface);
        edBadge.setBackground(roundBg(pal.surfaceLow, 14));
        edBadge.setPadding(dp(12), dp(10), dp(12), dp(10));
        edBadge.setSingleLine(true);
        LinearLayout.LayoutParams ebLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ebLp.bottomMargin = dp(14);
        sheet.addView(edBadge, ebLp);

        TextView lUnit = makeLabel("DEFAULT WEB UNIT");
        lUnit.setTextColor(pal.onSurfaceVariant);
        sheet.addView(lUnit);
        LinearLayout uRow = makeChipRow();
        TextView uMbps = makeChip("Mbps");
        TextView uMbs  = makeChip("MB/s");
        Runnable styleUnits = () -> {
            boolean m = "mbps".equals(server.config.defaultUnit);
            uMbps.setBackground(roundBg(m ? pal.primary : pal.surfaceLow, m ? 11 : 15));
            uMbps.setTextColor(m ? pal.onPrimary : pal.onSurfaceVariant);
            uMbs.setBackground(roundBg(!m ? pal.primary : pal.surfaceLow, !m ? 11 : 15));
            uMbs.setTextColor(!m ? pal.onPrimary : pal.onSurfaceVariant);
        };
        uMbps.setOnClickListener(v -> { server.config.defaultUnit = "mbps"; styleUnits.run(); });
        uMbs.setOnClickListener(v -> { server.config.defaultUnit = "mbs"; styleUnits.run(); });
        styleUnits.run();
        uRow.addView(uMbps);
        uRow.addView(uMbs);
        sheet.addView(uRow);

        AlertDialog dlg = new AlertDialog.Builder(this).setView(sheet).create();

        TextView doneBtn = new TextView(this);
        doneBtn.setText("Done");
        doneBtn.setTextSize(14.5f);
        doneBtn.setTypeface(Typeface.DEFAULT_BOLD);
        doneBtn.setGravity(Gravity.CENTER);
        doneBtn.setBackground(roundBg(pal.primary, 22));
        doneBtn.setTextColor(pal.onPrimary);
        doneBtn.setOnClickListener(v -> {
            server.config.pageTitle = edTitle.getText().toString().trim();
            server.config.serverBadge = edBadge.getText().toString().trim();
            savePrefs();
            dlg.dismiss();
        });
        LinearLayout.LayoutParams dbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        dbLp.topMargin = dp(8);
        sheet.addView(doneBtn, dbLp);

        if (dlg.getWindow() != null) dlg.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        dlg.show();
    }

    private void updateStatusUi() {
        boolean run = server.isRunning();
        if (run) {
            statusPillView.setText("\u25CF Running  \u00B7  " + server.getBindIp() + ":" + server.getPort());
            statusPillView.setBackground(roundBg(pal.primaryContainer, 18));
            statusPillView.setTextColor(pal.onPrimaryContainer);
            toggleBtnView.setText("Stop Server");
            toggleBtnView.setBackground(roundBg(pal.tertiaryContainer, 18));
            toggleBtnView.setTextColor(pal.onTertiaryContainer);
        } else {
            statusPillView.setText("\u25CF Stopped");
            statusPillView.setBackground(roundBg(pal.surfaceHigh, 18));
            statusPillView.setTextColor(pal.onSurfaceVariant);
            toggleBtnView.setText("Start Server");
            toggleBtnView.setBackground(roundBg(pal.primary, 26));
            toggleBtnView.setTextColor(pal.onPrimary);
        }
    }

    private void refreshUrls() {
        urlListLayout.removeAllViews();
        String bip = server.isRunning() ? server.getBindIp() : selectedBindIp;
        int p = server.isRunning() ? server.getPort() : getPortFromInput();
        List<String> urls = SpeedHttpServer.getReachableUrls(bip, p);
        if (urls.isEmpty()) return;
        if (selectedQrUrl.isEmpty() || !urls.contains(selectedQrUrl)) selectedQrUrl = urls.get(0);

        for (String url : urls) {
            boolean sel = url.equals(selectedQrUrl);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(8), dp(8), dp(8));
            row.setBackground(roundBg(sel ? pal.secondaryContainer : pal.surfaceLow, 15));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(7);
            row.setLayoutParams(rlp);

            TextView tv = new TextView(this);
            tv.setText(url);
            tv.setTextSize(13);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setTextColor(sel ? pal.onSecondaryContainer : pal.onSurface);
            row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView copyBtn = new TextView(this);
            copyBtn.setText("Copy");
            copyBtn.setTextSize(11.5f);
            copyBtn.setTypeface(Typeface.DEFAULT_BOLD);
            copyBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
            copyBtn.setBackground(roundBg(pal.surfaceHigh, 11));
            copyBtn.setTextColor(pal.onSurface);
            copyBtn.setOnClickListener(v -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("url", url));
                Toast.makeText(this, "Copied " + url, Toast.LENGTH_SHORT).show();
            });
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.leftMargin = dp(6); cLp.rightMargin = dp(5);
            row.addView(copyBtn, cLp);

            TextView openBtn = new TextView(this);
            openBtn.setText("Open \u2197");
            openBtn.setTextSize(11.5f);
            openBtn.setTypeface(Typeface.DEFAULT_BOLD);
            openBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
            openBtn.setBackground(roundBg(pal.primary, 11));
            openBtn.setTextColor(pal.onPrimary);
            openBtn.setOnClickListener(v -> {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) {}
            });
            row.addView(openBtn);

            row.setOnClickListener(v -> { selectedQrUrl = url; refreshUrls(); });
            urlListLayout.addView(row);
        }

        qrView.setText(selectedQrUrl);
        qrCaptionView.setText(selectedQrUrl.replace("http://", ""));
    }

    private void refreshHistory() {
        histListLayout.removeAllViews();
        List<SpeedHttpServer.TestRecord> list = server.getRecentTests();
        if (list.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No tests recorded yet");
            empty.setTextSize(12.5f);
            empty.setTextColor(pal.onSurfaceVariant);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(16), 0, dp(16));
            histListLayout.addView(empty);
            return;
        }
        for (SpeedHttpServer.TestRecord r : list) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(12), dp(9), dp(12), dp(9));
            row.setBackground(roundBg(pal.surfaceLow, 15));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(6);
            row.setLayoutParams(rlp);

            LinearLayout l1 = new LinearLayout(this);
            l1.setOrientation(LinearLayout.HORIZONTAL);
            TextView ip = new TextView(this);
            ip.setText(r.ip); ip.setTextSize(12.5f); ip.setTypeface(Typeface.DEFAULT_BOLD); ip.setTextColor(pal.onSurface);
            TextView tm = new TextView(this);
            tm.setText(r.time); tm.setTextSize(11.5f); tm.setTextColor(pal.onSurfaceVariant);
            l1.addView(ip, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            l1.addView(tm);
            row.addView(l1);

            LinearLayout l2 = new LinearLayout(this);
            l2.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams l2p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            l2p.topMargin = dp(4);
            l2.setLayoutParams(l2p);
            TextView dl = new TextView(this);
            dl.setText(String.format(Locale.US, "\u2193 %.1f Mbps", r.dl)); dl.setTextSize(13); dl.setTypeface(Typeface.DEFAULT_BOLD); dl.setTextColor(pal.primary);
            TextView ul = new TextView(this);
            ul.setText(String.format(Locale.US, "\u2191 %.1f Mbps", r.ul)); ul.setTextSize(13); ul.setTypeface(Typeface.DEFAULT_BOLD); ul.setTextColor(pal.tertiary);
            TextView pg = new TextView(this);
            pg.setText(String.format(Locale.US, "%.1f / %.1f ms", r.ping, r.jitter)); pg.setTextSize(11.5f); pg.setTextColor(pal.onSurfaceVariant); pg.setGravity(Gravity.END);
            l2.addView(dl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            l2.addView(ul, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            l2.addView(pg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(l2);
            histListLayout.addView(row);
        }
    }

    private void styleConfigChips() {
        styleChipMap(streamChips, server.config.streams);
        styleChipMap(durChips, server.config.duration);
        styleChipMap(chunkChips, server.config.dlChunkMb);
    }

    private void styleChipMap(Map<Integer, TextView> map, int activeVal) {
        for (Map.Entry<Integer, TextView> e : map.entrySet()) {
            boolean act = e.getKey() == activeVal;
            e.getValue().setBackground(roundBg(act ? pal.primary : pal.surfaceLow, act ? 11 : 16));
            e.getValue().setTextColor(act ? pal.onPrimary : pal.onSurfaceVariant);
        }
    }

    private void applyTheme() {
        boolean dark = isSystemDark();
        pal = M3Palette.resolve(this, paletteKey, dark);
        server.config.palette = pal.closestWebKey();

        Window win = getWindow();
        if (win != null) {
            win.getDecorView().setBackgroundColor(pal.surface);
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController c = win.getInsetsController();
                if (c != null) {
                    int lightFlags = dark ? 0 : (WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
                    c.setSystemBarsAppearance(lightFlags, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
                }
            }
        }

        rootLayout.setBackgroundColor(pal.surface);
        emblemView.setColors(pal.primaryContainer, pal.onPrimaryContainer);
        titleView.setTextColor(pal.onSurface);
        serverPillView.setBackground(roundBg(pal.secondaryContainer, 12));
        serverPillView.setTextColor(pal.onSecondaryContainer);
        settingsBtnView.setBackground(roundBg(pal.surfaceContainer, 14));
        settingsBtnView.setTextColor(pal.onSurface);

        for (LinearLayout card : new LinearLayout[]{statusCard, accessCard, telCard, netCard, cfgCard, histCard}) {
            card.setBackground(roundBg(pal.surfaceContainer, 28));
        }

        activePillView.setBackground(roundBg(pal.surfaceLow, 14));
        activePillView.setTextColor(pal.onSurfaceVariant);

        accessTitleView.setTextColor(pal.onSurface);
        qrCaptionView.setTextColor(pal.onSurfaceVariant);

        txPill.setBackground(roundBg(pal.primaryContainer, 18));
        txLbl.setTextColor(pal.onPrimaryContainer); txVal.setTextColor(pal.onPrimaryContainer);
        rxPill.setBackground(roundBg(pal.tertiaryContainer, 18));
        rxLbl.setTextColor(pal.onTertiaryContainer); rxVal.setTextColor(pal.onTertiaryContainer);
        sparkView.setColors(pal.primary, pal.tertiary);

        netTitleView.setTextColor(pal.onSurface);
        refreshBtnView.setBackground(roundBg(pal.surfaceHigh, 12));
        refreshBtnView.setTextColor(pal.onSurface);
        lblBindView.setTextColor(pal.onSurfaceVariant);
        bindPickerView.setBackground(roundBg(pal.surfaceLow, 15));
        bindPickerView.setTextColor(pal.onSurface);
        lblPortView.setTextColor(pal.onSurfaceVariant);
        portInput.setBackground(roundBg(pal.surfaceLow, 14));
        portInput.setTextColor(pal.onSurface);
        for (TextView c : portChips) {
            c.setBackground(roundBg(pal.surfaceLow, 14));
            c.setTextColor(pal.onSurface);
        }
        applyBtnView.setBackground(roundBg(pal.primaryContainer, 16));
        applyBtnView.setTextColor(pal.onPrimaryContainer);
        errView.setTextColor(pal.tertiary);

        cfgTitleView.setTextColor(pal.onSurface);
        lblStreamsView.setTextColor(pal.onSurfaceVariant);
        lblDurView.setTextColor(pal.onSurfaceVariant);
        lblChunkView.setTextColor(pal.onSurfaceVariant);

        histTitleView.setTextColor(pal.onSurface);
        clearHistBtnView.setBackground(roundBg(pal.surfaceHigh, 12));
        clearHistBtnView.setTextColor(pal.primary);

        updateStatusUi();
        styleConfigChips();
        refreshUrls();
        refreshHistory();
    }

    private static String formatMbps(float m) {
        return m >= 1000f ? String.format(Locale.US, "%.0f Mbps", m) : String.format(Locale.US, "%.1f Mbps", m);
    }
}
