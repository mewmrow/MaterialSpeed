package dev.materialhost.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.Choreographer;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

public final class HostViews {

    public static float dp(Context c, float v) {
        return v * c.getResources().getDisplayMetrics().density;
    }

    public static int dpx(Context c, float v) {
        return Math.round(dp(c, v));
    }

    public static final class EmblemView extends View {
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint acc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path scallop = new Path();

        public EmblemView(Context c) {
            super(c);
        }

        public void setColors(int bgCol, int fgCol, int accCol) {
            bg.setColor(bgCol);
            fg.setColor(fgCol);
            acc.setColor(accCol);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float cx = w * 0.5f, cy = h * 0.5f;
            float rBase = Math.min(w, h) * 0.44f, rAmp = Math.min(w, h) * 0.055f;
            scallop.reset();
            for (int i = 0; i <= 72; i++) {
                double th = i * 2.0 * Math.PI / 72.0;
                double r = rBase + rAmp * Math.cos(12.0 * th);
                float x = (float) (cx + r * Math.cos(th));
                float y = (float) (cy + r * Math.sin(th));
                if (i == 0) scallop.moveTo(x, y); else scallop.lineTo(x, y);
            }
            scallop.close();
            canvas.drawPath(scallop, bg);

            float u = Math.min(w, h), rp = u * 0.045f;
            canvas.drawRoundRect(cx - u * 0.22f, cy - u * 0.18f, cx + u * 0.22f, cy - u * 0.09f, rp, rp, fg);
            canvas.drawRoundRect(cx - u * 0.22f, cy - u * 0.045f, cx + u * 0.22f, cy + u * 0.045f, rp, rp, fg);
            canvas.drawRoundRect(cx - u * 0.22f, cy + u * 0.09f, cx + u * 0.08f, cy + u * 0.18f, rp, rp, fg);
            canvas.drawCircle(cx + u * 0.18f, cy + u * 0.135f, u * 0.05f, acc);
        }
    }

    public static final class GearIconView extends View {
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint st = new Paint(Paint.ANTI_ALIAS_FLAG);

        public GearIconView(Context c) {
            super(c);
            st.setStyle(Paint.Style.STROKE);
            st.setStrokeCap(Paint.Cap.ROUND);
        }

        public void setColors(int bgCol, int fgCol) {
            bg.setColor(bgCol);
            st.setColor(fgCol);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float r = Math.min(w, h) * 0.5f;
            canvas.drawRoundRect(0, 0, w, h, r, r, bg);
            float cx = w * 0.5f, cy = h * 0.5f, s = Math.min(w, h) * 0.24f;
            st.setStrokeWidth(dp(getContext(), 2.1f));
            canvas.drawCircle(cx, cy, s * 0.42f, st);
            for (int i = 0; i < 6; i++) {
                double a = i * Math.PI / 3.0;
                canvas.drawLine(
                    (float) (cx + Math.cos(a) * s * 0.72f), (float) (cy + Math.sin(a) * s * 0.72f),
                    (float) (cx + Math.cos(a) * s * 1.08f), (float) (cy + Math.sin(a) * s * 1.08f), st);
            }
        }
    }

    public static final class WavyView extends View implements Choreographer.FrameCallback {
        private final Paint wave = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private boolean running = false;
        private float activity = 0f;
        private float amp = 0f;
        private float phase = 0f;
        private long lastNs = 0L;
        private boolean posted = false;

        public WavyView(Context c) {
            super(c);
            wave.setStyle(Paint.Style.STROKE);
            wave.setStrokeCap(Paint.Cap.ROUND);
            wave.setStrokeJoin(Paint.Join.ROUND);
        }

