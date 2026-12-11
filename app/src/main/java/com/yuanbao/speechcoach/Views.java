package com.yuanbao.speechcoach;

// 商用跟读 App 的两个标志性控件：实时输入电平条 + 环形分数盘。
// 用原生 Canvas 自绘，不引第三方图表库。

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

public class WaveView extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] bars = new float[64];
    private int head = 0;
    private boolean live;

    public WaveView(Context c) { super(c); p.setColor(0xFF2E9E6B); p.setStyle(Paint.Style.FILL); }

    public void setLive(boolean b) { live = b; if (!b) { java.util.Arrays.fill(bars, 0); } invalidate(); }
    public void push(double rms) {
        bars[head] = (float) Math.min(1.0, rms * 9);
        head = (head + 1) % bars.length;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        float w = getWidth(), h = getHeight();
        p.setColor(live ? 0x220E1B14 : 0x14000000);
        c.drawRoundRect(new RectF(0, 0, w, h), 16, 16, p);
        float bw = (w - 24) / bars.length;
        for (int i = 0; i < bars.length; i++) {
            float v = bars[(head + i) % bars.length];
            float bh = Math.max(3, v * (h - 20));
            float x = 12 + i * bw, y = (h - bh) / 2;
            p.setColor(v > 0.72 ? 0xFFE5484D : (v > 0.32 ? 0xFF2E9E6B : 0xFF9FD8BE));
            c.drawRoundRect(new RectF(x, y, x + bw * 0.66f, y + bh), bw * 0.33f, bw * 0.33f, p);
        }
    }
}

class ScoreRingView extends View {
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sub = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int score = -1;
    private String color = "#9AA3AE";

    public ScoreRingView(Context c) {
        super(c);
        bg.setStyle(Paint.Style.STROKE); bg.setStrokeWidth(18); bg.setColor(0x1A000000);
        arc.setStyle(Paint.Style.STROKE); arc.setStrokeWidth(18); arc.setStrokeCap(Paint.Cap.ROUND);
        txt.setTextAlign(Paint.Align.CENTER); txt.setFakeBoldText(true);
        sub.setTextAlign(Paint.Align.CENTER);
    }

    public void set(int score, String color) { this.score = score; this.color = color; invalidate(); }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        float w = getWidth(), h = getHeight(), cx = w / 2, cy = h / 2;
        float rad = Math.min(w, h) / 2 - 22;
        RectF box = new RectF(cx - rad, cy - rad, cx + rad, cy + rad);
        c.drawArc(box, -90, 360, false, bg);
        if (score >= 0) {
            arc.setColor(Color.parseColor(color));
            c.drawArc(box, -90, 360f * score / 100f, false, arc);
            txt.setColor(Color.parseColor(color)); txt.setTextSize(rad * 0.82f);
            c.drawText(String.valueOf(score), cx, cy + rad * 0.28f, txt);
            sub.setColor(0xFF8A94A2); sub.setTextSize(rad * 0.24f);
            c.drawText("分", cx, cy + rad * 0.62f, sub);
        } else {
            txt.setColor(0xFFB7BEC8); txt.setTextSize(rad * 0.52f);
            c.drawText("—", cx, cy + rad * 0.18f, txt);
        }
    }
}
