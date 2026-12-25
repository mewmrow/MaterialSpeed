package dev.materialclient.app;

import android.app.Activity;
import android.app.Dialog;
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
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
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
import java.util.List;
import java.util.Locale;

public final class MainActivity extends Activity {

    private static final String PREFS = "materialclient_prefs";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final MultiLinkEngine engine = new MultiLinkEngine();

    private SharedPreferences prefs;
    private M3Palette pal;
    private String accentKey = "dynamic";
    private boolean useMbs = false;
    private int port = 9000;
    private int streamsPerLink = 4;
    private int durationSec = 10;
    private String savedIps = "";

    // Top-level views
    private LinearLayout rootFrame;
    private LinearLayout topBar;
    private ScrollView scrollView;
    private LinearLayout mainCol;

    // Top bar
    private ExpressiveViews.EmblemView emblemView;
    private TextView appTitleTv;
    private LinearLayout unitSegment;
    private TextView unitMbpsBtn, unitMbsBtn;
    private ExpressiveViews.IconBadgeView settingsBtn;

    // Hero card
    private LinearLayout heroCard;
    private LinearLayout phasePill;
    private View phaseDot;
    private TextView phaseTv;
    private TextView linkSummaryChip;
    private ExpressiveViews.GaugeView gaugeView;
    private ExpressiveViews.WavyProgressView wavyView;
    private ExpressiveViews.MultiSparklineView sparkView;
    private ExpressiveViews.ExpressiveCtaButton ctaBtn;

    // Metric cards
    private LinearLayout dlCard, ulCard, pingCard, jitterCard;
    private ExpressiveViews.IconBadgeView dlIcon, ulIcon, pingIcon, jitterIcon;
    private TextView dlLabel, ulLabel, pingLabel, jitterLabel;
    private TextView dlValTv, ulValTv, pingValTv, jitterValTv;
    private TextView dlUnitTv, ulUnitTv, pingUnitTv, jitterUnitTv;

    // Simple Host IPs card
    private LinearLayout hostCard;
    private TextView hostTitleTv;
    private TextView scanBtn;
    private EditText ipsEdit;
    private LinearLayout liveLinksBox;
    private final List<LiveLinkRow> liveRows = new ArrayList<>();

    private double lastDlMbps = 0, lastUlMbps = 0, lastPingMs = 0, lastJitterMs = 0;
    private boolean hasResults = false;
    private boolean scanning = false;

    private static final class LiveLinkRow {
        LinearLayout wrap;
        View dot;
        TextView labelTv;
        TextView speedTv;
        ExpressiveViews.LinkBarView barView;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        accentKey = prefs.getString("accent", M3Palette.supportsDynamic() ? "dynamic" : "violet");
        useMbs = prefs.getBoolean("useMbs", false);
        port = prefs.getInt("port", 9000);
        streamsPerLink = prefs.getInt("streams", 4);
        durationSec = prefs.getInt("duration", 10);
        savedIps = prefs.getString("hostIps", "");

        pal = M3Palette.resolve(this, accentKey, isSystemDark());
        setupEdgeToEdge();
        buildUi();
        applyTheme();
        updateLinkSummary();

        engine.holdMultiNetworks(this);
        if (savedIps.trim().isEmpty()) {
            runLanScan(true);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Sync immediately with launcher / wallpaper Material You colors if changed
        M3Palette fresh = M3Palette.resolve(this, accentKey, isSystemDark());
        if (fresh.primary != pal.primary || fresh.surface != pal.surface || fresh.dark != pal.dark) {
            pal = fresh;
            setupEdgeToEdge();
            applyTheme();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        engine.stop();
        engine.releaseMultiNetworks(this);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        pal = M3Palette.resolve(this, accentKey, isSystemDark());
        setupEdgeToEdge();
        applyTheme();
    }

    private boolean isSystemDark() {
        int mask = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mask == Configuration.UI_MODE_NIGHT_YES;
    }

    private void setupEdgeToEdge() {
        Window w = getWindow();
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            w.setNavigationBarContrastEnforced(false);
        }
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (!pal.dark) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
        }
        w.getDecorView().setSystemUiVisibility(flags);
    }

    private int dp(float v) { return ExpressiveViews.dpx(this, v); }

