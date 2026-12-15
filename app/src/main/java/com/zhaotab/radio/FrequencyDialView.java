package com.zhaotab.radio;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/**
 * 模拟收音机频率刻度尺：FM 87–108 / AM 530–1700。
 * 指针跟随当前电台频率；没有频率的电台隐藏指针，只保留刻度底纹。
 */
public class FrequencyDialView extends View {

    private final Paint axis = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint majorTick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint minorTick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickLabel = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint needle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint freqText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bandText = new Paint(Paint.ANTI_ALIAS_FLAG);

    private float lo = 87f, hi = 108f;   // 当前刻度范围
    private String band = "FM";
    private String label = "";
    private float value = 0f;
    private boolean hasFreq = false;

    public FrequencyDialView(Context c) { this(c, null); }
    public FrequencyDialView(Context c, AttributeSet a) {
        super(c, a);
        axis.setColor(Color.parseColor("#36435A"));  axis.setStrokeWidth(4);
        majorTick.setColor(Color.parseColor("#8FA0B8")); majorTick.setStrokeWidth(4);
        minorTick.setColor(Color.parseColor("#55657E")); minorTick.setStrokeWidth(2);
        tickLabel.setColor(Color.parseColor("#8FA0B8")); tickLabel.setTextSize(30);
        tickLabel.setTextAlign(Paint.Align.CENTER);
        needle.setColor(Color.parseColor("#FF5252")); needle.setStrokeWidth(9);
        freqText.setColor(Color.parseColor("#FFD24A")); freqText.setTextSize(60);
        freqText.setTextAlign(Paint.Align.CENTER); freqText.setFakeBoldText(true);
        bandText.setColor(Color.parseColor("#9FB0C8")); bandText.setTextSize(30);
    }

    /** 设置频率字符串，如 "FM 94.7" / "AM 900"；空或无法解析则隐藏指针 */
    public void setFrequency(String freq) {
        if (freq == null || freq.trim().isEmpty()) {
            hasFreq = false; label = ""; invalidate(); return;
        }
        String s = freq.trim();
        int sp = s.indexOf(' ');
        String b = sp > 0 ? s.substring(0, sp).toUpperCase() : "FM";
        String num = sp > 0 ? s.substring(sp + 1).trim() : s;
        try {
            float v = Float.parseFloat(num.replaceAll("[^0-9.]", ""));
            if ("AM".equals(b)) { lo = 530f; hi = 1700f; }
            else { lo = 87f; hi = 108f; b = "FM"; }
            band = b;
            value = v;
            label = b + " " + num;
            hasFreq = v >= lo && v <= hi;
        } catch (Exception e) {
            hasFreq = false; label = "";
        }
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;

        float pad = 60f;
        float x0 = pad, x1 = w - pad;
        float base = h * 0.66f;

        // 刻度轴
        c.drawLine(x0, base, x1, base, axis);

        // 20 等分刻度，每 4 格标注数字
        final int steps = 20;
        for (int i = 0; i <= steps; i++) {
            float x = x0 + (x1 - x0) * i / steps;
            boolean major = (i % 2 == 0);
            c.drawLine(x, base, x, base + (major ? 26 : 13), major ? majorTick : minorTick);
            if (major && i % 4 == 0) {
                float v = lo + (hi - lo) * i / steps;
                c.drawText(String.valueOf(Math.round(v)), x, base + 62, tickLabel);
            }
        }

        // 左侧波段标记
        c.drawText(band, x0 - 20, base + 12, bandText);

        if (hasFreq) {
            float x = x0 + (x1 - x0) * (value - lo) / (hi - lo);
            // 指针：竖线 + 顶部三角
            c.drawLine(x, h * 0.30f, x, base + 30, needle);
            c.drawLine(x - 16, h * 0.30f, x + 16, h * 0.30f, needle);
            c.drawLine(x - 16, h * 0.30f, x, h * 0.30f - 26, needle);
            c.drawLine(x + 16, h * 0.30f, x, h * 0.30f - 26, needle);
            // 频率大字居中
            c.drawText(label, w / 2f, h * 0.20f, freqText);
        }
    }
}
