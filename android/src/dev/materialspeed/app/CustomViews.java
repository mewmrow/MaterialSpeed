package dev.materialspeed.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import java.util.ArrayList;
import java.util.List;

public final class CustomViews {

    /** 12-lobe Material 3 Expressive Scallop Badge + Lightning Bolt */
    public static final class EmblemView extends View {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path scallop = new Path();
        private final Path bolt = new Path();
        private int lastW = -1;

        public EmblemView(Context c) { super(c); }

        public void setColors(int containerColor, int onContainerColor) {
            bgPaint.setColor(containerColor);
            fgPaint.setColor(onContainerColor);
            invalidate();
        }

        private void rebuildPaths(int w, int h) {
            float sz = Math.min(w, h);
            float cx = w * 0.5f, cy = h * 0.5f;
            scallop.reset();
            int steps = 96;
            float baseR = sz * 0.44f, amp = sz * 0.042f;
            for (int i = 0; i <= steps; i++) {
                double th = (i / (double) steps) * Math.PI * 2.0;
                double r = baseR + amp * Math.cos(12.0 * th);
                float x = (float) (cx + r * Math.cos(th));
                float y = (float) (cy + r * Math.sin(th));
                if (i == 0) scallop.moveTo(x, y); else scallop.lineTo(x, y);
            }
            scallop.close();

            float s = sz / 48f;
            float ox = cx - 24f * s, oy = cy - 24f * s;
            bolt.reset();
            bolt.moveTo(ox + 26f * s, oy + 12f * s);
            bolt.lineTo(ox + 16.5f * s, oy + 25.5f * s);
            bolt.lineTo(ox + 23.2f * s, oy + 25.5f * s);
            bolt.lineTo(ox + 21.6f * s, oy + 36.5f * s);
            bolt.lineTo(ox + 32f * s, oy + 22.5f * s);
            bolt.lineTo(ox + 25.2f * s, oy + 22.5f * s);
            bolt.close();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (getWidth() != lastW) {
                lastW = getWidth();
                rebuildPaths(getWidth(), getHeight());
            }
            canvas.drawPath(scallop, bgPaint);
            canvas.drawPath(bolt, fgPaint);
        }
    }

    /** Signature Material 3 Expressive Sinusoidal Wavy Activity Indicator */
    public static final class WavyView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private float phase = 0f;
        private boolean active = false;
        private float traffic = 0f;
        private int activeColor = Color.WHITE;
        private int idleColor = Color.GRAY;

        public WavyView(Context c) {
            super(c);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        public void setState(boolean running, float mbps, int activeCol, int idleCol) {
            this.active = running;
            this.traffic = mbps;
            this.activeColor = activeCol;
            this.idleColor = idleCol;
            if (running) {
                phase += 0.16f + Math.min(0.40f, mbps / 800f);
            }
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w < 10) return;
            float d = getResources().getDisplayMetrics().density;
            paint.setStrokeWidth(3.8f * d);
            paint.setColor(active ? activeColor : idleColor);

            float midY = h * 0.5f;
            float amp = active ? ((traffic > 1f ? 6.2f : 2.8f) * d) : 0f;
            float wl = 28f * d;
            float pad = 4f * d;

            path.reset();
            for (float x = pad; x <= w - pad; x += 2.5f * d) {
                float y = (float) (midY + Math.sin((x / wl) * Math.PI * 2.0 - phase) * amp);
                if (x == pad) path.moveTo(x, y); else path.lineTo(x, y);
            }
            canvas.drawPath(path, paint);
        }
    }

    /** Dual-Series M3 Expressive TX/RX Sparkline */
    public static final class SparklineView extends View {
        private final List<Float> tx = new ArrayList<>();
        private final List<Float> rx = new ArrayList<>();
        private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path linePath = new Path();
        private final Path fillPath = new Path();
        private int txColor = Color.WHITE;
        private int rxColor = Color.LTGRAY;

        public SparklineView(Context c) {
            super(c);
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeCap(Paint.Cap.ROUND);
            linePaint.setStrokeJoin(Paint.Join.ROUND);
            fillPaint.setStyle(Paint.Style.FILL);
        }

        public void setColors(int txCol, int rxCol) {
            this.txColor = txCol;
            this.rxColor = rxCol;
            invalidate();
        }

        public void push(float txMbps, float rxMbps) {
            tx.add(txMbps);
            rx.add(rxMbps);
            if (tx.size() > 48) { tx.remove(0); rx.remove(0); }
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (tx.size() < 2 || w < 10 || h < 10) return;
            float d = getResources().getDisplayMetrics().density;
            linePaint.setStrokeWidth(2.4f * d);

            float maxV = 10f;
            for (int i = 0; i < tx.size(); i++) {
                if (tx.get(i) > maxV) maxV = tx.get(i);
                if (rx.get(i) > maxV) maxV = rx.get(i);
            }
            maxV *= 1.15f;

            drawSeries(canvas, tx, maxV, w, h, d, txColor);
            drawSeries(canvas, rx, maxV, w, h, d, rxColor);
        }

        private void drawSeries(Canvas canvas, List<Float> pts, float maxV, float w, float h, float d, int col) {
            float step = w / Math.max(1, pts.size() - 1);
            linePath.reset();
            fillPath.reset();
            fillPath.moveTo(0, h);
            for (int i = 0; i < pts.size(); i++) {
                float x = i * step;
                float y = h - 4f * d - (pts.get(i) / maxV) * (h - 8f * d);
                if (i == 0) linePath.moveTo(x, y); else linePath.lineTo(x, y);
                fillPath.lineTo(x, y);
            }
            fillPath.lineTo(w, h);
            fillPath.close();

            fillPaint.setColor(Color.argb(42, Color.red(col), Color.green(col), Color.blue(col)));
            canvas.drawPath(fillPath, fillPaint);
            linePaint.setColor(col);
            canvas.drawPath(linePath, linePaint);
        }
    }

    /** Crisp Scannable QR Code View */
    public static final class QrView extends View {
        private final Paint darkPaint = new Paint();
        private boolean[][] matrix;

        public QrView(Context c) {
            super(c);
            darkPaint.setColor(Color.rgb(20, 18, 24));
        }

        public void setText(String url) {
            try {
                matrix = (url == null || url.isEmpty()) ? null : QrEncoder.encode(url);
            } catch (Throwable ignored) {
                matrix = null;
            }
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (matrix == null) return;
            int n = matrix.length;
            float sz = Math.min(getWidth(), getHeight());
            float cell = sz / n;
            float ox = (getWidth() - sz) * 0.5f;
            float oy = (getHeight() - sz) * 0.5f;
            for (int y = 0; y < n; y++) {
                for (int x = 0; x < n; x++) {
                    if (!matrix[y][x]) continue;
                    float l = ox + x * cell;
                    float t = oy + y * cell;
                    canvas.drawRect(l, t, l + cell + 0.5f, t + cell + 0.5f, darkPaint);
                }
            }
        }
    }
}