    private GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(ExpressiveViews.dp(this, radiusDp));
        return gd;
    }

    private GradientDrawable roundedStroke(int color, float radiusDp, int strokeColor, float strokeDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(ExpressiveViews.dp(this, radiusDp));
        gd.setStroke(dp(strokeDp), strokeColor);
        return gd;
    }

    private void addSpringPress(View v) {
        v.setOnTouchListener((view, ev) -> {
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                view.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90)
                    .setInterpolator(new DecelerateInterpolator()).start();
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                view.animate().scaleX(1f).scaleY(1f).setDuration(220)
                    .setInterpolator(new OvershootInterpolator(2.0f)).start();
            }
            return false;
        });
    }

    private void buildUi() {
        rootFrame = new LinearLayout(this);
        rootFrame.setOrientation(LinearLayout.VERTICAL);

        // ===== PINNED TOP BAR (NEVER OVERLAPS STATUS BAR / CUTOUT) =====
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(16), dp(12), dp(16), dp(10));
        rootFrame.addView(topBar, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        emblemView = new ExpressiveViews.EmblemView(this, pal);
        LinearLayout.LayoutParams embLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        embLp.rightMargin = dp(10);
        topBar.addView(emblemView, embLp);

        appTitleTv = new TextView(this);
        appTitleTv.setText("MaterialClient");
        appTitleTv.setSingleLine(true);
        appTitleTv.setEllipsize(TextUtils.TruncateAt.END);
        appTitleTv.setTextSize(19f);
        appTitleTv.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.rightMargin = dp(8);
        topBar.addView(appTitleTv, titleLp);

        unitSegment = new LinearLayout(this);
        unitSegment.setOrientation(LinearLayout.HORIZONTAL);
        unitSegment.setPadding(dp(3), dp(3), dp(3), dp(3));
        unitMbpsBtn = makeSegmentOption("Mbps", () -> setUnit(false));
        unitMbsBtn = makeSegmentOption("MB/s", () -> setUnit(true));
        unitSegment.addView(unitMbpsBtn);
        unitSegment.addView(unitMbsBtn);
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        segLp.rightMargin = dp(8);
        topBar.addView(unitSegment, segLp);

        settingsBtn = new ExpressiveViews.IconBadgeView(this, ExpressiveViews.IconBadgeView.ICON_SETTINGS);
        settingsBtn.setClickable(true);
        addSpringPress(settingsBtn);
        settingsBtn.setOnClickListener(v -> showSettingsDialog());
        topBar.addView(settingsBtn, new LinearLayout.LayoutParams(dp(38), dp(38)));

        scrollView = new ScrollView(this);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        scrollView.setFillViewport(true);
        scrollView.setClipToPadding(false);
        scrollView.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);

        mainCol = new LinearLayout(this);
        mainCol.setOrientation(LinearLayout.VERTICAL);
        mainCol.setFocusable(true);
        mainCol.setFocusableInTouchMode(true);
        mainCol.setPadding(dp(16), dp(4), dp(16), dp(28));
        scrollView.addView(mainCol, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rootFrame.addView(scrollView, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        rootFrame.setOnApplyWindowInsetsListener((v, insets) -> {
            int top, bot, left, right;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                top = bars.top;
                bot = bars.bottom;
                left = bars.left;
                right = bars.right;
            } else {
                top = insets.getSystemWindowInsetTop();
                bot = insets.getSystemWindowInsetBottom();
                left = insets.getSystemWindowInsetLeft();
                right = insets.getSystemWindowInsetRight();
            }
            topBar.setPadding(left + dp(16), top + dp(10), right + dp(16), dp(10));
            mainCol.setPadding(left + dp(16), dp(4), right + dp(16), bot + dp(24));
            return insets;
        });

        // ===== HOST IP INPUT CARD (SIMPLE, ALL IPS IN ONE FIELD) =====
        hostCard = new LinearLayout(this);
        hostCard.setOrientation(LinearLayout.VERTICAL);
        hostCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams hostLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hostLp.bottomMargin = dp(12);
        mainCol.addView(hostCard, hostLp);

        LinearLayout hostHdr = new LinearLayout(this);
        hostHdr.setOrientation(LinearLayout.HORIZONTAL);
        hostHdr.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hhLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hhLp.bottomMargin = dp(10);
        hostCard.addView(hostHdr, hhLp);

        hostTitleTv = new TextView(this);
        hostTitleTv.setText("Host IPs");
        hostTitleTv.setTextSize(15f);
        hostTitleTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        hostHdr.addView(hostTitleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        scanBtn = new TextView(this);
        scanBtn.setText("Scan LAN");
        scanBtn.setTextSize(12.5f);
        scanBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        scanBtn.setPadding(dp(14), dp(7), dp(14), dp(7));
        scanBtn.setClickable(true);
        addSpringPress(scanBtn);
        scanBtn.setOnClickListener(v -> runLanScan(false));
        hostHdr.addView(scanBtn);

        ipsEdit = new EditText(this);
        ipsEdit.setHint("192.168.1.10  or  10.0.1.1, 10.0.2.1, 10.0.3.1");
        ipsEdit.setText(savedIps);
        ipsEdit.setMinLines(1);
        ipsEdit.setMaxLines(3);
        ipsEdit.setTextSize(14f);
        ipsEdit.setFontFeatureSettings("tnum");
        ipsEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        ipsEdit.setPadding(dp(14), dp(11), dp(14), dp(11));
        ipsEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                savedIps = s.toString();
                prefs.edit().putString("hostIps", savedIps).apply();
                updateLinkSummary();
            }
        });
        hostCard.addView(ipsEdit, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        liveLinksBox = new LinearLayout(this);
        liveLinksBox.setOrientation(LinearLayout.VERTICAL);
        liveLinksBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams llLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llLp.topMargin = dp(10);
        hostCard.addView(liveLinksBox, llLp);

        // ===== HERO GAUGE CARD =====
        heroCard = new LinearLayout(this);
        heroCard.setOrientation(LinearLayout.VERTICAL);
        heroCard.setPadding(dp(18), dp(16), dp(18), dp(18));
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        heroLp.bottomMargin = dp(12);
        mainCol.addView(heroCard, heroLp);

        LinearLayout heroHeader = new LinearLayout(this);
        heroHeader.setOrientation(LinearLayout.HORIZONTAL);
        heroHeader.setGravity(Gravity.CENTER_VERTICAL);
        heroCard.addView(heroHeader, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        phasePill = new LinearLayout(this);
        phasePill.setOrientation(LinearLayout.HORIZONTAL);
        phasePill.setGravity(Gravity.CENTER_VERTICAL);
        phasePill.setPadding(dp(12), dp(6), dp(12), dp(6));

        phaseDot = new View(this);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotLp.rightMargin = dp(7);
        phasePill.addView(phaseDot, dotLp);

        phaseTv = new TextView(this);
        phaseTv.setText("Ready");
        phaseTv.setSingleLine(true);
        phaseTv.setTextSize(12.5f);
        phaseTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        phasePill.addView(phaseTv);
        heroHeader.addView(phasePill);

        heroHeader.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        linkSummaryChip = new TextView(this);
        linkSummaryChip.setText("Port 9000");
        linkSummaryChip.setSingleLine(true);
        linkSummaryChip.setTextSize(12f);
        linkSummaryChip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        linkSummaryChip.setPadding(dp(11), dp(6), dp(11), dp(6));
        heroHeader.addView(linkSummaryChip);

        gaugeView = new ExpressiveViews.GaugeView(this, pal);
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(244));
        gLp.topMargin = dp(4);
        heroCard.addView(gaugeView, gLp);

        wavyView = new ExpressiveViews.WavyProgressView(this, pal);
        LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(18));
        wLp.topMargin = dp(2);
        wLp.bottomMargin = dp(10);
        heroCard.addView(wavyView, wLp);

        sparkView = new ExpressiveViews.MultiSparklineView(this, pal);
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(72));
        spLp.bottomMargin = dp(16);
        heroCard.addView(sparkView, spLp);

        ctaBtn = new ExpressiveViews.ExpressiveCtaButton(this, pal);
        ctaBtn.setOnClickListener(v -> onCtaClicked());
        heroCard.addView(ctaBtn, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));

        // ===== METRICS GRID (2x2) =====
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r1Lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        r1Lp.bottomMargin = dp(10);
        mainCol.addView(row1, r1Lp);

        dlCard = buildMetricCard(row1, ExpressiveViews.IconBadgeView.ICON_DL, "Download", "Mbps", true);
        ulCard = buildMetricCard(row1, ExpressiveViews.IconBadgeView.ICON_UL, "Upload", "Mbps", false);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        mainCol.addView(row2, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        pingCard = buildMetricCard(row2, ExpressiveViews.IconBadgeView.ICON_PING, "Ping", "ms", true);
        jitterCard = buildMetricCard(row2, ExpressiveViews.IconBadgeView.ICON_JITTER, "Jitter", "ms", false);

        setContentView(rootFrame);
        rootFrame.requestApplyInsets();
        mainCol.requestFocus();
    }

    private TextView makeSegmentOption(String text, Runnable onClick) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setSingleLine(true);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setPadding(dp(9), dp(6), dp(9), dp(6));
        tv.setClickable(true);
        tv.setOnClickListener(v -> onClick.run());
        return tv;
    }

    private LinearLayout buildMetricCard(LinearLayout parent, int iconType, String label, String unit, boolean leftSide) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(15), dp(14), dp(15), dp(14));
        card.setMinimumHeight(dp(96));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (leftSide) lp.rightMargin = dp(10);
        parent.addView(card, lp);

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(hdr);

        ExpressiveViews.IconBadgeView icon = new ExpressiveViews.IconBadgeView(this, iconType);
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(28), dp(28));
        iLp.rightMargin = dp(8);
        hdr.addView(icon, iLp);

        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setSingleLine(true);
        lbl.setTextSize(13f);
        lbl.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        hdr.addView(lbl);

        LinearLayout valRow = new LinearLayout(this);
        valRow.setOrientation(LinearLayout.HORIZONTAL);
        valRow.setGravity(Gravity.BOTTOM);
        LinearLayout.LayoutParams vrLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vrLp.topMargin = dp(10);
        card.addView(valRow, vrLp);

        TextView val = new TextView(this);
        val.setText("--");
        val.setSingleLine(true);
        val.setTextSize(23f);
        val.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        val.setFontFeatureSettings("tnum");
        valRow.addView(val);

        TextView uTv = new TextView(this);
        uTv.setText(" " + unit);
        uTv.setSingleLine(true);
        uTv.setTextSize(12f);
        uTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        uTv.setPadding(dp(2), 0, 0, dp(2));
        valRow.addView(uTv);

        if (iconType == ExpressiveViews.IconBadgeView.ICON_DL) {
            dlIcon = icon; dlLabel = lbl; dlValTv = val; dlUnitTv = uTv;
        } else if (iconType == ExpressiveViews.IconBadgeView.ICON_UL) {
            ulIcon = icon; ulLabel = lbl; ulValTv = val; ulUnitTv = uTv;
        } else if (iconType == ExpressiveViews.IconBadgeView.ICON_PING) {
            pingIcon = icon; pingLabel = lbl; pingValTv = val; pingUnitTv = uTv;
        } else {
            jitterIcon = icon; jitterLabel = lbl; jitterValTv = val; jitterUnitTv = uTv;
        }
        return card;
    }

    private void setUnit(boolean mbs) {
        if (this.useMbs == mbs) return;
        this.useMbs = mbs;
        prefs.edit().putBoolean("useMbs", mbs).apply();
        gaugeView.setUnitMbs(mbs);
        applyUnitStyles();
        if (hasResults) {
            renderMetrics(lastDlMbps, lastUlMbps, lastPingMs, lastJitterMs);
        }
    }

    private void applyUnitStyles() {
        unitSegment.setBackground(rounded(pal.surfaceHigh, 20));
        if (!useMbs) {
            unitMbpsBtn.setBackground(rounded(pal.primary, 16));
            unitMbpsBtn.setTextColor(pal.onPrimary);
            unitMbsBtn.setBackground(null);
            unitMbsBtn.setTextColor(pal.onSurfaceVariant);
        } else {
            unitMbsBtn.setBackground(rounded(pal.primary, 16));
            unitMbsBtn.setTextColor(pal.onPrimary);
            unitMbpsBtn.setBackground(null);
            unitMbpsBtn.setTextColor(pal.onSurfaceVariant);
        }
        String u = useMbs ? " MB/s" : " Mbps";
        dlUnitTv.setText(u);
        ulUnitTv.setText(u);
    }

    private void applyTheme() {
        rootFrame.setBackgroundColor(pal.surface);
        emblemView.applyPalette(pal);
        appTitleTv.setTextColor(pal.onSurface);
        applyUnitStyles();
        settingsBtn.setColors(pal.surfaceHigh, pal.onSurface, 19f);

        hostCard.setBackground(rounded(pal.surfaceContainer, 24));
        hostTitleTv.setTextColor(pal.onSurface);
        scanBtn.setBackground(rounded(pal.primaryContainer, 18));
        scanBtn.setTextColor(pal.onPrimaryContainer);
        ipsEdit.setBackground(rounded(pal.surfaceHigh, 16));
        ipsEdit.setTextColor(pal.onSurface);
        ipsEdit.setHintTextColor(pal.onSurfaceVariant);

        heroCard.setBackground(rounded(pal.surfaceContainer, 28));
        phasePill.setBackground(rounded(pal.surfaceHigh, 16));
        phaseDot.setBackground(rounded(pal.primary, 4));
        phaseTv.setTextColor(pal.onSurface);
        linkSummaryChip.setBackground(rounded(pal.surfaceHigh, 16));
        linkSummaryChip.setTextColor(pal.onSurfaceVariant);

        gaugeView.applyPalette(pal);
        gaugeView.setUnitMbs(useMbs);
        wavyView.applyPalette(pal);
        sparkView.applyPalette(pal);
        ctaBtn.applyPalette(pal);

        dlCard.setBackground(rounded(pal.surfaceContainer, 24));
        dlIcon.setColors(pal.primaryContainer, pal.onPrimaryContainer, 10f);
        dlLabel.setTextColor(pal.onSurfaceVariant);
        dlValTv.setTextColor(pal.onSurface);
        dlUnitTv.setTextColor(pal.onSurfaceVariant);

        ulCard.setBackground(rounded(pal.surfaceContainer, 24));
        ulIcon.setColors(pal.tertiaryContainer, pal.onTertiaryContainer, 10f);
        ulLabel.setTextColor(pal.onSurfaceVariant);
        ulValTv.setTextColor(pal.onSurface);
        ulUnitTv.setTextColor(pal.onSurfaceVariant);

        pingCard.setBackground(rounded(pal.surfaceContainer, 24));
        pingIcon.setColors(pal.secondaryContainer, pal.onSecondaryContainer, 10f);
        pingLabel.setTextColor(pal.onSurfaceVariant);
        pingValTv.setTextColor(pal.onSurface);
        pingUnitTv.setTextColor(pal.onSurfaceVariant);

        jitterCard.setBackground(rounded(pal.surfaceContainer, 24));
        jitterIcon.setColors(pal.secondaryContainer, pal.onSecondaryContainer, 10f);
        jitterLabel.setTextColor(pal.onSurfaceVariant);
        jitterValTv.setTextColor(pal.onSurface);
        jitterUnitTv.setTextColor(pal.onSurfaceVariant);

        for (int i = 0; i < liveRows.size(); i++) {
            LiveLinkRow r = liveRows.get(i);
            int acc = pal.linkAccent(i);
            r.dot.setBackground(rounded(acc, 4));
            r.labelTv.setTextColor(pal.onSurfaceVariant);
            r.speedTv.setTextColor(acc);
            r.barView.setColors(pal.surfaceHighest, acc);
        }
    }

    private void updateLinkSummary() {
        List<String> ips = MultiLinkEngine.parseTargetIps(ipsEdit != null ? ipsEdit.getText().toString() : savedIps);
        int n = ips.size();
        if (n == 0) {
            linkSummaryChip.setText(":" + port + " · " + streamsPerLink + "s");
        } else {
            linkSummaryChip.setText(n + (n == 1 ? " IP" : " IPs") + " · :" + port);
        }
    }

    private void runLanScan(boolean silent) {
        if (scanning || engine.isRunning()) return;
        scanning = true;
        scanBtn.setText("Scanning...");
        final int scanPort = this.port;

        new Thread(() -> {
            List<String> found = MultiLinkEngine.scanLanHostIps(MainActivity.this, scanPort, 800);
            ui.post(() -> {
                scanning = false;
                scanBtn.setText("Scan LAN");
                if (found.isEmpty()) {
                    if (!silent) {
                        Toast.makeText(MainActivity.this, "No MaterialHost found on port " + scanPort, Toast.LENGTH_SHORT).show();
                    }
                    return;
                }
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < found.size(); i++) {
                    if (i > 0) sb.append(", ");
                    sb.append(found.get(i));
                }
                String joined = sb.toString();
                ipsEdit.setText(joined);
                savedIps = joined;
                prefs.edit().putString("hostIps", joined).apply();
                updateLinkSummary();
                if (!silent) {
                    Toast.makeText(MainActivity.this, "Found " + found.size() + (found.size() == 1 ? " host" : " hosts"), Toast.LENGTH_SHORT).show();
                }
            });
        }, "ml-lan-scan").start();
    }

    private void onCtaClicked() {
        if (engine.isRunning()) {
            engine.stop();
            return;
        }
        String rawIps = ipsEdit.getText().toString().trim();
        savedIps = rawIps;
        prefs.edit().putString("hostIps", savedIps).apply();

        hasResults = false;
        lastDlMbps = 0; lastUlMbps = 0; lastPingMs = 0; lastJitterMs = 0;
        setMetricValue(dlValTv, "--");
        setMetricValue(ulValTv, "--");
        setMetricValue(pingValTv, "--");
        setMetricValue(jitterValTv, "--");
        sparkView.clear();
        liveRows.clear();
        liveLinksBox.removeAllViews();
        liveLinksBox.setVisibility(View.GONE);

        emblemView.setActive(true);
        ctaBtn.setRunning(true, "Stop");
        setPhasePill("Connecting", pal.primary);

        engine.startTest(this, rawIps, port, streamsPerLink, durationSec, new MultiLinkEngine.Listener() {
            @Override
            public void onSnapshot(MultiLinkEngine.Snapshot s) {
                ui.post(() -> handleSnapshot(s));
            }

            @Override
            public void onFinished(MultiLinkEngine.Snapshot finalSnap, boolean cancelled, String error) {
                ui.post(() -> handleFinished(finalSnap, cancelled, error));
            }
        });
    }

    private void ensureLiveLinkRows(String[] labels) {
        if (labels == null || labels.length == 0) return;
        if (liveRows.size() == labels.length) return;
        liveLinksBox.removeAllViews();
        liveRows.clear();
        liveLinksBox.setVisibility(View.VISIBLE);

        for (int i = 0; i < labels.length; i++) {
            LiveLinkRow r = new LiveLinkRow();
            LinearLayout wrap = new LinearLayout(this);
            wrap.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) wLp.topMargin = dp(8);
            liveLinksBox.addView(wrap, wLp);
            r.wrap = wrap;

            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            wrap.addView(top);

            int acc = pal.linkAccent(i);
            View dot = new View(this);
            dot.setBackground(rounded(acc, 4));
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(8), dp(8));
            dLp.rightMargin = dp(7);
            top.addView(dot, dLp);
            r.dot = dot;

            TextView lbl = new TextView(this);
            lbl.setText(labels[i]);
            lbl.setSingleLine(true);
            lbl.setEllipsize(TextUtils.TruncateAt.END);
            lbl.setTextSize(12f);
            lbl.setTextColor(pal.onSurfaceVariant);
            top.addView(lbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            r.labelTv = lbl;

            TextView spd = new TextView(this);
            spd.setText("--");
            spd.setSingleLine(true);
            spd.setTextSize(12.5f);
            spd.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            spd.setFontFeatureSettings("tnum");
            spd.setTextColor(acc);
            spd.setPadding(dp(8), 0, 0, 0);
            top.addView(spd);
            r.speedTv = spd;

            ExpressiveViews.LinkBarView bar = new ExpressiveViews.LinkBarView(this);
            bar.setColors(pal.surfaceHighest, acc);
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
            bLp.topMargin = dp(5);
            wrap.addView(bar, bLp);
            r.barView = bar;

            liveRows.add(r);
        }
    }

    private void updateLiveLinkRows(String[] labels, double[] speeds) {
        if (labels == null || speeds == null) return;
        ensureLiveLinkRows(labels);
        double maxLink = 100.0;
        for (double v : speeds) if (v > maxLink) maxLink = v;
        double scale = maxLink <= 1050 ? 1000.0 : (maxLink <= 2600 ? 2500.0 : maxLink * 1.1);
        for (int i = 0; i < Math.min(liveRows.size(), speeds.length); i++) {
            LiveLinkRow r = liveRows.get(i);
            r.speedTv.setText(formatSpeedShort(speeds[i]));
            r.barView.setFraction((float) Math.min(1.0, speeds[i] / scale));
        }
    }

    private void handleSnapshot(MultiLinkEngine.Snapshot s) {
        boolean isUl = (s.phase == MultiLinkEngine.PHASE_UPLOAD);
        int phaseColor = isUl ? pal.tertiary : pal.primary;

        if (s.phase == MultiLinkEngine.PHASE_PING) {
            setPhasePill("Ping", pal.secondary);
            wavyView.setProgress(s.progress, true, false);
            if (s.pingMs > 0) {
                lastPingMs = s.pingMs;
                lastJitterMs = s.jitterMs;
                setMetricValue(pingValTv, formatMs(s.pingMs));
                setMetricValue(jitterValTv, formatMs(s.jitterMs));
            }
            return;
        }

        setPhasePill(isUl ? "Upload" : "Download", phaseColor);
        linkSummaryChip.setText(s.activeLinks + (s.activeLinks == 1 ? " link" : " links") + " · " + s.activeStreams + " streams");
        gaugeView.setState(s.totalMbps, isUl, true,
            String.format(Locale.US, "Peak %s", formatSpeedShort(s.peakMbps)));
        wavyView.setProgress(s.progress, true, isUl);
        sparkView.pushSample(s.totalMbps, s.perLinkMbps, isUl);
        updateLiveLinkRows(s.perLinkLabels, s.perLinkMbps);

        if (s.phase == MultiLinkEngine.PHASE_DOWNLOAD) {
            lastDlMbps = s.dlFinalMbps;
            setMetricValue(dlValTv, formatMetricSpeed(s.dlFinalMbps));
        } else if (s.phase == MultiLinkEngine.PHASE_UPLOAD) {
            lastDlMbps = s.dlFinalMbps;
            lastUlMbps = s.ulFinalMbps;
            setMetricValue(dlValTv, formatMetricSpeed(s.dlFinalMbps));
            setMetricValue(ulValTv, formatMetricSpeed(s.ulFinalMbps));
        }
        if (s.pingMs > 0) {
            lastPingMs = s.pingMs;
            lastJitterMs = s.jitterMs;
            setMetricValue(pingValTv, formatMs(s.pingMs));
            setMetricValue(jitterValTv, formatMs(s.jitterMs));
        }
    }

    private void handleFinished(MultiLinkEngine.Snapshot finalSnap, boolean cancelled, String error) {
        emblemView.setActive(false);
        wavyView.setProgress(finalSnap != null ? 1f : 0f, false, false);

        if (error != null) {
            setPhasePill("Error", pal.tertiary);
            ctaBtn.setRunning(false, "Start Test");
            gaugeView.reset();
            Toast.makeText(this, error, Toast.LENGTH_LONG).show();
            updateLinkSummary();
            return;
        }
        if (cancelled || finalSnap == null) {
            setPhasePill("Stopped", pal.onSurfaceVariant);
            ctaBtn.setRunning(false, "Start Test");
            gaugeView.reset();
            updateLinkSummary();
            return;
        }

        hasResults = true;
        lastDlMbps = finalSnap.dlFinalMbps;
        lastUlMbps = finalSnap.ulFinalMbps;
        lastPingMs = finalSnap.pingMs;
        lastJitterMs = finalSnap.jitterMs;

        setPhasePill("Done", pal.primary);
        ctaBtn.setRunning(false, "Run Again");
        gaugeView.setState(finalSnap.dlFinalMbps, false, false,
            String.format(Locale.US, "UL %s · Peak %s",
                formatSpeedShort(finalSnap.ulFinalMbps), formatSpeedShort(finalSnap.peakMbps)));
        renderMetrics(lastDlMbps, lastUlMbps, lastPingMs, lastJitterMs);
        updateLiveLinkRows(finalSnap.perLinkLabels, finalSnap.perLinkMbps);
        updateLinkSummary();
    }

    private void renderMetrics(double dl, double ul, double ping, double jitter) {
        setMetricValue(dlValTv, formatMetricSpeed(dl));
        setMetricValue(ulValTv, formatMetricSpeed(ul));
        setMetricValue(pingValTv, formatMs(ping));
        setMetricValue(jitterValTv, formatMs(jitter));
    }

    private void setMetricValue(TextView tv, String text) {
        tv.setText(text);
        tv.setTextSize(text.length() >= 5 ? 20f : 23f);
    }

    private String formatMetricSpeed(double mbps) {
        double v = useMbs ? (mbps / 8.0) : mbps;
        if (v >= 1000) return String.format(Locale.US, "%.0f", v);
        if (v >= 10) return String.format(Locale.US, "%.1f", v);
        return String.format(Locale.US, "%.2f", v);
    }

    private String formatSpeedShort(double mbps) {
        if (useMbs) {
            double v = mbps / 8.0;
            return String.format(Locale.US, v >= 100 ? "%.0f MB/s" : "%.1f MB/s", v);
        }
        if (mbps >= 1000) return String.format(Locale.US, "%.2f Gbps", mbps / 1000.0);
        return String.format(Locale.US, mbps >= 100 ? "%.0f Mbps" : "%.1f Mbps", mbps);
    }

    private String formatMs(double ms) {
        if (ms >= 100) return String.format(Locale.US, "%.0f", ms);
        if (ms >= 10) return String.format(Locale.US, "%.1f", ms);
        return String.format(Locale.US, "%.2f", ms);
    }

    private void setPhasePill(String text, int dotColor) {
        phaseTv.setText(text);
        phaseDot.setBackground(rounded(dotColor, 4));
    }

    // ==================== M3 EXPRESSIVE SETTINGS SHEET (ZERO FLICKER) ====================
    private void showSettingsDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        final LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(22), dp(14), dp(22), dp(26));

        final View handle = new View(this);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(dp(38), dp(4));
        hLp.gravity = Gravity.CENTER_HORIZONTAL;
        hLp.bottomMargin = dp(16);
        sheet.addView(handle, hLp);

        final TextView title = new TextView(this);
        title.setText("Settings");
        title.setTextSize(20f);
        title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.bottomMargin = dp(18);
        sheet.addView(title, tLp);

        final List<TextView> sectionLabels = new ArrayList<>();

        // 1. Theme Color (System Dynamic + 5 M3E presets)
        sectionLabels.add(addSheetLabel(sheet, "THEME COLOR"));
        LinearLayout swatchRow = new LinearLayout(this);
        swatchRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams swRowLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swRowLp.bottomMargin = dp(18);
        sheet.addView(swatchRow, swRowLp);

        final String[] keys = M3Palette.supportsDynamic()
            ? new String[]{"dynamic", "violet", "blue", "teal", "coral", "green"}
            : new String[]{"violet", "blue", "teal", "coral", "green"};
        final String[] names = M3Palette.supportsDynamic()
            ? new String[]{"System", "Violet", "Blue", "Teal", "Coral", "Green"}
            : new String[]{"Violet", "Blue", "Teal", "Coral", "Green"};
        final List<View> swatchCircles = new ArrayList<>();
        final List<TextView> swatchNames = new ArrayList<>();

        // 2. Host Port
        sectionLabels.add(addSheetLabel(sheet, "HOST PORT"));
        LinearLayout portRow = new LinearLayout(this);
        portRow.setOrientation(LinearLayout.HORIZONTAL);
        portRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.bottomMargin = dp(18);
        sheet.addView(portRow, prLp);

        final EditText portEt = new EditText(this);
        portEt.setText(String.valueOf(port));
        portEt.setInputType(InputType.TYPE_CLASS_NUMBER);
        portEt.setSingleLine(true);
        portEt.setTextSize(14f);
        portEt.setFontFeatureSettings("tnum");
        portEt.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams peLp = new LinearLayout.LayoutParams(dp(96), ViewGroup.LayoutParams.WRAP_CONTENT);
        peLp.rightMargin = dp(8);
        portRow.addView(portEt, peLp);

        final int[] presetPorts = {9000, 8989, 5201};
        final List<TextView> portChips = new ArrayList<>();
        for (int pp : presetPorts) {
            final int pVal = pp;
            TextView chip = makeOptionChip(String.valueOf(pp), port == pp);
            portChips.add(chip);
            chip.setOnClickListener(v -> {
                port = pVal;
                portEt.setText(String.valueOf(pVal));
                prefs.edit().putInt("port", pVal).apply();
                updateChipGroup(portChips, presetPorts, port);
                updateLinkSummary();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.rightMargin = dp(6);
            portRow.addView(chip, clp);
        }

        // 3. Streams per link
        sectionLabels.add(addSheetLabel(sheet, "STREAMS PER LINK"));
        LinearLayout stRow = new LinearLayout(this);
        stRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.bottomMargin = dp(18);
        sheet.addView(stRow, srLp);

        final int[] streamOpts = {1, 2, 4, 8};
        final List<TextView> streamChips = new ArrayList<>();
        for (int sOpt : streamOpts) {
            final int val = sOpt;
            TextView chip = makeOptionChip(String.valueOf(sOpt), streamsPerLink == sOpt);
            streamChips.add(chip);
            chip.setOnClickListener(v -> {
                streamsPerLink = val;
                prefs.edit().putInt("streams", val).apply();
                updateChipGroup(streamChips, streamOpts, streamsPerLink);
                updateLinkSummary();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.rightMargin = dp(6);
            stRow.addView(chip, clp);
        }

        // 4. Phase Duration
        sectionLabels.add(addSheetLabel(sheet, "PHASE DURATION"));
        LinearLayout durRow = new LinearLayout(this);
        durRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams drLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        drLp.bottomMargin = dp(20);
        sheet.addView(durRow, drLp);

        final int[] durOpts = {5, 10, 15, 30};
        final List<TextView> durChips = new ArrayList<>();
        for (int dOpt : durOpts) {
            final int val = dOpt;
            TextView chip = makeOptionChip(dOpt + "s", durationSec == dOpt);
            durChips.add(chip);
            chip.setOnClickListener(v -> {
                durationSec = val;
                prefs.edit().putInt("duration", val).apply();
                updateChipGroup(durChips, durOpts, durationSec);
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.rightMargin = dp(6);
            durRow.addView(chip, clp);
        }

        // Done button
        final TextView doneBtn = new TextView(this);
        doneBtn.setText("Done");
        doneBtn.setGravity(Gravity.CENTER);
        doneBtn.setTextSize(15f);
        doneBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        doneBtn.setPadding(dp(16), dp(14), dp(16), dp(14));
        doneBtn.setClickable(true);
        addSpringPress(doneBtn);
        doneBtn.setOnClickListener(v -> {
            try {
                int parsed = Integer.parseInt(portEt.getText().toString().trim());
                if (parsed >= 1 && parsed <= 65535) {
                    port = parsed;
                    prefs.edit().putInt("port", port).apply();
                    updateLinkSummary();
                }
            } catch (Throwable ignored) {}
            dlg.dismiss();
        });
        sheet.addView(doneBtn, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final Runnable styleSheet = () -> {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(pal.surfaceContainer);
            float rr = ExpressiveViews.dp(this, 28f);
            bg.setCornerRadii(new float[] { rr, rr, rr, rr, 0, 0, 0, 0 });
            sheet.setBackground(bg);
            handle.setBackground(rounded(pal.outlineVariant, 3));
            title.setTextColor(pal.onSurface);
            for (TextView lbl : sectionLabels) lbl.setTextColor(pal.onSurfaceVariant);
            for (int i = 0; i < keys.length; i++) {
                M3Palette sample = M3Palette.resolve(this, keys[i], pal.dark);
                boolean sel = keys[i].equals(accentKey);
                swatchCircles.get(i).setBackground(sel
                    ? roundedStroke(sample.primary, 18, pal.onSurface, 2.5f)
                    : rounded(sample.primary, 18));
                swatchNames.get(i).setTextColor(sel ? pal.onSurface : pal.onSurfaceVariant);
            }
            portEt.setBackground(rounded(pal.surfaceHigh, 14));
            portEt.setTextColor(pal.onSurface);
            updateChipGroup(portChips, presetPorts, port);
            updateChipGroup(streamChips, streamOpts, streamsPerLink);
            updateChipGroup(durChips, durOpts, durationSec);
            doneBtn.setBackground(rounded(pal.primary, 24));
            doneBtn.setTextColor(pal.onPrimary);
        };

        for (int i = 0; i < keys.length; i++) {
            final String k = keys[i];
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setClickable(true);
            addSpringPress(item);

            View circle = new View(this);
            item.addView(circle, new LinearLayout.LayoutParams(dp(34), dp(34)));
            swatchCircles.add(circle);

            TextView nm = new TextView(this);
            nm.setText(names[i]);
            nm.setSingleLine(true);
            nm.setTextSize(10.5f);
            nm.setPadding(0, dp(5), 0, 0);
            item.addView(nm);
            swatchNames.add(nm);

            item.setOnClickListener(v -> {
                accentKey = k;
                prefs.edit().putString("accent", k).apply();
                pal = M3Palette.resolve(this, accentKey, isSystemDark());
                applyTheme();
                styleSheet.run();
            });
            swatchRow.addView(item, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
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

    private TextView addSheetLabel(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(11f);
        tv.setLetterSpacing(0.08f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setTextColor(pal.onSurfaceVariant);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        parent.addView(tv, lp);
        return tv;
    }

    private TextView makeOptionChip(String text, boolean selected) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setSingleLine(true);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(13f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setPadding(dp(8), dp(10), dp(8), dp(10));
        tv.setClickable(true);
        addSpringPress(tv);
        tv.setBackground(rounded(selected ? pal.primary : pal.surfaceHigh, 16));
        tv.setTextColor(selected ? pal.onPrimary : pal.onSurface);
        return tv;
    }

    private void updateChipGroup(List<TextView> chips, int[] vals, int selected) {
        for (int i = 0; i < chips.size(); i++) {
            boolean sel = vals[i] == selected;
            chips.get(i).setBackground(rounded(sel ? pal.primary : pal.surfaceHigh, 16));
            chips.get(i).setTextColor(sel ? pal.onPrimary : pal.onSurface);
        }
    }
}
