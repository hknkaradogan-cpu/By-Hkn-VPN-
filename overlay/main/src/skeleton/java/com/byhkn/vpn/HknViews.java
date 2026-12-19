package com.byhkn.vpn;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.LinearInterpolator;

import java.util.Random;

/** Custom drawn views for the HKN VPN look. */
public class HknViews {

    public static final int BLUE = Color.parseColor("#FFC21A"); // accent (gold)
    public static final int GOLD = Color.parseColor("#FFC21A");
    public static final int GREEN = Color.parseColor("#2BFF6E");
    public static final int ORANGE = Color.parseColor("#FFB020");

    /** Glowing network of dots and arcs, like a world map at night. */
    public static class NetworkBackground extends View {
        private final float[] pts;
        private final int[][] links;
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint speck = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float[] specks;
        private float phase = 0;

        // rough continent anchor points in 0..1 space
        private static final float[] ANCHORS = {
                .15f, .30f, .22f, .42f, .30f, .52f, .28f, .70f, .34f, .82f,  // Americas
                .48f, .30f, .52f, .40f, .55f, .58f, .50f, .72f,            // Europe/Africa
                .66f, .30f, .74f, .42f, .82f, .35f, .86f, .55f, .88f, .78f // Asia/Oceania
        };

        public NetworkBackground(Context c) {
            super(c);
            setLayerType(LAYER_TYPE_SOFTWARE, null);
            pts = ANCHORS;
            links = new int[][]{{0, 5}, {1, 6}, {2, 9}, {5, 9}, {6, 10}, {9, 11}, {10, 12}, {1, 3}, {7, 13}, {11, 13}, {0, 10}};
            dot.setColor(Color.WHITE);
            glow.setColor(BLUE);
            glow.setMaskFilter(new BlurMaskFilter(18, BlurMaskFilter.Blur.NORMAL));
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(2.2f);
            line.setColor(Color.argb(140, 80, 190, 255));
            Random r = new Random(7);
            specks = new float[900];
            for (int i = 0; i < specks.length; i += 3) {
                int a = r.nextInt(pts.length / 2);
                double ang = r.nextDouble() * Math.PI * 2, rad = Math.abs(r.nextGaussian()) * 0.07;
                specks[i] = (float) (pts[a * 2] + Math.cos(ang) * rad);
                specks[i + 1] = (float) (pts[a * 2 + 1] + Math.sin(ang) * rad * 0.8);
                specks[i + 2] = r.nextFloat();
            }
            ValueAnimator va = ValueAnimator.ofFloat(0, 1);
            va.setDuration(4000);
            va.setRepeatCount(ValueAnimator.INFINITE);
            va.setInterpolator(new LinearInterpolator());
            va.addUpdateListener(a -> {
                phase = (float) a.getAnimatedValue();
                invalidate();
            });
            va.start();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            Paint bg = new Paint();
            bg.setShader(new RadialGradient(w / 2, h / 2, Math.max(w, h) * 0.7f,
                    Color.parseColor("#0A2A66"), Color.parseColor("#020B22"), Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, bg);
            for (int i = 0; i < specks.length; i += 3) {
                speck.setColor(Color.argb((int) (60 + 120 * specks[i + 2]), 40, 140, 255));
                c.drawCircle(specks[i] * w, specks[i + 1] * h, 1.6f + specks[i + 2] * 2f, speck);
            }
            for (int[] l : links) {
                float x1 = pts[l[0] * 2] * w, y1 = pts[l[0] * 2 + 1] * h;
                float x2 = pts[l[1] * 2] * w, y2 = pts[l[1] * 2 + 1] * h;
                Path p = new Path();
                p.moveTo(x1, y1);
                p.quadTo((x1 + x2) / 2, Math.min(y1, y2) - h * 0.12f, x2, y2);
                c.drawPath(p, line);
            }
            for (int i = 0; i < pts.length; i += 2) {
                float pulse = (float) (0.6 + 0.4 * Math.sin((phase + i * 0.07) * Math.PI * 2));
                glow.setAlpha((int) (200 * pulse));
                c.drawCircle(pts[i] * w, pts[i + 1] * h, 12 * pulse + 6, glow);
                c.drawCircle(pts[i] * w, pts[i + 1] * h, 4.5f, dot);
            }
        }
    }

