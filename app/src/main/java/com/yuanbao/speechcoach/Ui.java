package com.yuanbao.speechcoach;

// v3 设计 Token：来自 design/DESIGN_PLAN_v3.md（按 anthropics/skills frontend-design 的两遍法产出）。
// 宣纸底 + 墨字 + 松色唯一强调；结构件直角、浮层全圆；无阴影、无渐变、无描边网格。
// 每个 View 只在一处设背景，避免样式互相覆盖。

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class Ui {

    public static int PAPER = 0xFFE9EEE8;   // 宣
    public static int INK   = 0xFF121A16;   // 墨
    public static int PINE  = 0xFF2E6A4E;   // 松：唯一强调
    public static int MOSS  = 0xFF77867C;   // 苔
    public static int FROST = 0xFFF4F7F3;   // 霜
    public static int VERM  = 0xFFA23E36;     // 朱：仅录音中
    public static int RULE  = 0xFFD3DCD5;   // 未激活刻度
    public static int WHITE = 0xFFFFFFFF;

    private Ui() { }

    public static void setDark(boolean dark) {
        if (dark) {
            PAPER = 0xFF141A16; INK = 0xFFF0F4EF; PINE = 0xFF7FB79A;
            MOSS = 0xFF9AA89F; FROST = 0xFF1E2621; RULE = 0xFF2D3831;
        } else {
            PAPER = 0xFFE9EEE8; INK = 0xFF121A16; PINE = 0xFF2E6A4E;
            MOSS = 0xFF77867C; FROST = 0xFFF4F7F3; RULE = 0xFFD3DCD5;
        }
    }

    public static int dp(Context c, int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics());
    }

    /** 宋体：那句话和批注用。系统无思源宋体时回退 serif，绝不用 Inter/Geist/Roboto。 */
    public static Typeface serif() {
        Typeface t = Typeface.create("Noto Serif CJK SC", Typeface.BOLD);
        return t != null ? t : Typeface.create("serif", Typeface.BOLD);
    }

    public static LinearLayout vbox(Context c, int bg) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundColor(bg);
        return l;
    }

    public static LinearLayout hbox(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static TextView label(Context c, String s, int sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setIncludeFontPadding(false);
        return t;
    }

    /** 全圆胶囊：只给真正浮起来的东西用。 */
    public static TextView pill(Context c, String s, int fg, int bg, int sp) {
        TextView t = label(c, s, sp, fg, true);
        GradientDrawable g = new GradientDrawable();
        g.setColor(bg);
        g.setCornerRadius(dp(c, 999));
        t.setBackground(g);
        int ph = dp(c, 8), pw = dp(c, 16);
        t.setPadding(pw, ph, pw, ph);
        return t;
    }

    /** 主按钮：直角，不加圆角；底部一条墨线由调用方单独画。 */
    public static Button rectButton(Context c, String s, int bg, int fg, int sp) {
        Button b = new Button(c);
        b.setText(s);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        b.setTextColor(fg);
        b.setAllCaps(false);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setIncludeFontPadding(false);
        GradientDrawable g = new GradientDrawable();
        g.setColor(bg);
        g.setCornerRadius(0);
        b.setBackground(g);
        b.setMinHeight(dp(c, 48));
        b.setMinimumHeight(dp(c, 48));
        return b;
    }

    /** 工具键：纯文字，48dp 触控，无边框。 */
    public static TextView tool(Context c, String s) {
        TextView t = label(c, s, 15, MOSS, false);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(c, 48));
        t.setPadding(dp(c, 6), dp(c, 8), dp(c, 6), dp(c, 8));
        return t;
    }
}
