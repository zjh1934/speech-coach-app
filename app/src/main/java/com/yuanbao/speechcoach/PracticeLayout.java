package com.yuanbao.speechcoach;

// v5（独立评审后）：练习页四段固定，手动 measure + 绝对坐标 layout。
// 不依赖任何容器默认测量 / weight / Gravity —— 前四版在这台国产 ROM 上都被测成 0 高度。
//
// 子 View 顺序固定：0=topWrap 顶栏 / 1=head 句子区 / 2=mid 进度与状态 / 3=dock 底部操作。
// 关键：head 强制 minHeight = 屏高 32%，句子焊死在屏幕顶部，任何状态都不许消失。
// 每个子 View 高度用 UNSPECIFIED 测自然高度，再取 max(自然高, 32%H)，最后用绝对坐标 layout。

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

public class PracticeLayout extends ViewGroup {

    private final int side, right, topGap, headTop, dockBottom;
    private final float headMinRatio = 0.32f;

    public PracticeLayout(Context c) {
        super(c);
        side = Ui.dp(c, 20);
        right = Ui.dp(c, 20);
        topGap = Ui.dp(c, 16);
        headTop = Ui.dp(c, 64);
        dockBottom = Ui.dp(c, 8);
        setBackgroundColor(Ui.PAPER);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int W = MeasureSpec.getSize(widthSpec);
        int H = MeasureSpec.getSize(heightSpec);
        int innerW = Math.max(1, W - side - right);
        int exactW = MeasureSpec.makeMeasureSpec(innerW, MeasureSpec.EXACTLY);
        // 高度 UNSPECIFIED：让 LinearLayout 老实累加每个 TextView 的自然高度
        int naturalH = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        int headMin = (int) (H * headMinRatio);

        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            if (i == 1) {
                v.measure(exactW, naturalH);
                int h = Math.max(v.getMeasuredHeight(), headMin);
                h = Math.min(h, (int) (H * 0.55f));   // 上限：绝不盖住 dock
                v.measure(exactW, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
            } else {
                v.measure(exactW, naturalH);
            }
        }
        setMeasuredDimension(resolveSize(W, widthSpec), resolveSize(H, heightSpec));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int W = r - l, H = b - t;
        if (getChildCount() < 4) return;

        View top = getChildAt(0);
        top.layout(side, topGap, W - right, topGap + top.getMeasuredHeight());

        View head = getChildAt(1);
        head.layout(side, headTop, W - right, headTop + head.getMeasuredHeight());
        int headBottom = headTop + head.getMeasuredHeight();

        View dock = getChildAt(3);
        int dh = dock.getMeasuredHeight();
        int dockTop = H - dockBottom - dh;
        dock.layout(side, dockTop, W - right, H - dockBottom);

        // mid 放在 head 与 dock 之间的正中；空间不足时紧贴 head 下方
        View mid = getChildAt(2);
        int mh = mid.getMeasuredHeight();
        int my = headBottom + Math.max(0, (dockTop - headBottom - mh) / 2);
        if (my + mh > dockTop) my = Math.max(headBottom, dockTop - mh);
        mid.layout(side, my, W - right, my + mh);
    }

    /** DUMP_LAYOUT 回传：四块的实测尺寸与坐标，一眼看出谁被挤成 0。 */
    public String measuredSummary() {
        StringBuilder s = new StringBuilder();
        String[] n = {"top", "head", "mid", "dock"};
        for (int i = 0; i < getChildCount() && i < 4; i++) {
            View v = getChildAt(i);
            s.append(n[i]).append('=')
             .append(v.getMeasuredWidth()).append('x').append(v.getMeasuredHeight())
             .append(" @").append(v.getLeft()).append(',').append(v.getTop()).append("  ");
        }
        return s.toString();
    }
}
