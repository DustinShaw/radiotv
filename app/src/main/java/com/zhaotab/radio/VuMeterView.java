package com.zhaotab.radio;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/**
 * 单个红灯：亮度随音量电平变化（静音暗红 → 大声亮红）。
 * 电平优先来自 RadioService 的 Visualizer 回调；无权限时由 Activity 动画兜底。
 */
public class VuMeterView extends View {

    private final Paint lamp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float level = 0f;   // 0..1

    public VuMeterView(Context c) { this(c, null); }
    public VuMeterView(Context c, AttributeSet a) { super(c, a); }

    /** 电平 0..1 */
    public void setLevel(float v) {
        float next = v < 0f ? 0f : (v > 1f ? 1f : v);
        if (next == level) return;
        level = next;
        invalidate();
    }

    public void reset() {
        if (level != 0f) { level = 0f; invalidate(); }
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;

        float cx = w / 2f, cy = h / 2f;
        float r = Math.min(w, h) / 2f - 3f;
        if (r <= 0f) return;

        // 暗红 → 亮红，随电平平滑插值
        int dark = Color.rgb(0x4A, 0x20, 0x24);
        int bright = Color.rgb(0xFF, 0x3B, 0x30);
        float t = level * level * (3f - 2f * level);   // smoothstep，低电平更暗
        int rC = (int) (Color.red(dark) + (Color.red(bright) - Color.red(dark)) * t);
        int gC = (int) (Color.green(dark) + (Color.green(bright) - Color.green(dark)) * t);
        int bC = (int) (Color.blue(dark) + (Color.blue(bright) - Color.blue(dark)) * t);
        lamp.setColor(Color.rgb(rC, gC, bC));

        c.drawCircle(cx, cy, r, lamp);
    }
}