        public void setState(boolean run, float mbps, int color) {
            this.running = run;
            this.activity = mbps;
            wave.setColor(color);
            if (!posted && isAttachedToWindow()) {
                posted = true;
                lastNs = 0L;
                Choreographer.getInstance().postFrameCallback(this);
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            posted = false;
            Choreographer.getInstance().removeFrameCallback(this);
        }

        @Override
        public void doFrame(long frameTimeNanos) {
            posted = false;
            float dt = lastNs == 0L ? 0.016f : Math.min(0.04f, (frameTimeNanos - lastNs) / 1e9f);
            lastNs = frameTimeNanos;

            float targetAmp = running ? (activity > 1f ? 1f : 0.45f) : 0f;
            amp += (targetAmp - amp) * Math.min(1f, dt * 6f);
            if (amp > 0.01f) phase += dt * (activity > 1f ? 9f : 4f);
            invalidate();

            if ((running || amp > 0.01f) && isAttachedToWindow()) {
                posted = true;
                Choreographer.getInstance().postFrameCallback(this);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 4 || h <= 4) return;
            wave.setStrokeWidth(dp(getContext(), 4f));
            float cy = h * 0.5f, maxA = dp(getContext(), 5.5f) * amp, wl = dp(getContext(), 26f);
            path.reset();
            boolean first = true;
            for (float x = dp(getContext(), 4f); x <= w - dp(getContext(), 4f); x += dp(getContext(), 3f)) {
                float y = cy + (float) Math.sin((x / wl) * 2.0 * Math.PI - phase) * maxA;
                if (first) { path.moveTo(x, y); first = false; } else { path.lineTo(x, y); }
            }
            canvas.drawPath(path, wave);
        }
    }

    public static final class DualSparklineView extends View {
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint txP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rxP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path linePath = new Path();
        private final Path fillPath = new Path();
        private final Path clipPath = new Path();
        private final RectF rf = new RectF();
        private final List<Float> txH = new ArrayList<>();
        private final List<Float> rxH = new ArrayList<>();
        private int txCol, rxCol;

        public DualSparklineView(Context c) {
            super(c);
            txP.setStyle(Paint.Style.STROKE);
            txP.setStrokeCap(Paint.Cap.ROUND);
            rxP.setStyle(Paint.Style.STROKE);
            rxP.setStrokeCap(Paint.Cap.ROUND);
        }

        public void setColors(int bgCol, int txColor, int rxColor) {
            bg.setColor(bgCol);
            this.txCol = txColor;
            this.rxCol = rxColor;
            txP.setColor(txColor);
            rxP.setColor(rxColor);
            invalidate();
        }

        public void push(float tx, float rx) {
            txH.add(tx); rxH.add(rx);
            if (txH.size() > 64) { txH.remove(0); rxH.remove(0); }
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float r = dp(getContext(), 16f);
            rf.set(0, 0, w, h);
            canvas.drawRoundRect(rf, r, r, bg);
            if (txH.size() < 2) return;

            canvas.save();
            clipPath.reset();
            clipPath.addRoundRect(rf, r, r, Path.Direction.CW);
            canvas.clipPath(clipPath);

            float maxV = 50f;
            for (float v : txH) if (v > maxV) maxV = v;
            for (float v : rxH) if (v > maxV) maxV = v;
            maxV *= 1.15f;

            drawSeries(canvas, txH, maxV, txCol, txP, w, h);
            drawSeries(canvas, rxH, maxV, rxCol, rxP, w, h);
            canvas.restore();
        }

        private void drawSeries(Canvas canvas, List<Float> list, float maxV, int col, Paint stroke, float w, float h) {
            float padTop = dp(getContext(), 10f), drawH = h - padTop - dp(getContext(), 4f);
            float step = w / 63f;
            float x0 = w - (list.size() - 1) * step;
            linePath.reset();
            fillPath.reset();
            float px = x0, py = padTop + drawH * (1f - Math.min(1f, list.get(0) / maxV));
            linePath.moveTo(px, py);
            fillPath.moveTo(px, h);
            fillPath.lineTo(px, py);
            for (int i = 1; i < list.size(); i++) {
                float x = x0 + i * step;
                float y = padTop + drawH * (1f - Math.min(1f, list.get(i) / maxV));
                float mx = (px + x) * 0.5f;
                linePath.cubicTo(mx, py, mx, y, x, y);
                fillPath.cubicTo(mx, py, mx, y, x, y);
                px = x; py = y;
            }
            fillPath.lineTo(px, h);
            fillPath.close();
            fillP.setShader(new LinearGradient(0, padTop, 0, h,
                M3Palette.withAlpha(col, 65), M3Palette.withAlpha(col, 5), Shader.TileMode.CLAMP));
            canvas.drawPath(fillPath, fillP);
            stroke.setStrokeWidth(dp(getContext(), 2.3f));
            canvas.drawPath(linePath, stroke);
        }
    }
}
