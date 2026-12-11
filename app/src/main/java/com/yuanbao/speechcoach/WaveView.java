package com.yuanbao.speechcoach;

// v3：一条会动的横声纹。不是卡片、不是环、不是四维进度条。
// 竖条高度来自真实 RMS；不画装饰性渐变，不画静态假波形占位以外的内容。

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

public class WaveView extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] bars = new float[48];
    private int head = 0;
    private boolean live;

    public WaveView(Context c) { super(c); p.setStyle(Paint.Style.FILL); }

    public void setLive(boolean b) {
        live = b;
        if (!b) java.util.Arrays.fill(bars, 0f);
        invalidate();
    }

    public void push(double rms) {
        bars[head] = (float) Math.min(1.0, rms * 9);
        head = (head + 1) % bars.length;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        float w = getWidth(), h = getHeight();
        // 霜色胶囊：唯一的圆角容器，无阴影
        p.setColor(Ui.HAZE);
        c.drawRoundRect(new RectF(0, 0, w, h), h / 2, h / 2, p);
        float gap = Ui.dp(getContext(), 3);
        float bw = (w - Ui.dp(getContext(), 40) - gap * (bars.length - 1)) / bars.length;
        float x0 = Ui.dp(getContext(), 20);
        for (int i = 0; i < bars.length; i++) {
            float v = bars[(head + i) % bars.length];
            float bh = Math.max(Ui.dp(getContext(), 3), v * (h - Ui.dp(getContext(), 22)));
            float x = x0 + i * (bw + gap);
            float y = (h - bh) / 2;
            if (!live && v == 0f) p.setColor(Ui.QUIET);   // 静默态也要看得见容器轮廓
            else if (v > 0.72f) p.setColor(Ui.APRICOT);
            else p.setColor(Ui.ACCENT);
            c.drawRoundRect(new RectF(x, y, x + bw, y + bh), bw / 2, bw / 2, p);
        }
    }
}