    /** Big round power button with a neon ring. */
    public static class PowerButton extends View {
        private int color = GREEN;
        private String label = "Bağlan";
        private float spin = 0;
        private boolean busy = false;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ValueAnimator anim;

        public PowerButton(Context c) {
            super(c);
            setLayerType(LAYER_TYPE_SOFTWARE, null);
            setClickable(true);
            anim = ValueAnimator.ofFloat(0, 360);
            anim.setDuration(1200);
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.setInterpolator(new LinearInterpolator());
            anim.addUpdateListener(a -> {
                spin = (float) a.getAnimatedValue();
                invalidate();
            });
        }

        public void setState(int color, String label, boolean busy) {
            this.color = color;
            this.label = label;
            this.busy = busy;
            if (busy && !anim.isRunning()) anim.start();
            if (!busy && anim.isRunning()) anim.cancel();
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), cx = w / 2, cy = h / 2;
            float r = Math.min(w, h) / 2f * 0.78f;
            // glow
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(r * 0.16f);
            p.setColor(color);
            p.setMaskFilter(new BlurMaskFilter(r * 0.18f, BlurMaskFilter.Blur.NORMAL));
            c.drawCircle(cx, cy, r, p);
            p.setMaskFilter(null);
            // body
            p.setStyle(Paint.Style.FILL);
            p.setShader(new RadialGradient(cx, cy - r * 0.3f, r * 1.2f,
                    Color.parseColor("#2A2418"), Color.parseColor("#050403"), Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, r, p);
            p.setShader(null);
            // ring
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(r * 0.07f);
            p.setColor(color);
            if (busy) {
                p.setAlpha(70);
                c.drawCircle(cx, cy, r, p);
                p.setAlpha(255);
                c.drawArc(new RectF(cx - r, cy - r, cx + r, cy + r), spin, 110, false, p);
            } else {
                c.drawCircle(cx, cy, r, p);
            }
            // power icon
            float ir = r * 0.32f, iy = cy - r * 0.16f;
            p.setStrokeWidth(r * 0.085f);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setMaskFilter(new BlurMaskFilter(r * 0.05f, BlurMaskFilter.Blur.SOLID));
            c.drawArc(new RectF(cx - ir, iy - ir, cx + ir, iy + ir), -60, 300, false, p);
            c.drawLine(cx, iy - ir * 1.25f, cx, iy - ir * 0.1f, p);
            p.setMaskFilter(null);
            // label
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.WHITE);
            p.setTextAlign(Paint.Align.CENTER);
            p.setFakeBoldText(true);
            p.setTextSize(r * (label.length() > 10 ? 0.17f : 0.22f));
            c.drawText(label, cx, cy + r * 0.52f, p);
        }
    }

    /** Four green signal bars. */
    public static class SignalBars extends View {
        private int level = 4;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        public SignalBars(Context c) {
            super(c);
        }

        public void setLevel(int l) {
            level = l;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), bw = w / 5.5f;
            for (int i = 0; i < 4; i++) {
                p.setColor(i < level ? GREEN : Color.argb(60, 255, 255, 255));
                float bh = h * (0.4f + 0.2f * i), x = i * bw * 1.45f;
                c.drawRoundRect(new RectF(x, h - bh, x + bw, h), bw / 3, bw / 3, p);
            }
        }
    }

    /** Selection radio circle. */
    public static class Radio extends View {
        private boolean on;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        public Radio(Context c) {
            super(c);
            setLayerType(LAYER_TYPE_SOFTWARE, null);
        }

        public void setOn(boolean o) {
            on = o;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = Math.min(cx, cy) * 0.8f;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(r * 0.14f);
            p.setColor(on ? BLUE : Color.argb(140, 200, 210, 230));
            if (on) p.setMaskFilter(new BlurMaskFilter(r * 0.25f, BlurMaskFilter.Blur.SOLID));
            c.drawCircle(cx, cy, r, p);
            p.setMaskFilter(null);
            if (on) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(BLUE);
                c.drawCircle(cx, cy, r * 0.62f, p);
            }
        }
    }

    /** Horizontal gradient underline for the selected tab. */
    public static Shader tabGlow(float w) {
        return new LinearGradient(0, 0, w, 0, new int[]{Color.TRANSPARENT, BLUE, Color.TRANSPARENT}, null, Shader.TileMode.CLAMP);
    }
}
