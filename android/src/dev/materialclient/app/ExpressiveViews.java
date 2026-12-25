package dev.materialclient.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class ExpressiveViews {

    public static float dp(Context c, float v) {
        return v * c.getResources().getDisplayMetrics().density;
    }

    public static int dpx(Context c, float v) {
        return Math.round(dp(c, v));
    }

    // ==================== 12-LOBE SCALLOP EMBLEM ====================
    public static final class EmblemView extends View implements Choreographer.FrameCallback {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint accentPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path scallop = new Path();
        private final Path arrow = new Path();
        private M3Palette p;
        private boolean spinning = false;
        private float angle = 0f;
        private float angularVel = 0f;
        private long lastFrameNs = 0L;
        private boolean framePosted = false;

        public EmblemView(Context c, M3Palette pal) {
            super(c);
            this.p = pal;
            applyPalette(pal);
        }

        public void applyPalette(M3Palette pal) {
            this.p = pal;
            bgPaint.setColor(pal.primaryContainer);
            fgPaint.setColor(pal.onPrimaryContainer);
            accentPaint.setColor(pal.primary);
            invalidate();
        }

        public void setActive(boolean active) {
            if (this.spinning == active) return;
            this.spinning = active;
            ensureAnimating();
        }

        private void ensureAnimating() {
            if (!framePosted && isAttachedToWindow()) {
                framePosted = true;
                lastFrameNs = 0L;
                Choreographer.getInstance().postFrameCallback(this);
            }
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (spinning || Math.abs(angularVel) > 0.2f) ensureAnimating();
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            framePosted = false;
            Choreographer.getInstance().removeFrameCallback(this);
        }

        @Override
        public void doFrame(long frameTimeNanos) {
            framePosted = false;
            float dt = lastFrameNs == 0L ? 0.016f : Math.min(0.05f, (frameTimeNanos - lastFrameNs) / 1e9f);
            lastFrameNs = frameTimeNanos;

            float targetVel = spinning ? 26f : 0f;
            angularVel += (targetVel - angularVel) * Math.min(1f, dt * 6f);
            angle = (angle + angularVel * dt) % 360f;
            invalidate();

            if (spinning || Math.abs(angularVel) > 0.25f) {
                framePosted = true;
                Choreographer.getInstance().postFrameCallback(this);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float cx = w * 0.5f, cy = h * 0.5f;
            float rBase = Math.min(w, h) * 0.44f;
            float rAmp = Math.min(w, h) * 0.055f;

            // Rotating expressive 12-lobe scallop
            canvas.save();
            canvas.rotate(angle, cx, cy);
            scallop.reset();
            int steps = 72;
            for (int i = 0; i <= steps; i++) {
                double th = (i * 2.0 * Math.PI) / steps;
                double r = rBase + rAmp * Math.cos(12.0 * th);
                float x = (float) (cx + r * Math.cos(th));
                float y = (float) (cy + r * Math.sin(th));
                if (i == 0) scallop.moveTo(x, y); else scallop.lineTo(x, y);
            }
            scallop.close();
            canvas.drawPath(scallop, bgPaint);
            canvas.restore();

            // Static crisp converging multi-link glyph
            float u = Math.min(w, h);
            float rPill = u * 0.055f;
            canvas.drawRoundRect(cx - u * 0.22f, cy - u * 0.14f, cx + u * 0.02f, cy - u * 0.03f, rPill, rPill, fgPaint);
            canvas.drawRoundRect(cx - u * 0.16f, cy + u * 0.03f, cx + u * 0.08f, cy + u * 0.14f, rPill, rPill, fgPaint);

            arrow.reset();
            arrow.moveTo(cx + u * 0.05f, cy - u * 0.17f);
            arrow.lineTo(cx + u * 0.24f, cy);
            arrow.lineTo(cx + u * 0.05f, cy + u * 0.17f);
            arrow.close();
            canvas.drawPath(arrow, accentPaint);
        }
    }

    // ==================== CRISP VECTOR ICON PILL ====================
    public static final class IconBadgeView extends View {
        public static final int ICON_DL = 0;
        public static final int ICON_UL = 1;
        public static final int ICON_PING = 2;
        public static final int ICON_JITTER = 3;
        public static final int ICON_SETTINGS = 4;
        public static final int ICON_REFRESH = 5;

        private final int iconType;
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private float cornerDp = 12f;

        public IconBadgeView(Context c, int iconType) {
            super(c);
            this.iconType = iconType;
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
        }

        public void setColors(int bgColor, int fgColor, float cornerRadiusDp) {
            bgPaint.setColor(bgColor);
            strokePaint.setColor(fgColor);
            this.cornerDp = cornerRadiusDp;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float cr = dp(getContext(), cornerDp);
            canvas.drawRoundRect(0, 0, w, h, cr, cr, bgPaint);

            float cx = w * 0.5f, cy = h * 0.5f;
            float s = Math.min(w, h) * 0.24f;
            strokePaint.setStrokeWidth(dp(getContext(), 2.1f));

            path.reset();
            switch (iconType) {
                case ICON_DL:
                    canvas.drawLine(cx, cy - s, cx, cy + s * 0.85f, strokePaint);
                    path.moveTo(cx - s * 0.72f, cy + s * 0.18f);
                    path.lineTo(cx, cy + s * 0.92f);
                    path.lineTo(cx + s * 0.72f, cy + s * 0.18f);
                    canvas.drawPath(path, strokePaint);
                    break;
                case ICON_UL:
                    canvas.drawLine(cx, cy + s, cx, cy - s * 0.85f, strokePaint);
                    path.moveTo(cx - s * 0.72f, cy - s * 0.18f);
                    path.lineTo(cx, cy - s * 0.92f);
                    path.lineTo(cx + s * 0.72f, cy - s * 0.18f);
                    canvas.drawPath(path, strokePaint);
                    break;
                case ICON_PING:
                    canvas.drawCircle(cx, cy, s * 0.95f, strokePaint);
                    canvas.drawLine(cx, cy, cx, cy - s * 0.52f, strokePaint);
                    canvas.drawLine(cx, cy, cx + s * 0.45f, cy + s * 0.25f, strokePaint);
                    break;
                case ICON_JITTER:
                    path.moveTo(cx - s * 1.15f, cy);
                    path.lineTo(cx - s * 0.58f, cy);
                    path.lineTo(cx - s * 0.25f, cy - s * 0.85f);
                    path.lineTo(cx + s * 0.25f, cy + s * 0.85f);
                    path.lineTo(cx + s * 0.58f, cy);
                    path.lineTo(cx + s * 1.15f, cy);
                    canvas.drawPath(path, strokePaint);
                    break;
                case ICON_SETTINGS:
                    canvas.drawCircle(cx, cy, s * 0.42f, strokePaint);
                    for (int i = 0; i < 6; i++) {
                        double a = i * Math.PI / 3.0;
                        float x1 = (float) (cx + Math.cos(a) * s * 0.72f);
                        float y1 = (float) (cy + Math.sin(a) * s * 0.72f);
                        float x2 = (float) (cx + Math.cos(a) * s * 1.08f);
                        float y2 = (float) (cy + Math.sin(a) * s * 1.08f);
                        canvas.drawLine(x1, y1, x2, y2, strokePaint);
                    }
                    break;
                case ICON_REFRESH:
                    RectF rf = new RectF(cx - s * 0.9f, cy - s * 0.9f, cx + s * 0.9f, cy + s * 0.9f);
                    canvas.drawArc(rf, -55f, 290f, false, strokePaint);
                    float ax = (float) (cx + Math.cos(Math.toRadians(-55)) * s * 0.9f);
                    float ay = (float) (cy + Math.sin(Math.toRadians(-55)) * s * 0.9f);
                    path.moveTo(ax - s * 0.45f, ay - s * 0.1f);
                    path.lineTo(ax + s * 0.08f, ay + s * 0.08f);
                    path.lineTo(ax - s * 0.06f, ay - s * 0.48f);
                    canvas.drawPath(path, strokePaint);
                    break;
            }
        }
    }

    // ==================== 120HZ SPRING SPEEDOMETER GAUGE ====================
    public static final class GaugeView extends View implements Choreographer.FrameCallback {
        private static final double[] TICKS = {0, 100, 500, 1000, 2500, 5000, 10000};
        private static final String[] TICK_LABELS = {"0", "100M", "500M", "1G", "2.5G", "5G", "10G"};
        private static final float START_DEG = 150f;
        private static final float SWEEP_DEG = 240f;

        private M3Palette p;
        private boolean useMbs = false;
        private boolean isUploadColor = false;
        private boolean activePulse = false;

        private float targetMbps = 0f;
        private float currentMbps = 0f;
        private float velMbps = 0f;

        private float targetFrac = 0f;
        private float currentFrac = 0f;
        private float velFrac = 0f;

        private float colorMix = 0f; // 0 = primary, 1 = tertiary
        private float pulseTime = 0f;
        private String subLabel = "";

        private long lastFrameNs = 0L;
        private boolean framePosted = false;

        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tipGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tipDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint unitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF arcRect = new RectF();

        public GaugeView(Context c, M3Palette pal) {
            super(c);
            this.p = pal;

            trackPaint.setStyle(Paint.Style.STROKE);
            trackPaint.setStrokeCap(Paint.Cap.ROUND);
            arcPaint.setStyle(Paint.Style.STROKE);
            arcPaint.setStrokeCap(Paint.Cap.ROUND);

            tickPaint.setTextAlign(Paint.Align.CENTER);
            tickPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

            valuePaint.setTextAlign(Paint.Align.CENTER);
            valuePaint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            valuePaint.setFontFeatureSettings("tnum");

            unitPaint.setTextAlign(Paint.Align.CENTER);
            unitPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

            subPaint.setTextAlign(Paint.Align.CENTER);
            subPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            subPaint.setFontFeatureSettings("tnum");

            applyPalette(pal);
        }

        public void applyPalette(M3Palette pal) {
            this.p = pal;
            trackPaint.setColor(pal.surfaceHighest);
            tickPaint.setColor(pal.onSurfaceVariant);
            valuePaint.setColor(pal.onSurface);
            unitPaint.setColor(pal.onSurfaceVariant);
            subPaint.setColor(pal.onSurfaceVariant);
            invalidate();
        }

        public void setUnitMbs(boolean mbs) {
            this.useMbs = mbs;
            invalidate();
        }

        public void setState(double mbps, boolean uploadTone, boolean active, String sub) {
            this.targetMbps = (float) Math.max(0.0, mbps);
            this.targetFrac = mapMbpsToFraction(mbps);
            this.isUploadColor = uploadTone;
            this.activePulse = active;
            this.subLabel = sub != null ? sub : "";
            ensureAnimating();
        }

        public void reset() {
            this.targetMbps = 0f;
            this.targetFrac = 0f;
            this.isUploadColor = false;
            this.activePulse = false;
            this.subLabel = "";
            ensureAnimating();
        }

        private static float mapMbpsToFraction(double mbps) {
            if (mbps <= 0) return 0f;
            int segs = TICKS.length - 1;
            for (int i = 0; i < segs; i++) {
                if (mbps <= TICKS[i + 1]) {
                    double t = (mbps - TICKS[i]) / (TICKS[i + 1] - TICKS[i]);
                    return (float) ((i + t) / segs);
                }
            }
            return 1f;
        }

        private void ensureAnimating() {
            if (!framePosted && isAttachedToWindow()) {
                framePosted = true;
                lastFrameNs = 0L;
                Choreographer.getInstance().postFrameCallback(this);
            }
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            ensureAnimating();
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            framePosted = false;
            Choreographer.getInstance().removeFrameCallback(this);
        }

        @Override
        public void doFrame(long frameTimeNanos) {
            framePosted = false;
            float dt = lastFrameNs == 0L ? 0.016f : Math.min(0.04f, (frameTimeNanos - lastFrameNs) / 1e9f);
            lastFrameNs = frameTimeNanos;

            // Spring physics for arc fraction (buttery smooth, slight expressive bounce)
            float kF = 135f, dF = 20.5f;
            float aF = kF * (targetFrac - currentFrac) - dF * velFrac;
            velFrac += aF * dt;
            currentFrac += velFrac * dt;
            if (currentFrac < 0f) { currentFrac = 0f; velFrac = 0f; }
            if (currentFrac > 1.03f) { currentFrac = 1.03f; velFrac *= 0.5f; }

            // Critically damped spring for digital readout number
            float kV = 160f, dV = 25.3f;
            float aV = kV * (targetMbps - currentMbps) - dV * velMbps;
            velMbps += aV * dt;
            currentMbps += velMbps * dt;
            if (currentMbps < 0f) { currentMbps = 0f; velMbps = 0f; }

            // Smooth phase color crossfade
            float targetMix = isUploadColor ? 1f : 0f;
            colorMix += (targetMix - colorMix) * Math.min(1f, dt * 8f);

            if (activePulse) {
                pulseTime += dt * 4.2f;
            }

            invalidate();

            boolean settled = Math.abs(targetFrac - currentFrac) < 0.0005f
                && Math.abs(velFrac) < 0.002f
                && Math.abs(targetMbps - currentMbps) < 0.05f
                && Math.abs(velMbps) < 0.5f
                && Math.abs(targetMix - colorMix) < 0.005f
                && !activePulse;

            if (!settled && isAttachedToWindow()) {
                framePosted = true;
                Choreographer.getInstance().postFrameCallback(this);
            } else if (settled) {
                currentFrac = targetFrac;
                currentMbps = targetMbps;
                colorMix = targetMix;
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;

            Context c = getContext();
            float stroke = dp(c, 16f);
            float topPad = dp(c, 26f);
            float botPad = dp(c, 22f);
            float sidePad = dp(c, 38f);
            float rByW = (w - sidePad * 2f) * 0.5f;
            float rByH = (h - topPad - botPad) / 1.52f;
            float r = Math.max(dp(c, 58f), Math.min(rByW, rByH));
            float cx = w * 0.5f;
            float dialTotalH = r * 1.52f + topPad + botPad;
            float cy = (h - dialTotalH) * 0.5f + topPad + r;

            arcRect.set(cx - r, cy - r, cx + r, cy + r);
            trackPaint.setStrokeWidth(stroke);
            arcPaint.setStrokeWidth(stroke);

            // Background expressive track
            canvas.drawArc(arcRect, START_DEG, SWEEP_DEG, false, trackPaint);

            // Scale tick labels around outer perimeter
            tickPaint.setTextSize(dp(c, 10.5f));
            float tickR = r + stroke * 0.5f + dp(c, 12f);
            for (int i = 0; i < TICK_LABELS.length; i++) {
                float deg = START_DEG + (SWEEP_DEG * i) / (TICK_LABELS.length - 1);
                double rad = Math.toRadians(deg);
                float tx = (float) (cx + Math.cos(rad) * tickR);
                float ty = (float) (cy + Math.sin(rad) * tickR) + dp(c, 3.5f);
                canvas.drawText(TICK_LABELS[i], tx, ty, tickPaint);
            }

            // Active color (smooth blend primary <-> tertiary)
            int activeColor = M3Palette.blend(p.primary, p.tertiary, colorMix);
            int activeOn = M3Palette.blend(p.onPrimary, p.surface, colorMix * 0.3f);
            arcPaint.setColor(activeColor);

            float clampedFrac = Math.max(0f, Math.min(1f, currentFrac));
            float sweep = clampedFrac * SWEEP_DEG;
            if (sweep > 0.5f) {
                canvas.drawArc(arcRect, START_DEG, sweep, false, arcPaint);

                // Expressive tip orb with gentle pulse when active
                double tipRad = Math.toRadians(START_DEG + sweep);
                float tipX = (float) (cx + Math.cos(tipRad) * r);
                float tipY = (float) (cy + Math.sin(tipRad) * r);
                if (activePulse) {
                    float pulse = 0.5f + 0.5f * (float) Math.sin(pulseTime);
                    tipGlowPaint.setColor(M3Palette.withAlpha(activeColor, (int) (45 + 45 * pulse)));
                    canvas.drawCircle(tipX, tipY, stroke * (0.72f + 0.18f * pulse), tipGlowPaint);
                }
                tipDotPaint.setColor(activeOn);
                canvas.drawCircle(tipX, tipY, stroke * 0.22f, tipDotPaint);
            }

            // Hero numeric readout
            double displayVal = useMbs ? (currentMbps / 8.0) : currentMbps;
            String numStr;
            if (displayVal >= 1000) {
                numStr = String.format(Locale.US, "%.0f", displayVal);
            } else if (displayVal >= 100) {
                numStr = String.format(Locale.US, "%.1f", displayVal);
            } else if (displayVal > 0.05) {
                numStr = String.format(Locale.US, "%.1f", displayVal);
            } else {
                numStr = "0.0";
            }

            float valSize = numStr.length() >= 5 ? dp(c, 38f) : dp(c, 46f);
            valuePaint.setTextSize(valSize);
            canvas.drawText(numStr, cx, cy + dp(c, 10f), valuePaint);

            // Unit label (Mbps or MB/s)
            unitPaint.setTextSize(dp(c, 13.5f));
            unitPaint.setColor(activeColor);
            String unitStr = useMbs ? "MB/s" : "Mbps";
            canvas.drawText(unitStr, cx, cy + dp(c, 31f), unitPaint);

            // Secondary Gbps / status hint inside bottom gap
            String bottomHint = subLabel;
            if (!useMbs && currentMbps >= 1000f) {
                bottomHint = String.format(Locale.US, "%.2f Gbps", currentMbps / 1000.0);
            }
            if (bottomHint != null && !bottomHint.isEmpty()) {
                subPaint.setTextSize(dp(c, 11.5f));
                subPaint.setColor(p.onSurfaceVariant);
                canvas.drawText(bottomHint, cx, cy + r * 0.58f, subPaint);
            }
        }
    }

    // ==================== M3 EXPRESSIVE WAVY PROGRESS BAR ====================
    public static final class WavyProgressView extends View implements Choreographer.FrameCallback {
        private M3Palette p;
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path wavePath = new Path();

        private boolean active = false;
        private boolean uploadTone = false;
        private float targetProg = 0f;
        private float curProg = 0f;
        private float amp = 0f;
        private float phase = 0f;
        private float colorMix = 0f;
        private long lastFrameNs = 0L;
        private boolean framePosted = false;

        public WavyProgressView(Context c, M3Palette pal) {
            super(c);
            this.p = pal;
            trackPaint.setStyle(Paint.Style.STROKE);
            trackPaint.setStrokeCap(Paint.Cap.ROUND);
            wavePaint.setStyle(Paint.Style.STROKE);
            wavePaint.setStrokeCap(Paint.Cap.ROUND);
            wavePaint.setStrokeJoin(Paint.Join.ROUND);
            applyPalette(pal);
        }

        public void applyPalette(M3Palette pal) {
            this.p = pal;
            trackPaint.setColor(pal.surfaceHighest);
            invalidate();
        }

        public void setProgress(float progress, boolean isActive, boolean isUpload) {
            this.targetProg = Math.max(0f, Math.min(1f, progress));
            this.active = isActive;
            this.uploadTone = isUpload;
            ensureAnimating();
        }

        private void ensureAnimating() {
            if (!framePosted && isAttachedToWindow()) {
                framePosted = true;
                lastFrameNs = 0L;
                Choreographer.getInstance().postFrameCallback(this);
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            framePosted = false;
            Choreographer.getInstance().removeFrameCallback(this);
        }

        @Override
        public void doFrame(long frameTimeNanos) {
            framePosted = false;
            float dt = lastFrameNs == 0L ? 0.016f : Math.min(0.04f, (frameTimeNanos - lastFrameNs) / 1e9f);
            lastFrameNs = frameTimeNanos;

            curProg += (targetProg - curProg) * Math.min(1f, dt * 10f);
            float targetAmp = active ? 1f : 0f;
            amp += (targetAmp - amp) * Math.min(1f, dt * 7f);
            float targetMix = uploadTone ? 1f : 0f;
            colorMix += (targetMix - colorMix) * Math.min(1f, dt * 8f);
            if (amp > 0.01f) {
                phase += dt * 7.5f;
            }
            invalidate();

            boolean settled = !active && amp < 0.005f
                && Math.abs(targetProg - curProg) < 0.001f
                && Math.abs(targetMix - colorMix) < 0.005f;
            if (!settled && isAttachedToWindow()) {
                framePosted = true;
                Choreographer.getInstance().postFrameCallback(this);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            Context c = getContext();
            float stroke = dp(c, 4.2f);
            float pad = dp(c, 4f);
            float cy = h * 0.5f;
            float x0 = pad, x1 = w - pad;
            float span = Math.max(1f, x1 - x0);
            float splitX = x0 + span * curProg;

            int activeCol = M3Palette.blend(p.primary, p.tertiary, colorMix);
            trackPaint.setStrokeWidth(stroke);
            wavePaint.setStrokeWidth(stroke);
            wavePaint.setColor(activeCol);
            dotPaint.setColor(activeCol);

            // Inactive remaining track (with M3 gap)
            float gap = curProg > 0.01f && curProg < 0.99f ? dp(c, 6f) : 0f;
            if (splitX + gap < x1) {
                canvas.drawLine(splitX + gap, cy, x1, cy, trackPaint);
            }
            // Right-end M3 expressive stop indicator dot
            canvas.drawCircle(x1, cy, stroke * 0.55f, dotPaint);

            // Active wavy segment
            if (splitX > x0 + 1f) {
                float maxWave = dp(c, 3.8f) * amp;
                float wavelength = dp(c, 22f);
                wavePath.reset();
                float step = dp(c, 2.5f);
                boolean first = true;
                for (float x = x0; x <= splitX; x += step) {
                    float edgeFade = Math.min(1f, Math.min((x - x0) / dp(c, 10f), (splitX - x) / dp(c, 10f)));
                    if (edgeFade < 0f) edgeFade = 0f;
                    float y = cy + (float) Math.sin((x / wavelength) * 2.0 * Math.PI - phase) * maxWave * edgeFade;
                    if (first) { wavePath.moveTo(x, y); first = false; } else { wavePath.lineTo(x, y); }
                }
                wavePath.lineTo(splitX, cy);
                canvas.drawPath(wavePath, wavePaint);
            }
        }
    }

    // ==================== MULTI-LINK BEZIER SPARKLINE ====================
    public static final class MultiSparklineView extends View {
        private static final int MAX_PTS = 90;
        private M3Palette p;
        private final List<Float> totalHist = new ArrayList<>();
        private final List<float[]> perLinkHist = new ArrayList<>();
        private boolean uploadTone = false;
        private float smoothMax = 100f;

        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint subLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path linePath = new Path();
        private final Path fillPath = new Path();
        private final Path clipPath = new Path();
        private final RectF bounds = new RectF();

        public MultiSparklineView(Context c, M3Palette pal) {
            super(c);
            this.p = pal;
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeCap(Paint.Cap.ROUND);
            linePaint.setStrokeJoin(Paint.Join.ROUND);
            subLinePaint.setStyle(Paint.Style.STROKE);
            subLinePaint.setStrokeCap(Paint.Cap.ROUND);
            subLinePaint.setStrokeJoin(Paint.Join.ROUND);
            applyPalette(pal);
        }

        public void applyPalette(M3Palette pal) {
            this.p = pal;
            bgPaint.setColor(pal.surfaceHigh);
            invalidate();
        }

        public void clear() {
            totalHist.clear();
            perLinkHist.clear();
            smoothMax = 100f;
            uploadTone = false;
            invalidate();
        }

        public void pushSample(double totalMbps, double[] perLink, boolean isUpload) {
            this.uploadTone = isUpload;
            totalHist.add((float) Math.max(0.0, totalMbps));
            float[] arr = new float[perLink != null ? perLink.length : 0];
            for (int i = 0; i < arr.length; i++) arr[i] = (float) Math.max(0.0, perLink[i]);
            perLinkHist.add(arr);
            if (totalHist.size() > MAX_PTS) {
                totalHist.remove(0);
                perLinkHist.remove(0);
            }
            float peak = 50f;
            for (float v : totalHist) if (v > peak) peak = v;
            float targetMax = peak * 1.15f;
            smoothMax += (targetMax - smoothMax) * 0.25f;
            if (smoothMax < peak * 1.05f) smoothMax = peak * 1.05f;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            Context c = getContext();
            float r = dp(c, 18f);
            bounds.set(0, 0, w, h);
            canvas.drawRoundRect(bounds, r, r, bgPaint);

            if (totalHist.size() < 2) return;

            canvas.save();
            clipPath.reset();
            clipPath.addRoundRect(bounds, r, r, Path.Direction.CW);
            canvas.clipPath(clipPath);

            float padTop = dp(c, 10f);
            float padBot = dp(c, 4f);
            float drawH = h - padTop - padBot;
            int n = totalHist.size();
            float stepX = w / (float) (MAX_PTS - 1);
            float startX = w - (n - 1) * stepX;

            // Subtle per-adapter curves if > 1 link
            int linkCount = perLinkHist.isEmpty() ? 0 : perLinkHist.get(perLinkHist.size() - 1).length;
            if (linkCount > 1) {
                subLinePaint.setStrokeWidth(dp(c, 1.4f));
                for (int li = 0; li < linkCount; li++) {
                    subLinePaint.setColor(M3Palette.withAlpha(p.linkAccent(li), 125));
                    linePath.reset();
                    boolean started = false;
                    float px = 0, py = 0;
                    for (int i = 0; i < n; i++) {
                        float[] sample = perLinkHist.get(i);
                        float v = li < sample.length ? sample[li] : 0f;
                        float x = startX + i * stepX;
                        float y = padTop + drawH * (1f - Math.min(1f, v / smoothMax));
                        if (!started) {
                            linePath.moveTo(x, y);
                            started = true;
                        } else {
                            float mx = (px + x) * 0.5f;
                            linePath.cubicTo(mx, py, mx, y, x, y);
                        }
                        px = x; py = y;
                    }
                    canvas.drawPath(linePath, subLinePaint);
                }
            }

            // Combined TOTAL curve + smooth gradient fill
            int col = uploadTone ? p.tertiary : p.primary;
            linePath.reset();
            fillPath.reset();
            float prevX = startX;
            float prevY = padTop + drawH * (1f - Math.min(1f, totalHist.get(0) / smoothMax));
            linePath.moveTo(prevX, prevY);
            fillPath.moveTo(prevX, h);
            fillPath.lineTo(prevX, prevY);
            for (int i = 1; i < n; i++) {
                float x = startX + i * stepX;
                float y = padTop + drawH * (1f - Math.min(1f, totalHist.get(i) / smoothMax));
                float mx = (prevX + x) * 0.5f;
                linePath.cubicTo(mx, prevY, mx, y, x, y);
                fillPath.cubicTo(mx, prevY, mx, y, x, y);
                prevX = x; prevY = y;
            }
            fillPath.lineTo(prevX, h);
            fillPath.close();

            fillPaint.setShader(new LinearGradient(0, padTop, 0, h,
                M3Palette.withAlpha(col, 85), M3Palette.withAlpha(col, 6), Shader.TileMode.CLAMP));
            canvas.drawPath(fillPath, fillPaint);

            linePaint.setStrokeWidth(dp(c, 2.4f));
            linePaint.setColor(col);
            canvas.drawPath(linePath, linePaint);

            canvas.restore();
        }
    }

    // ==================== PER-LINK SMOOTH HORIZONTAL BAR ====================
    public static final class LinkBarView extends View {
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float targetFrac = 0f;
        private float curFrac = 0f;

        public LinkBarView(Context c) {
            super(c);
        }

        public void setColors(int trackColor, int fillColor) {
            trackPaint.setColor(trackColor);
            fillPaint.setColor(fillColor);
            invalidate();
        }

        public void setFraction(float frac) {
            this.targetFrac = Math.max(0f, Math.min(1f, frac));
            postInvalidateOnAnimation();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float r = h * 0.5f;
            canvas.drawRoundRect(0, 0, w, h, r, r, trackPaint);

            float diff = targetFrac - curFrac;
            if (Math.abs(diff) > 0.002f) {
                curFrac += diff * 0.22f;
                postInvalidateOnAnimation();
            } else {
                curFrac = targetFrac;
            }

            float fw = w * curFrac;
            if (fw > 1f) {
                canvas.drawRoundRect(0, 0, Math.max(h, fw), h, r, r, fillPaint);
            }
        }
    }

    // ==================== MORPHING EXPRESSIVE HERO CTA BUTTON ====================
    public static final class ExpressiveCtaButton extends View {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path glyph = new Path();
        private final RectF rect = new RectF();

        private String label = "Start Test";
        private boolean runningState = false;
        private float morphT = 0f; // 0 = pill (28dp), 1 = squircle (16dp)
        private ValueAnimator morphAnim;

        private int idleBg, idleFg, activeBg, activeFg;

        public ExpressiveCtaButton(Context c, M3Palette pal) {
            super(c);
            setClickable(true);
            setFocusable(true);
            textPaint.setTextAlign(Paint.Align.LEFT);
            textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            textPaint.setTextSize(dp(c, 16f));
            applyPalette(pal);
        }

        public void applyPalette(M3Palette pal) {
            idleBg = pal.primary;
            idleFg = pal.onPrimary;
            activeBg = pal.tertiaryContainer;
            activeFg = pal.onTertiaryContainer;
            invalidate();
        }

        public void setRunning(boolean running, String newLabel) {
            this.label = newLabel;
            if (this.runningState == running) {
                invalidate();
                return;
            }
            this.runningState = running;
            if (morphAnim != null) morphAnim.cancel();
            morphAnim = ValueAnimator.ofFloat(morphT, running ? 1f : 0f);
            morphAnim.setDuration(280);
            morphAnim.setInterpolator(new OvershootInterpolator(1.2f));
            morphAnim.addUpdateListener(a -> {
                morphT = Math.max(0f, Math.min(1f, (Float) a.getAnimatedValue()));
                invalidate();
            });
            morphAnim.start();
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    animate().scaleX(0.955f).scaleY(0.955f)
                        .setDuration(105)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    animate().scaleX(1f).scaleY(1f)
                        .setDuration(240)
                        .setInterpolator(new OvershootInterpolator(2.2f))
                        .start();
                    break;
            }
            return super.onTouchEvent(event);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            Context c = getContext();

            float rIdle = h * 0.5f;
            float rActive = dp(c, 16f);
            float cr = rIdle + (rActive - rIdle) * morphT;

            int bg = M3Palette.blend(idleBg, activeBg, morphT);
            int fg = M3Palette.blend(idleFg, activeFg, morphT);
            bgPaint.setColor(bg);
            textPaint.setColor(fg);

            rect.set(0, 0, w, h);
            canvas.drawRoundRect(rect, cr, cr, bgPaint);

            float textW = textPaint.measureText(label);
            float iconSize = dp(c, 13f);
            float gap = dp(c, 10f);
            float totalW = iconSize + gap + textW;
            float startX = (w - totalW) * 0.5f;
            float cy = h * 0.5f;

            // Play triangle or Stop rounded square
            if (runningState) {
                float sq = iconSize * 0.85f;
                float sqR = dp(c, 3f);
                canvas.drawRoundRect(startX, cy - sq * 0.5f, startX + sq, cy + sq * 0.5f, sqR, sqR, textPaint);
            } else {
                glyph.reset();
                glyph.moveTo(startX + dp(c, 1f), cy - iconSize * 0.52f);
                glyph.lineTo(startX + iconSize, cy);
                glyph.lineTo(startX + dp(c, 1f), cy + iconSize * 0.52f);
                glyph.close();
                canvas.drawPath(glyph, textPaint);
            }

            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float ty = cy - (fm.ascent + fm.descent) * 0.5f;
            canvas.drawText(label, startX + iconSize + gap, ty, textPaint);
        }
    }
}
