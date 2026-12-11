package com.yuanbao.speechcoach;

// 开口练习 · 跟读 v3「台词纸」
// 视觉按 design/DESIGN_PLAN_v3.md（anthropics/skills frontend-design 两遍法）：
// 一张宣纸、一条竖刻度、一句宋体中文好话、结果原位批注；没有卡片、没有环形分数盘、没有渐变。
// 交互：点一下开始说，说完再点一下。不按住。
// 音频只在内存里算分；传到 GitHub 的只有学习记录与运行日志。

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity implements TextToSpeech.OnInitListener {

    private static final String CARDS_URL =
        "https://raw.githubusercontent.com/zjh1934/speech-coach-app/main/drill_cards.json";
    private static final String PREFS = "drill_prefs";
    private static final String KEY_TOKEN = "gh_token", KEY_IDX = "card_idx";
    private static final String KEY_PASSED = "passed_ids", KEY_STREAK = "streak";
    private static final String KEY_LINE = "pass_line", KEY_SENS = "sensitivity";
    private static final String KEY_DARK = "dark", KEY_BIG = "big";
    private static final String KEY_FAV = "fav_ids", KEY_CUSTOM = "custom_cards";
    private static final String KEY_SCORE_SUM = "score_sum", KEY_SCORE_N = "score_n";
    private static final String KEY_FAILS = "fail_map";
    private static final int REQ_MIC = 1;

    private static final int ST_IDLE = 0, ST_REC = 1, ST_SCORING = 2, ST_RESULT = 3;
    private static final int PAGE_PRACTICE = 0, PAGE_LIBRARY = 1, PAGE_ME = 2;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<JSONObject> cards = new ArrayList<>();
    private final Set<String> passed = new LinkedHashSet<>();
    private final Set<String> fav = new LinkedHashSet<>();
    private final Map<String, Integer> fails = new HashMap<>();
    private SharedPreferences prefs;
    private DrillLog log;
    private AudioCapture capture;
    private TextToSpeech tts;
    private boolean ttsReady;

    private int idx = 0, streak = 0, attemptNo = 0, passLine = 70;
    private int sensitivity = 1, scoreSum = 0, scoreN = 0;
    private boolean dark = false, big = false;
    private int page = PAGE_PRACTICE, st = ST_IDLE;
    private String filterKind = "全部";
    private ScoreEngine.Result lastResult;
    private JSONObject lastCard;

    // 三页容器
    private FrameLayout content;
    private LinearLayout practiceView, libraryView, meView;
    private final TextView[] tabs = new TextView[3];

    // 练习页
    private TextView streakChip, kindChip, verdictChip, sentence, whyText, sourceText;
    private TextView waveHint, practiceStatus, toolFav;
    private View ruler;
    private WaveView wave;
    private Button recBtn, retryBtn, nextBtn;
    private LinearLayout resultRow;

    // 语料页
    private LinearLayout libChips, libList;
    private TextView libCount;

    // 我的页
    private TextView meStats, meBest, meDays, uploadBtn, meStatus, meLog;
    private final TextView[] settingRows = new TextView[7];

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (st != ST_REC) return;
            long s = (System.currentTimeMillis() - recStart) / 1000;
            waveHint.setText(String.format(Locale.CHINA, "00:%02d  正在听", s % 60));
            ui.postDelayed(this, 500);
        }
    };
    private long recStart;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        log = new DrillLog(this);
        restore();
        Ui.setDark(dark);
        buildUi();
        log.event("APP_START", "v3");
        tts = new TextToSpeech(this, this);
        if (getToken().isEmpty()) askToken(); else refreshStatus();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        loadCards(true);
        loadCards(false);
        renderCard();
        renderLibrary();
        renderMe();
    }

    // ── 骨架：一屏内容 + 极薄中文 tab ────────────────────────────
    private void buildUi() {
        LinearLayout root = Ui.vbox(this, Ui.PAPER);
        content = new FrameLayout(this);
        practiceView = buildPractice();
        libraryView = buildLibrary();
        meView = buildMe();
        content.addView(practiceView, new FrameLayout.LayoutParams(-1, -1));
        content.addView(libraryView, new FrameLayout.LayoutParams(-1, -1));
        content.addView(meView, new FrameLayout.LayoutParams(-1, -1));
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout tabBar = Ui.hbox(this);
        tabBar.setBackgroundColor(Ui.FROST);
        tabBar.setPadding(dp(12), dp(4), dp(12), dp(4));
        String[] names = {"练习", "语料", "我的"};
        for (int i = 0; i < 3; i++) {
            final int p = i;
            TextView t = Ui.label(this, names[i], 17, Ui.MOSS, false);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(dp(48));
            t.setOnClickListener(v -> switchPage(p));
            tabBar.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            tabs[i] = t;
        }
        root.addView(tabBar, new LinearLayout.LayoutParams(-1, dp(56)));
        setContentView(root);
        switchPage(PAGE_PRACTICE);
    }

    private void switchPage(int p) {
        page = p;
        practiceView.setVisibility(p == PAGE_PRACTICE ? View.VISIBLE : View.GONE);
        libraryView.setVisibility(p == PAGE_LIBRARY ? View.VISIBLE : View.GONE);
        meView.setVisibility(p == PAGE_ME ? View.VISIBLE : View.GONE);
        for (int i = 0; i < 3; i++) {
            tabs[i].setTextColor(i == p ? Ui.PINE : Ui.MOSS);
            tabs[i].setTypeface(i == p ? android.graphics.Typeface.DEFAULT_BOLD
                    : android.graphics.Typeface.DEFAULT);
        }
        if (p == PAGE_LIBRARY) renderLibrary();
        if (p == PAGE_ME) { renderMe(); refreshStatus(); }
    }

    // ── 练习页：台词纸，不滚动 ──────────────────────────────────
    private LinearLayout buildPractice() {
        LinearLayout out = Ui.vbox(this, Ui.PAPER);
        out.setPadding(dp(20), dp(18), dp(20), dp(8));

        LinearLayout top = Ui.hbox(this);
        top.addView(Ui.label(this, "今日练习", 18, Ui.MOSS, false),
                new LinearLayout.LayoutParams(0, -2, 1f));
        streakChip = Ui.pill(this, "连过 0 天", Ui.PINE, Ui.FROST, 16);
        top.addView(streakChip);
        out.addView(top, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout body = Ui.hbox(this);
        body.setPadding(0, dp(18), 0, 0);
        ruler = new View(this);
        ruler.setBackgroundColor(Ui.RULE);
        body.addView(ruler, new LinearLayout.LayoutParams(dp(5), -1));

        LinearLayout inner = Ui.vbox(this, Ui.PAPER);
        inner.setPadding(dp(22), dp(4), 0, 0);
        body.addView(inner, new LinearLayout.LayoutParams(0, -1, 1f));
        out.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout chipRow = Ui.hbox(this);
        kindChip = Ui.pill(this, "语料", Ui.PINE, Ui.FROST, 15);
        chipRow.addView(kindChip);
        chipRow.addView(new View(this), new LinearLayout.LayoutParams(0, -2, 1f));
        verdictChip = Ui.pill(this, "这句过了", Ui.PINE, Ui.FROST, 15);
        verdictChip.setVisibility(View.GONE);
        chipRow.addView(verdictChip);
        inner.addView(chipRow, new LinearLayout.LayoutParams(-1, -2));

        sentence = Ui.label(this, "正在装载语料", 30, Ui.INK, true);
        sentence.setTypeface(Ui.serif());
        sentence.setLineSpacing(dp(7), 1f);
        sentence.setMaxLines(3);
        sentence.setEllipsize(TextUtils.TruncateAt.END);
        sentence.setPadding(0, dp(16), 0, dp(6));
        inner.addView(sentence);

        whyText = Ui.label(this, "", 16, Ui.MOSS, false);
        inner.addView(whyText);
        sourceText = Ui.label(this, "", 14, Ui.MOSS, false);
        sourceText.setPadding(0, dp(4), 0, 0);
        inner.addView(sourceText);

        inner.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1f));

        wave = new WaveView(this);
        inner.addView(wave, new LinearLayout.LayoutParams(-1, dp(72)));
        waveHint = Ui.label(this, "点一下开始，说完再点一下结束", 15, Ui.MOSS, false);
        waveHint.setPadding(0, dp(8), 0, dp(12));
        inner.addView(waveHint);

        FrameLayout main = new FrameLayout(this);
        recBtn = Ui.rectButton(this, "开 始 读", Ui.PINE, Ui.WHITE, 25);
        recBtn.setOnClickListener(v -> onRecordTap());
        main.addView(recBtn, new FrameLayout.LayoutParams(-1, dp(88), Gravity.TOP));

        resultRow = Ui.hbox(this);
        resultRow.setVisibility(View.GONE);
        retryBtn = Ui.rectButton(this, "再读一遍", Ui.PINE, Ui.WHITE, 21);
        nextBtn = Ui.rectButton(this, "下 一 句", Ui.PINE, Ui.WHITE, 21);
        retryBtn.setOnClickListener(v -> { renderCard(); log.event("RETRY"); });
        nextBtn.setOnClickListener(v -> nextCard());
        resultRow.addView(retryBtn, new LinearLayout.LayoutParams(0, dp(88), 1f));
        resultRow.addView(nextBtn, new LinearLayout.LayoutParams(0, dp(88), 1f));
        main.addView(resultRow, new FrameLayout.LayoutParams(-1, dp(88), Gravity.TOP));

        View inkLine = new View(this);
        inkLine.setBackgroundColor(Ui.INK);
        main.addView(inkLine, new FrameLayout.LayoutParams(-1, dp(4), Gravity.BOTTOM));
        inner.addView(main, new LinearLayout.LayoutParams(-1, dp(92)));

        practiceStatus = Ui.label(this, "照着上面这句，读出来", 17, Ui.INK, false);
        practiceStatus.setPadding(0, dp(10), 0, dp(6));
        inner.addView(practiceStatus);

        LinearLayout tools = Ui.hbox(this);
        String[] names = {"示范", "跳过", "收藏", "详情"};
        View.OnClickListener[] acts = {
            v -> speak(), v -> { nextCard(); log.event("SKIP"); },
            v -> toggleFav(), v -> showDetail()
        };
        for (int i = 0; i < 4; i++) {
            TextView t = Ui.tool(this, names[i]);
            t.setOnClickListener(acts[i]);
            if (i == 2) toolFav = t;
            tools.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        inner.addView(tools, new LinearLayout.LayoutParams(-1, -2));
        return out;
    }

    // ── 语料页：胶囊筛选、列表、贴新句（这页允许滚动）────────────
    private LinearLayout buildLibrary() {
        ScrollView sv = new ScrollView(this);
        LinearLayout out = Ui.vbox(this, Ui.PAPER);
        out.setPadding(dp(20), dp(22), dp(20), dp(24));
        out.addView(Ui.label(this, "语料库", 24, Ui.INK, true));
        libCount = Ui.label(this, "", 15, Ui.MOSS, false);
        libCount.setPadding(0, dp(6), 0, dp(14));
        out.addView(libCount);

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        libChips = Ui.hbox(this);
        hs.addView(libChips, new FrameLayout.LayoutParams(-2, -2));
        out.addView(hs, new LinearLayout.LayoutParams(-1, -2));

        libList = Ui.vbox(this, Ui.PAPER);
        libList.setPadding(0, dp(14), 0, dp(18));
        out.addView(libList);

        Button add = Ui.rectButton(this, "贴一句我自己收的好话", Ui.PINE, Ui.WHITE, 17);
        add.setOnClickListener(v -> askAddCard());
        out.addView(add, new LinearLayout.LayoutParams(-1, dp(56)));
        out.addView(Ui.label(this, "句子只存本机，重启还在；音频仍然不出手机", 14, Ui.MOSS, false));
        sv.addView(out);
        LinearLayout wrap = Ui.vbox(this, Ui.PAPER);
        wrap.addView(sv, new LinearLayout.LayoutParams(-1, -1));
        return wrap;
    }

    // ── 我的页：进度、日志、设置 ────────────────────────────────
    private LinearLayout buildMe() {
        ScrollView sv = new ScrollView(this);
        LinearLayout out = Ui.vbox(this, Ui.PAPER);
        out.setPadding(dp(20), dp(22), dp(20), dp(24));
        out.addView(Ui.label(this, "我的", 24, Ui.INK, true));

        meStats = Ui.label(this, "", 19, Ui.INK, true);
        meStats.setPadding(0, dp(18), 0, dp(10));
        out.addView(meStats);

        meDays = Ui.label(this, "", 15, Ui.MOSS, false);
        out.addView(meDays);
        meBest = Ui.label(this, "", 15, Ui.MOSS, false);
        meBest.setPadding(0, dp(8), 0, dp(18));
        out.addView(meBest);

        uploadBtn = Ui.rectButton(this, "上传运行日志", Ui.PINE, Ui.WHITE, 17);
        uploadBtn.setOnClickListener(v -> doUpload());
        out.addView(uploadBtn, new LinearLayout.LayoutParams(-1, dp(56)));
        meStatus = Ui.label(this, "只传文字和数字，没有声音", 14, Ui.MOSS, false);
        meStatus.setPadding(0, dp(8), 0, dp(20));
        out.addView(meStatus);

        String[] names = {"GitHub 令牌", "通过分数线", "打分灵敏度", "深色",
                          "大字号", "清除本机记录", "关于这个软件"};
        View.OnClickListener[] acts = {
            v -> askToken(), v -> askLine(), v -> askSensitivity(),
            v -> toggleDark(), v -> toggleBig(), v -> clearRecords(), v -> showAbout()
        };
        for (int i = 0; i < names.length; i++) {
            TextView row = Ui.label(this, names[i] + "     " + settingValue(i), 16, Ui.INK, false);
            row.setMinHeight(dp(52));
            row.setPadding(0, dp(10), 0, dp(10));
            row.setOnClickListener(acts[i]);
            settingRows[i] = row;
            out.addView(row);
            View line = new View(this);
            line.setBackgroundColor(Ui.RULE);
            out.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
        }

        meLog = Ui.label(this, "", 13, Ui.MOSS, false);
        meLog.setPadding(0, dp(20), 0, 0);
        out.addView(meLog);
        sv.addView(out);
        LinearLayout wrap = Ui.vbox(this, Ui.PAPER);
        wrap.addView(sv, new LinearLayout.LayoutParams(-1, -1));
        return wrap;
    }

    private String settingValue(int i) {
        switch (i) {
            case 0: return getToken().isEmpty() ? "未填" : "已存本机";
            case 1: return passLine + " 分";
            case 2: return new String[]{"宽松", "标准", "严格"}[sensitivity];
            case 3: return dark ? "开" : "关";
            case 4: return big ? "开" : "关";
            default: return "";
        }
    }

    // ── 语料 ────────────────────────────────────────────────────
    private void loadCards(boolean fromAssets) {
        if (fromAssets) {
            try (InputStream in = getAssets().open("drill_cards.json")) {
                parseCards(readAll(in));
            } catch (Exception e) { log.error("assets_cards", e); }
            return;
        }
        new Thread(() -> {
            String body = null;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(CARDS_URL).openConnection();
                c.setConnectTimeout(12000); c.setReadTimeout(15000); c.setRequestMethod("GET");
                if (c.getResponseCode() == 200) body = readAll(c.getInputStream());
                c.disconnect();
            } catch (Exception e) { log.error("cards_fetch", e); }
            final String b = body;
            ui.post(() -> {
                if (b == null) {
                    appendLog("离线，用内置卡组，功能不受影响");
                    meStatus.setText("离线：内置语料可用，联网后自动更新");
                    return;
                }
                try {
                    parseCards(b);
                    appendLog("语料已更新到最新，共 " + cards.size() + " 句");
                    renderCard(); renderLibrary(); renderMe();
                } catch (Exception e) { log.error("cards_parse", e); }
            });
        }).start();
    }

    private void parseCards(String body) throws Exception {
        JSONObject root = new JSONObject(body);
        if (!prefs.contains(KEY_LINE)) passLine = root.optInt("passScore", 70);
        JSONArray arr = root.getJSONArray("cards");
        List<JSONObject> tmp = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) tmp.add(arr.getJSONObject(i));
        if (tmp.isEmpty()) throw new Exception("empty cards");
        cards.clear(); cards.addAll(tmp);
        mergeCustom();
        if (idx >= cards.size()) idx = 0;
        updateHead();
    }

    private void mergeCustom() {
        String s = prefs.getString(KEY_CUSTOM, "[]");
        try {
            JSONArray a = new JSONArray(s);
            Set<String> ids = new LinkedHashSet<>();
            for (JSONObject c : cards) ids.add(c.optString("id"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject c = a.getJSONObject(i);
                if (!ids.contains(c.optString("id"))) { cards.add(c); ids.add(c.optString("id")); }
            }
        } catch (Exception e) { log.error("custom_merge", e); }
    }

    private void askAddCard() {
        LinearLayout box = Ui.vbox(this, Ui.PAPER);
        box.setPadding(dp(20), dp(12), dp(20), dp(4));
        final EditText sentenceIn = new EditText(this);
        sentenceIn.setHint("把那句好话贴进来");
        sentenceIn.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        sentenceIn.setMinLines(2);
        box.addView(sentenceIn);
        final EditText kindIn = new EditText(this);
        kindIn.setHint("分类，例如 幽默 接梗");
        kindIn.setText("我自己收的");
        box.addView(kindIn);
        new AlertDialog.Builder(this)
            .setTitle("收一句好话")
            .setMessage("只存本机，不上传；下次打开还在。")
            .setView(box)
            .setPositiveButton("收下", (d, w) -> {
                String text = sentenceIn.getText().toString().trim();
                if (text.length() < 4) { toast("太短了，至少四个字"); return; }
                String kind = kindIn.getText().toString().trim().isEmpty()
                        ? "我自己收的" : kindIn.getText().toString().trim();
                addCustomCard(text, kind);
            })
            .setNegativeButton("取消", null).show();
    }

    private void addCustomCard(String text, String kind) {
        try {
            JSONObject c = new JSONObject()
                .put("id", "C-" + String.format(Locale.US, "%08x", text.hashCode()))
                .put("text", text).put("kind", kind)
                .put("why", "我自己丢进来的句子").put("source", "我遇到后收进来的")
                .put("license", "个人学习使用")
                .put("chars", text.length())
                .put("targetMs", Math.max(1600, text.length() * 140));
            JSONArray a = new JSONArray(prefs.getString(KEY_CUSTOM, "[]"));
            a.put(c);
            prefs.edit().putString(KEY_CUSTOM, a.toString()).apply();
            mergeCustom();
            renderLibrary(); renderMe(); updateHead();
            appendLog("收了一句新语料，共 " + cards.size() + " 句");
            toast("收下了，去语料库能找到");
        } catch (Exception e) { log.error("custom_add", e); toast("没存上，日志里留了栈"); }
    }

    private void renderLibrary() {
        if (libChips == null) return;
        libChips.removeAllViews();
        Set<String> kinds = new LinkedHashSet<>();
        kinds.add("全部");
        for (JSONObject c : cards) kinds.add(c.optString("kind", "语料").replace('·', ' '));
        for (String k : kinds) {
            TextView chip = Ui.pill(this, k, k.equals(filterKind) ? Ui.WHITE : Ui.PINE,
                    k.equals(filterKind) ? Ui.PINE : Ui.FROST, 15);
            chip.setPadding(dp(16), dp(9), dp(16), dp(9));
            final String fk = k;
            chip.setOnClickListener(v -> { filterKind = fk; renderLibrary(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(0, 0, dp(8), 0);
            libChips.addView(chip, lp);
        }
        libList.removeAllViews();
        int shown = 0;
        for (int i = 0; i < cards.size(); i++) {
            JSONObject c = cards.get(i);
            String k = c.optString("kind", "语料").replace('·', ' ');
            if (!filterKind.equals("全部") && !filterKind.equals(k)) continue;
            final int pos = i;
            LinearLayout row = Ui.vbox(this, Ui.FROST);
            row.setPadding(dp(16), dp(14), dp(16), dp(14));
            TextView s = Ui.label(this, "「" + c.optString("text") + "」", 18, Ui.INK, true);
            s.setTypeface(Ui.serif());
            row.addView(s);
            String mark = fav.contains(c.optString("id")) ? "已收藏    " : "";
            row.addView(Ui.label(this, mark + k + "    " + c.optString("source", ""), 13, Ui.MOSS, false));
            row.setOnClickListener(v -> {
                idx = pos; save(); switchPage(PAGE_PRACTICE); renderCard();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(0, 0, 0, dp(10));
            libList.addView(row, lp);
            shown++;
        }
        libCount.setText("共 " + cards.size() + " 句，当前显示 " + shown + " 句");
        if (shown == 0) {
            libList.addView(Ui.label(this, "这一类还没有句子，点下面贴一句进来", 15, Ui.MOSS, false));
        }
    }

    // ── 我的页数据 ──────────────────────────────────────────────
    private void renderMe() {
        if (meStats == null) return;
        String[] names = {"GitHub 令牌", "通过分数线", "打分灵敏度", "深色",
                          "大字号", "清除本机记录", "关于这个软件"};
        for (int i = 0; i < settingRows.length; i++) {
            if (settingRows[i] != null)
                settingRows[i].setText(names[i] + "     " + settingValue(i));
        }
        int avg = scoreN == 0 ? 0 : Math.round((float) scoreSum / scoreN);
        meStats.setText("已过 " + passed.size() + " / " + Math.max(cards.size(), 1)
                + " 句     平均 " + avg + " 分     连过 " + streak + " 天");
        StringBuilder days = new StringBuilder("最近七天  ");
        for (int i = 0; i < 7; i++) days.append(i < Math.min(streak, 7) ? "■ " : "□ ");
        meDays.setText(days.toString());
        String worstId = ""; int worstN = 0;
        for (Map.Entry<String, Integer> e : fails.entrySet())
            if (e.getValue() > worstN) { worstN = e.getValue(); worstId = e.getKey(); }
        if (worstN == 0) meBest.setText("还没有卡住的句子");
        else {
            String txt = "";
            for (JSONObject c : cards) if (c.optString("id").equals(worstId)) txt = c.optString("text");
            meBest.setText("最常卡住  「" + txt + "」  没过 " + worstN + " 次");
        }
    }

    // ── 练习：渲染一句 ──────────────────────────────────────────
    private void renderCard() {
        if (cards.isEmpty()) return;
        JSONObject c = cards.get(Math.min(idx, cards.size() - 1));
        String text = c.optString("text", "");
        kindChip.setText(c.optString("kind", "语料").replace('·', ' '));
        int chars = text.length();
        int sp = chars <= 20 ? 32 : (chars <= 38 ? 28 : 25);
        if (big) sp += 3;
        sentence.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        sentence.setText("「" + text + "」");
        whyText.setText("这句好在哪  " + c.optString("why", ""));
        sourceText.setText("出处  " + c.optString("source", ""));
        verdictChip.setVisibility(View.GONE);
        ruler.setBackgroundColor(Ui.RULE);
        wave.setLive(false);
        waveHint.setText("点一下开始，说完再点一下结束");
        practiceStatus.setText("照着上面这句，读出来");
        resultRow.setVisibility(View.GONE);
        recBtn.setVisibility(View.VISIBLE);
        setMain("开 始 读", Ui.PINE, true);
        toolFav.setText(fav.contains(c.optString("id")) ? "已收藏" : "收藏");
        st = ST_IDLE;
        updateHead();
    }

    private void updateHead() {
        if (streakChip != null) streakChip.setText("连过 " + streak + " 天");
        renderMe();
    }

    // ── 点击说：点一下开始，说完再点一下 ────────────────────────
    private void onRecordTap() {
        if (st == ST_REC) { stopAndScore(); return; }
        if (st == ST_SCORING || st == ST_RESULT) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            practiceStatus.setText("没给麦克风权限，去设置里开一下");
            return;
        }
        if (cards.isEmpty()) { practiceStatus.setText("语料还没装好，等一下"); return; }
        JSONObject c = cards.get(Math.min(idx, cards.size() - 1));
        int maxSec = Math.min(20, Math.max(4, c.optInt("targetMs") / 1000 + 5));
        capture = new AudioCapture();
        capture.setLevelListener((rms, ms) -> ui.post(() -> wave.push(rms)));
        if (!capture.start(maxSec)) {
            practiceStatus.setText("麦克风没起来，再点一次试试");
            log.event("ERROR", "AudioRecord init"); return;
        }
        st = ST_REC; recStart = System.currentTimeMillis(); attemptNo++;
        wave.setLive(true);
        ruler.setBackgroundColor(Ui.VERM);
        setMain("读 完 了", Ui.VERM, true);
        waveHint.setText("00:00  正在听");
        practiceStatus.setText("说完再点一下，不用一直按着");
        verdictChip.setVisibility(View.GONE);
        ui.post(ticker);
        log.event("REC_START", "card=" + c.optString("id") + " attempt=" + attemptNo);
    }

    private void stopAndScore() {
        st = ST_SCORING;
        ui.removeCallbacks(ticker);
        final short[] pcm = capture.pcm();
        final int samples = capture.samples();
        final int elapsed = capture.elapsedMs();
        capture.stop(); capture = null;
        wave.setLive(false);
        ruler.setBackgroundColor(Ui.RULE);
        setMain("正在算分", Ui.MOSS, false);
        waveHint.setText(String.format(Locale.CHINA, "00:%02d  我的这一遍", (elapsed / 1000) % 60));
        practiceStatus.setText("正在算分，稍等一下");
        log.event("REC_STOP", "samples=" + samples + " ms=" + elapsed);
        final JSONObject card = cards.get(Math.min(idx, cards.size() - 1));
        final int line = effectiveLine();
        final long t0 = System.currentTimeMillis();
        new Thread(() -> {
            ScoreEngine.Result r;
            try { r = ScoreEngine.score(pcm, samples, card.optInt("targetMs"), line); }
            catch (Throwable e) {
                log.error("score", e);
                ui.post(() -> { practiceStatus.setText("算分出错，日志里留了栈"); renderCard(); });
                return;
            }
            log.event("SCORE_DONE", "ms=" + (System.currentTimeMillis() - t0) + " score=" + r.score);
            log.attempt(card, r, attemptNo, elapsed);
            ui.post(() -> showResult(card, r));
        }).start();
    }

    private void showResult(JSONObject card, ScoreEngine.Result r) {
        lastResult = r; lastCard = card;
        st = ST_RESULT;
        String verdict = r.pass ? "这句过了  " + r.score : "差一点  " + r.score;
        verdictChip.setText(verdict);
        verdictChip.setVisibility(View.VISIBLE);
        ((GradientDrawable) verdictChip.getBackground()).setColor(Ui.FROST);
        verdictChip.setTextColor(r.pass ? Ui.PINE : Ui.VERM);
        ruler.setBackgroundColor(r.pass ? Ui.PINE : Ui.RULE);
        practiceStatus.setText(r.tip);
        recBtn.setVisibility(View.GONE);
        resultRow.setVisibility(View.VISIBLE);
        retryBtn.setText("再读一遍");
        nextBtn.setText("下 一 句");
        // 不过就卡住，不给下一句
        nextBtn.setVisibility(r.pass ? View.VISIBLE : View.GONE);
        recBtn.performHapticFeedback(HapticFeedbackConstants.CONFIRM);

        scoreSum += r.score; scoreN++;
        String id = card.optString("id");
        if (r.pass) {
            passed.add(id); streak++;
            log.event("PASS", "card=" + id + " streak=" + streak);
            appendLog("这句过了  " + r.score + " 分");
        } else {
            streak = 0;
            fails.put(id, fails.containsKey(id) ? fails.get(id) + 1 : 1);
            log.event("FAIL", "card=" + id + " score=" + r.score);
            appendLog("差一点  " + r.score + " 分  " + r.tip);
        }
        save(); updateHead();
    }

    private void nextCard() {
        if (cards.isEmpty()) return;
        idx = (idx + 1) % cards.size();
        attemptNo = 0; save(); renderCard();
        log.event("CARD_NEXT", "idx=" + idx);
    }

    private void toggleFav() {
        if (cards.isEmpty()) return;
        String id = cards.get(Math.min(idx, cards.size() - 1)).optString("id");
        if (fav.contains(id)) { fav.remove(id); toolFav.setText("收藏"); }
        else { fav.add(id); toolFav.setText("已收藏"); }
        save(); renderLibrary();
    }

    private void showDetail() {
        if (lastResult == null) { toast("先读完一句，这里才有东西"); return; }
        ScoreEngine.Result r = lastResult;
        String s = "完整度 " + r.completeness + "   流畅度 " + r.fluency
                + "\n清晰度 " + r.clarity + "   韵律 " + r.prosody
                + "\n\n通过线 " + effectiveLine() + " 分\n"
                + "判定 " + (r.pass ? "过了" : "没过") + "\n\n"
                + r.raw.toString().replace(",", "\n").replace("{", "").replace("}", "");
        new AlertDialog.Builder(this).setTitle("这一遍的详情")
            .setMessage(s).setPositiveButton("知道了", null).show();
    }

    private void speak() {
        if (!ttsReady) { toast("示范音还在准备，等一下再点"); return; }
        if (cards.isEmpty()) return;
        String text = cards.get(Math.min(idx, cards.size() - 1)).optString("text");
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "drill");
        appendLog("听了一遍示范音");
    }

    @Override public void onInit(int status) {
        if (status == TextToSpeech.SUCCESS) {
            try {
                int r = tts.setLanguage(Locale.CHINESE);
                ttsReady = r != TextToSpeech.LANG_MISSING_DATA
                        && r != TextToSpeech.LANG_NOT_SUPPORTED;
                if (!ttsReady) appendLog("本机没有中文示范音，示范键会提示");
            } catch (Exception e) { ttsReady = false; }
        }
    }

    // ── 日志上传（手动；只有文字和数字）─────────────────────────
    private void doUpload() {
        if (getToken().isEmpty()) { askToken(); return; }
        meStatus.setText("上传中，只传文字和数字");
        final String t = getToken();
        new Thread(() -> {
            String res = log.upload(t);
            ui.post(() -> {
                meStatus.setText(res);
                appendLog(res);
                toast(res);
                refreshStatus();
            });
        }).start();
    }

    // ── 设置 ────────────────────────────────────────────────────
    private String getToken() { return prefs.getString(KEY_TOKEN, "").trim(); }

    private void askToken() {
        EditText in = new EditText(this);
        in.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        in.setHint("ghp 开头的令牌"); in.setText(getToken());
        new AlertDialog.Builder(this)
            .setTitle("首次设置 GitHub 令牌")
            .setMessage("只用来把学习记录和运行日志传到你的私密日志仓。声音绝不上传。存在本机，填一次即可。")
            .setView(in)
            .setPositiveButton("保存", (d, w) -> {
                String v = in.getText().toString().trim();
                if (v.isEmpty()) { toast("令牌不能为空"); return; }
                prefs.edit().putString(KEY_TOKEN, v).apply();
                refreshStatus(); appendLog("令牌已存到本机");
                renderMe();
            })
            .setNegativeButton("以后再说", null).show();
    }

    private void askLine() {
        EditText in = new EditText(this);
        in.setInputType(InputType.TYPE_CLASS_NUMBER);
        in.setText(String.valueOf(passLine));
        new AlertDialog.Builder(this).setTitle("通过分数线")
            .setMessage("填 60 到 95 之间的数。线越高越难往下走。")
            .setView(in)
            .setPositiveButton("定下", (d, w) -> {
                try {
                    int v = Integer.parseInt(in.getText().toString().trim());
                    if (v < 40 || v > 95) { toast("填 40 到 95"); return; }
                    passLine = v; save(); renderMe(); switchPage(PAGE_ME);
                    toast("通过线定在 " + v + " 分");
                } catch (Exception e) { toast("只填数字"); }
            }).setNegativeButton("取消", null).show();
    }

    private void askSensitivity() {
        String[] opts = {"宽松（通过线降 5 分）", "标准", "严格（通过线升 5 分）"};
        new AlertDialog.Builder(this).setTitle("打分灵敏度")
            .setItems(opts, (d, w) -> {
                sensitivity = w; save(); renderMe(); switchPage(PAGE_ME);
                toast("已设为" + new String[]{"宽松", "标准", "严格"}[w]);
            }).setNegativeButton("取消", null).show();
    }

    private int effectiveLine() {
        int v = passLine + (sensitivity == 0 ? -5 : (sensitivity == 2 ? 5 : 0));
        return Math.max(40, Math.min(95, v));
    }

    private void toggleDark() {
        dark = !dark; save(); Ui.setDark(dark); recreate();
    }

    private void toggleBig() {
        big = !big; save(); recreate();
    }

    private void clearRecords() {
        new AlertDialog.Builder(this).setTitle("清除本机记录")
            .setMessage("清掉已过、收藏、分数和日志。令牌和语料保留。")
            .setPositiveButton("清掉", (d, w) -> {
                passed.clear(); fav.clear(); fails.clear();
                idx = 0; streak = 0; scoreSum = 0; scoreN = 0; attemptNo = 0;
                save();
                new File(getFilesDir(), "local.jsonl").delete();
                new File(getFilesDir(), "sent.idx").delete();
                recreate();
            }).setNegativeButton("不清", null).show();
    }

    private void showAbout() {
        new AlertDialog.Builder(this).setTitle("关于")
            .setMessage("开口练习 跟读\n版本 " + BuildConfig.VERSION_NAME
                    + "\n包名 " + BuildConfig.APPLICATION_ID
                    + "\n\n一句人写的好话，读出来，本机打分。"
                    + "\n声音只在内存里算完就丢，不落盘、不上传。"
                    + "\n传到私密仓的只有学习记录和修 bug 用的运行日志。")
            .setPositiveButton("知道了", null).show();
    }

    // ── 存取 ────────────────────────────────────────────────────
    private void restore() {
        idx = prefs.getInt(KEY_IDX, 0);
        streak = prefs.getInt(KEY_STREAK, 0);
        passLine = prefs.getInt(KEY_LINE, 70);
        sensitivity = prefs.getInt(KEY_SENS, 1);
        dark = prefs.getBoolean(KEY_DARK, false);
        big = prefs.getBoolean(KEY_BIG, false);
        scoreSum = prefs.getInt(KEY_SCORE_SUM, 0);
        scoreN = prefs.getInt(KEY_SCORE_N, 0);
        for (String k : new String[]{KEY_PASSED, KEY_FAV}) {
            Set<String> target = k.equals(KEY_PASSED) ? passed : fav;
            target.clear();
            String s = prefs.getString(k, "");
            if (!s.isEmpty()) for (String x : s.split(",")) if (!x.isEmpty()) target.add(x);
        }
        fails.clear();
        String fm = prefs.getString(KEY_FAILS, "");
        if (!fm.isEmpty()) for (String p : fm.split(",")) {
            String[] kv = p.split(":");
            if (kv.length == 2) try { fails.put(kv[0], Integer.parseInt(kv[1])); } catch (Exception ignored) { }
        }
    }

    private void save() {
        StringBuilder p = new StringBuilder(), f = new StringBuilder(), m = new StringBuilder();
        for (String x : passed) { if (p.length() > 0) p.append(','); p.append(x); }
        for (String x : fav) { if (f.length() > 0) f.append(','); f.append(x); }
        for (Map.Entry<String, Integer> e : fails.entrySet()) {
            if (m.length() > 0) m.append(',');
            m.append(e.getKey()).append(':').append(e.getValue());
        }
        prefs.edit()
            .putInt(KEY_IDX, idx).putInt(KEY_STREAK, streak)
            .putInt(KEY_LINE, passLine).putInt(KEY_SENS, sensitivity)
            .putBoolean(KEY_DARK, dark).putBoolean(KEY_BIG, big)
            .putInt(KEY_SCORE_SUM, scoreSum).putInt(KEY_SCORE_N, scoreN)
            .putString(KEY_PASSED, p.toString()).putString(KEY_FAV, f.toString())
            .putString(KEY_FAILS, m.toString()).apply();
    }

    private void refreshStatus() {
        int n = log.pendingCount();
        if (uploadBtn != null)
            uploadBtn.setText("上传运行日志" + (n > 0 ? "（" + n + " 条）" : ""));
        if (meStatus != null && meStatus.getText().length() == 0)
            meStatus.setText("只传文字和数字，没有声音");
    }

    private void appendLog(String s) {
        String old = meLog == null ? "" : meLog.getText().toString();
        String t = new java.text.SimpleDateFormat("HH:mm", Locale.US).format(new java.util.Date());
        String line = t + "  " + s + (old.isEmpty() ? "" : "\n" + old);
        if (meLog != null) meLog.setText(line.length() > 1600 ? line.substring(0, 1600) : line);
    }

    private void setMain(String label, int color, boolean enabled) {
        recBtn.setText(label);
        recBtn.setEnabled(enabled);
        ((GradientDrawable) recBtn.getBackground()).setColor(color);
    }

    private int dp(int v) { return Ui.dp(this, v); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private static String readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[8192]; int n;
        while ((n = in.read(b)) > 0) o.write(b, 0, n);
        in.close(); return o.toString("UTF-8");
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req != REQ_MIC) return;
        boolean ok = res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED;
        practiceStatus.setText(ok ? "可以开始读了，点一下就行" : "没给麦克风权限，去设置里开一下");
        log.event(ok ? "MIC_OK" : "MIC_DENIED");
    }

    @Override protected void onDestroy() {
        ui.removeCallbacks(ticker);
        if (st == ST_REC && capture != null) { capture.stop(); capture = null; }
        if (tts != null) { tts.stop(); tts.shutdown(); }
        log.event("APP_STOP");
        super.onDestroy();
    }
}
