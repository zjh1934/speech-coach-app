package com.yuanbao.speechcoach;

// v4「亮话 · Clear Reply」设计 Token：见 design/DESIGN_PLAN_v4.md。
// 冷亮晴白底 + 靛字 + 晴蓝辅助线 + 杏色状态；主按钮是靛底杏字，不是学习 App 的蓝底白字。
// 关键：整套色值可被公开仓 app_config.json 远程覆盖，APK 不用重装就能换肤。
// 顺序固定：setDark() 先铺基础 → applyRemotePalette() 再覆盖（避免被主题冲掉）。

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;

public final class Ui {

    // 六个命名色值
    // v5（独立评审后）：旧杏金对暖白仅 1.9:1，退役；
    // 次字 #7C919C 仅 3.1:1，换 #56646F（约 5.4:1）；冷白改暖白，六个 key 名保留以兼容远程配色。
    public static int PAPER  = 0xFFFAFAF7;  // 暖白
    public static int INK    = 0xFF1A2530;  // 近黑主字
    public static int ACCENT = 0xFF1F5E8C;  // 深青蓝 · 动作色（≥4.5:1）
    public static int HAZE   = 0xFFDCE3E7;  // 浅灰容器（结构线 ≥3:1）
    public static int APRICOT= 0xFFC2410C;  // 警示 / 差一点 / 录音中强调
    public static int QUIET  = 0xFF56646F;  // 次字（约 5.4:1）
    public static final int WHITE = 0xFFFFFFFF;

    private static final Map<String, Integer> REMOTE = new LinkedHashMap<>();
    private static boolean darkMode = false;

    private Ui() { }

    private static void base(boolean dark) {
        if (dark) {
            put("paper", 0xFF16222B); put("ink", 0xFFF1F6F8);
            put("accent", 0xFF7FB6D6); put("haze", 0xFF243440);
            put("apricot", 0xFFF0BA63); put("quiet", 0xFF9DB0BA);
        } else {
            put("paper", 0xFFFAFAF7); put("ink", 0xFF1A2530);
            put("accent", 0xFF1F5E8C); put("haze", 0xFFDCE3E7);
            put("apricot", 0xFFC2410C); put("quiet", 0xFF56646F);
        }
    }

    private static void put(String k, int v) {
        switch (k) {
            case "paper": PAPER = v; break;
            case "ink": INK = v; break;
            case "accent": ACCENT = v; break;
            case "haze": HAZE = v; break;
            case "apricot": APRICOT = v; break;
            case "quiet": QUIET = v; break;
        }
    }

    public static void setDark(boolean dark) {
        darkMode = dark;
        base(dark);
        reapply();
    }

    /** 远程覆盖：只认六个白名单 key，格式 #RRGGBB 或 #AARRGGBB。 */
    public static int applyRemotePalette(JSONObject palette) {
        int n = 0;
        REMOTE.clear();
        if (palette == null) { reapply(); return 0; }
        String[] keys = {"paper", "ink", "accent", "haze", "apricot", "quiet"};
        for (String k : keys) {
            String s = palette.optString(k, "");
            if (!s.startsWith("#")) continue;
            try {
                String hex = s.substring(1);
                int v = (int) Long.parseLong(hex, 16);
                if (hex.length() == 6) v |= 0xFF000000;
                REMOTE.put(k, v); n++;
            } catch (Exception ignored) { }
        }
        reapply();
        return n;
    }

    private static void reapply() {
        for (Map.Entry<String, Integer> e : REMOTE.entrySet()) put(e.getKey(), e.getValue());
    }

    public static Map<String, String> currentPalette() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("paper", hex(PAPER)); m.put("ink", hex(INK));
        m.put("accent", hex(ACCENT)); m.put("haze", hex(HAZE));
        m.put("apricot", hex(APRICOT)); m.put("quiet", hex(QUIET));
        m.put("dark", String.valueOf(darkMode));
        return m;
    }

    private static String hex(int c) { return String.format("#%08X", c); }

    public static int dp(Context c, int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics());
    }

    /** 宋体：那句话和批注用。系统无思源宋体时回退 serif，绝不用 Inter/Geist/Roboto。 */
    public static Typeface serif() {
        // B13 防御：个别 ROM 对不存在的 family 会返回 metrics 异常的 Typeface，
        // 直接回退到系统衬线族，宁可字体普通也绝不让 TextView 高度塌成 0。
        try {
            Typeface t = Typeface.create("Noto Serif CJK SC", Typeface.BOLD);
            if (t != null) return t;
        } catch (Throwable ignored) { }
        try {
            Typeface f = Typeface.create(Typeface.SERIF, Typeface.BOLD);
            if (f != null) return f;
        } catch (Throwable ignored) { }
        return Typeface.DEFAULT_BOLD;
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

    /** 主按钮：直角，不加圆角；v4 靛底杏字（录音中反相为杏底靛字）。 */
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
        TextView t = label(c, s, 15, QUIET, false);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(c, 48));
        t.setPadding(dp(c, 6), dp(c, 8), dp(c, 6), dp(c, 8));
        return t;
    }
}
