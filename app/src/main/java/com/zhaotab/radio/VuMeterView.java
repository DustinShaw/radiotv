package com.zhaotab.radio;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/**
 * 老式收音机 LED 电平表：随音频音量大小点亮红/黄/绿 LED，带峰值保持。
 * 电平由 RadioService 通过 Visualizer 采集真实波形后回调驱动。
 */
public class VuMeterView extends View {

    private static final int LEDS = 14;
    private final Paint on = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint off = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cap = new Paint(Paint.ANTI_ALIAS_FLAG);

    private float level = 0f;   // 0..1 当前电平
    private float peak = 0f;    // 峰值保持

    public VuMeterView(Context c) { this(c, null); }
    public VuMeterView(Context c, AttributeSet a) {
        super(c, a);
        off.setColor(Color.parseColor("#2A3344"));
        cap.setColor(Color.parseColor("#FFD24A"));
    }

    /** 电平 0..1 */
    public void setLevel(float v) {
        level = v < 0f ? 0f : (v > 1f ? 1f : v);
        if (level > peak) peak = level;
        invalidate();
    }

    public void reset() {
        level = 0f; peak = 0f; invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;

        float pad = 8f;
        float total = w - pad * 2;
        float gap = 6f;
        float ledW = (total - gap * (LEDS - 1)) / LEDS;
        float top = h * 0.28f, bottom = h * 0.78f;

        int lit = Math.round(level * LEDS);
        for (int i = 0; i < LEDS; i++) {
            float x = pad + i * (ledW + gap);
            boolean active = i < lit;
            if (active) {
                // 绿 → 黄 → 红
                if (i < LEDS * 0.55f) on.setColor(Color.parseColor("#5BD46A"));
                else if (i < LEDS * 0.8f) on.setColor(Color.parseColor("#FFC93C"));
                else on.setColor(Color.parseColor("#FF4D4D"));
            }
            c.drawRoundRect(x, top, x + ledW, bottom, 6, 6, active ? on : off);
        }

        // 峰值指示：一根淡黄竖条悬停在峰值上方
        if (peak > 0.02f) {
            int pk = Math.min(LEDS - 1, Math.round(peak * LEDS) - 1);
            float px = pad + pk * (ledW + gap) + ledW / 2f;
            c.drawLine(px, top - 10, px, bottom + 10, cap);
        }

        // 峰值缓慢回落
        if (peak > 0f) {
            peak -= 0.015f;
            if (peak < 0f) peak = 0f;
            postInvalidateDelayed(60);
        }
    }
}
