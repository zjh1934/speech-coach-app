package com.yuanbao.speechcoach;

// 开口练习 · 跟读 v6（原型诊断后：分组 / 真开关 / 同步状态卡 / 层级）
//   视觉基线见 design/DESIGN_BASE.md（硬规范，不依赖任何前端 Skill）。
// 交互：点一下开始说，说完再点一下。不按住。
// 远程控制面：公开仓 app_config.json 管配色/语料/打分模型；私密中转仓 commands/pending.json
//   下发调试指令、ack/ 回执、snapshots/ 诊断快照。全部预埋在 APK 里，以后只改仓库 JSON。
// 音频只在内存里算分；传出去的只有文字与数字，没有声音、没有声纹、没有令牌。

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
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
    private static final String KEY_FAILS = "fail_map", KEY_PAGE = "page";
    private static final String KEY_PALETTE_JSON = "palette_json", KEY_PALETTE_SIG = "palette_sig";
    private static final String KEY_FEATURES = "features_json", KEY_NOTICE = "notice";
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
    private Remote remote;
    private AudioCapture capture;
    private TextToSpeech tts;
    private boolean ttsReady;

    private int idx = 0, streak = 0, attemptNo = 0, passLine = 70;
    private int sensitivity = 1, scoreSum = 0, scoreN = 0;
    private boolean dark = false, big = false;
    private int page = PAGE_PRACTICE, st = ST_IDLE;
    private String filterKind = "全部", notice = "";
    private JSONObject features = defaultFeatures();
    private ScoreEngine.Result lastResult;
    private long lastCmdSync = 0;
    private int configVersion = 0, executedCount = 0;

    private FrameLayout content;
    private View practiceView;
    private View practiceRoot;   // PracticeLayout，供 DUMP_LAYOUT
    private LinearLayout libraryView, meView, rootView, tabBarView;
    private final TextView[] tabs = new TextView[3];
    // v6：设置不再平铺成 7 行文字，改四组 + 真开关 + 步进器 + 三段选择
    private TextView syncCardTitle, syncCardBody, syncCardError;
    private Switch swDark, swBig;
    private TextView lineValue;
    private final TextView[] sensSeg = new TextView[3];
    private String lastSyncError = "";

    private TextView streakChip, kindChip, verdictChip, sentence, whyText, sourceText;
    private TextView waveHint, practiceStatus, toolFav, noticeText, practiceHint;
    private View ruler, inkLine;
    private WaveView wave;
    private Button recBtn, retryBtn, nextBtn;
    private LinearLayout resultRow;
    private LinearLayout toolsRow;   // v5：录音中整体禁用

    private LinearLayout libChips, libList;
    private TextView libCount;
    private TextView meStats, meBest, meDays, uploadBtn, meStatus, meLog, meRemote;
    private TextView tokenRow;
    private TextView syncBtn;

    // v6：录音中主按钮轻微呼吸，给「正在听」一个可见反馈，不改点击说结构
    private final Runnable pulse = new Runnable() {
        @Override public void run() {
            if (st != ST_REC) { recBtn.setAlpha(1f); return; }
            recBtn.setAlpha(recBtn.getAlpha() > 0.95f ? 0.86f : 1f);
            ui.postDelayed(this, 600);
        }
    };
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (st != ST_REC) return;
            long s = (System.currentTimeMillis() - recStart) / 1000;
            waveHint.setTypeface(Typeface.MONOSPACE);
            waveHint.setText(String.format(Locale.CHINA, "%02d:%02d  正在听，读完再点一下", s / 60, s % 60));
            ui.postDelayed(this, 500);
        }
    };
    private long recStart;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        log = new DrillLog(this);
        remote = new Remote(this, prefs, log);
        restore();
        Ui.setDark(dark);
        // B6 顺序：先主题，再远程色值覆盖；重建后界面直接是仓库里定的颜色
        try { Ui.applyRemotePalette(new JSONObject(prefs.getString(KEY_PALETTE_JSON, "{}"))); }
        catch (Exception ignored) { }
        buildUi();
        log.event("APP_START", BuildConfig.VERSION_NAME);
        tts = new TextToSpeech(this, this);
        if (getToken().isEmpty()) askToken(); else refreshStatus();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        loadCards(true);
        loadCards(false);
        renderCard(); renderLibrary(); renderMe();
        syncConfig();
        syncCommands(true);
    }

    private static JSONObject defaultFeatures() {
        try { return new JSONObject()
                .put("tts", true).put("skip", true).put("fav", true)
                .put("detail", true).put("autoReloadCards", true);
        } catch (Exception e) { return new JSONObject(); }
    }

    // ── 骨架：一屏内容 + 极薄中文 tab ────────────────────────────
    private void buildUi() {
        rootView = Ui.vbox(this, Ui.PAPER);
        content = new FrameLayout(this);
        practiceView = buildPractice();
        libraryView = buildLibrary();
        meView = buildMe();
        content.addView(practiceView, new FrameLayout.LayoutParams(-1, -1));
        content.addView(libraryView, new FrameLayout.LayoutParams(-1, -1));
        content.addView(meView, new FrameLayout.LayoutParams(-1, -1));
        rootView.addView(content, new LinearLayout.LayoutParams(-1, 0, 1f));

        tabBarView = Ui.hbox(this);
        tabBarView.setBackgroundColor(Ui.HAZE);
        tabBarView.setPadding(dp(12), dp(6), dp(12), dp(12));   // B10：底部留白避开手势条
        String[] names = {"练习", "语料", "我的"};
        for (int i = 0; i < 3; i++) {
            final int p = i;
            TextView t = Ui.label(this, names[i], 17, Ui.INK, false);   // B10：QUIET 在 HAZE 上太淡
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(dp(48));
            t.setOnClickListener(v -> switchPage(p));
            tabBarView.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            tabs[i] = t;
        }
        rootView.addView(tabBarView, new LinearLayout.LayoutParams(-1, -2));
        setContentView(rootView);
        // B12：真机截图里底部 tab 被系统三键导航的白色遮罩压得很淡；
        // 按 navigationBar inset 把文字整体上移，保底也留 14dp。
        tabBarView.setPadding(dp(12), dp(6), dp(12), dp(14));
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.KITKAT_WATCH) {
            rootView.setOnApplyWindowInsetsListener((v, insets) -> {
                int nav = 0;
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M)
                    nav = insets.getStableInsetBottom();
                tabBarView.setPadding(dp(12), dp(6), dp(12), dp(14) + nav);
                return insets;
            });
        }
        switchPage(page);   // B4：重建后回到原来那一页
    }

    private void switchPage(int p) {
        page = p;
        prefs.edit().putInt(KEY_PAGE, p).apply();
        practiceView.setVisibility(p == PAGE_PRACTICE ? View.VISIBLE : View.GONE);
        libraryView.setVisibility(p == PAGE_LIBRARY ? View.VISIBLE : View.GONE);
        meView.setVisibility(p == PAGE_ME ? View.VISIBLE : View.GONE);
        for (int i = 0; i < 3; i++) {
            tabs[i].setTextColor(i == p ? Ui.ACCENT : Ui.INK);   // B10
            tabs[i].setTypeface(i == p ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        if (p == PAGE_LIBRARY) renderLibrary();
        if (p == PAGE_ME) { renderMe(); refreshStatus(); syncCommands(false); }
    }

    // ── 练习页 v5：台词纸，四段固定，不滚动 ──────────────────────
    // 依据独立评审：以 v3「台词纸」为基线（句子当主角 / 批注写「这句好在哪」和出处 /
    // 进度随状态变色 / 结果原位出现），修掉 v3 的三处毛病（底部空 150dp、批注 2.6:1、
    // 红绿状态），并落实评审三件事里的两件：
    //   ① head 由 PracticeLayout 强制 minHeight=32%H，句子焊死顶部，任何状态不消失
    //   ② 全程只有 recBtn 一个主按钮，文字随五态换词（见 setMain / onRecordTap）
    // 子 View 顺序必须是 topWrap / head / mid / dock。
    private View buildPractice() {
        PracticeLayout root = new PracticeLayout(this);

        // ① 顶栏：纯文字，无胶囊
        LinearLayout topWrap = Ui.vbox(this, Ui.PAPER);
        topWrap.setTag("topWrap");
        LinearLayout top = Ui.hbox(this);
        top.addView(Ui.label(this, "今日练习", 16, Ui.QUIET, false),
                new LinearLayout.LayoutParams(0, -2, 1f));
        streakChip = Ui.label(this, "0 / 60", 16, Ui.QUIET, false);
        streakChip.setTag("streakChip");
        top.addView(streakChip);
        topWrap.addView(top, new LinearLayout.LayoutParams(-1, -2));

        noticeText = Ui.label(this, "", 15, Ui.APRICOT, false);
        noticeText.setTag("noticeText");
        noticeText.setVisibility(View.GONE);
        noticeText.setPadding(0, dp(8), 0, 0);
        topWrap.addView(noticeText, new LinearLayout.LayoutParams(-1, -2));
        root.addView(topWrap);
        applyNotice();

        // ② 句子区：整句宋体大字 + 批注 + 出处。不截断、不省略号、不加空格
        LinearLayout head = Ui.vbox(this, Ui.PAPER);
        head.setTag("head");
        head.setGravity(Gravity.TOP | Gravity.START);

        kindChip = Ui.label(this, "语料", 14, Ui.QUIET, false);
        kindChip.setTag("kindChip");
        head.addView(kindChip, new LinearLayout.LayoutParams(-1, -2));

        sentence = Ui.label(this, "正在装载语料", 30, Ui.INK, true);
        sentence.setTag("sentence");
        sentence.setTypeface(Ui.serif());
        sentence.setLineSpacing(0, 1.65f);          // 评审：中文行高 1.6–1.8 倍
        // 不设 maxLines / ellipsize：要读的那句话必须完整显示
        sentence.setMinHeight(dp(96));
        sentence.setPadding(0, dp(14), 0, dp(10));
        head.addView(sentence, new LinearLayout.LayoutParams(-1, -2));

        whyText = Ui.label(this, "", 16, Ui.QUIET, false);
        whyText.setTag("whyText");
        whyText.setMinHeight(dp(24));
        head.addView(whyText, new LinearLayout.LayoutParams(-1, -2));
        sourceText = Ui.label(this, "", 14, Ui.QUIET, false);
        sourceText.setTag("sourceText");
        sourceText.setMinHeight(dp(22));
        sourceText.setPadding(0, dp(4), 0, 0);
        head.addView(sourceText, new LinearLayout.LayoutParams(-1, -2));

        // 常驻一行「练什么」，把 head 填满，避免上半屏出现整片空白
        practiceHint = Ui.label(this, "这一句练的是  把拒绝说得不硬", 15, Ui.QUIET, false);
        practiceHint.setTag("practiceHint");
        practiceHint.setMinHeight(dp(26));
        head.addView(practiceHint, new LinearLayout.LayoutParams(-1, -2));

        verdictChip = Ui.pill(this, "这句过了", Ui.ACCENT, Ui.HAZE, 15);
        verdictChip.setTag("verdictChip");
        verdictChip.setVisibility(View.GONE);
        LinearLayout vrow = Ui.hbox(this);
        vrow.addView(verdictChip);
        vrow.addView(new View(this), new LinearLayout.LayoutParams(0, -2, 1f));
        head.addView(vrow, new LinearLayout.LayoutParams(-1, -2));
        root.addView(head);

        // ③ 中段：进度条（随录音/结果变色，v3 的语义）+ 秒数 + 声纹
        LinearLayout mid = Ui.vbox(this, Ui.PAPER);
        mid.setTag("mid");

        ruler = new View(this);                    // 进度条：4dp 高，颜色随状态变
        ruler.setTag("progressFill");
        ruler.setBackgroundColor(Ui.HAZE);
        mid.addView(ruler, new LinearLayout.LayoutParams(-1, dp(4)));
        inkLine = new View(this);                  // 细分隔线
        inkLine.setTag("progressTrack");
        inkLine.setBackgroundColor(Ui.HAZE);
        mid.addView(inkLine, new LinearLayout.LayoutParams(-1, dp(1)));

        waveHint = Ui.label(this, "点一下开始，说完再点一下结束", 15, Ui.QUIET, false);
        waveHint.setTag("waveHint");
        waveHint.setPadding(0, dp(12), 0, dp(6));
        mid.addView(waveHint, new LinearLayout.LayoutParams(-1, -2));

        wave = new WaveView(this);
        wave.setTag("wave");
        wave.setLive(false);
        mid.addView(wave, new LinearLayout.LayoutParams(-1, dp(56)));
        root.addView(mid);

        // ④ 底部 dock：单一主按钮 + 一句状态 + 工具行
        LinearLayout dock = Ui.vbox(this, Ui.PAPER);
        dock.setTag("dock");

        recBtn = Ui.rectButton(this, "开始读", Ui.ACCENT, Ui.WHITE, 20);
        recBtn.setTag("recBtn");
        recBtn.setMinHeight(dp(56));
        recBtn.setOnClickListener(v -> onRecordTap());
        dock.addView(recBtn, new LinearLayout.LayoutParams(-1, dp(56)));

        // 旧版 resultRow 不再进界面：保留对象仅为兼容旧字段引用，永远 GONE
        resultRow = Ui.hbox(this);
        resultRow.setVisibility(View.GONE);
        retryBtn = Ui.rectButton(this, "再读一遍", Ui.HAZE, Ui.INK, 18);
        nextBtn = Ui.rectButton(this, "下一句", Ui.ACCENT, Ui.WHITE, 18);

        practiceStatus = Ui.label(this, "照着上面这句，读出来", 16, Ui.INK, false);
        practiceStatus.setTag("practiceStatus");
        practiceStatus.setPadding(0, dp(12), 0, dp(8));
        dock.addView(practiceStatus, new LinearLayout.LayoutParams(-1, -2));

        toolsRow = Ui.hbox(this);
        toolsRow.setTag("toolsRow");
        String[] names = {"示范", "跳过", "收藏", "详情"};
        View.OnClickListener[] acts = {
            v -> speak(), v -> { nextCard(); log.event("SKIP"); },
            v -> toggleFav(), v -> showDetail()
        };
        for (int i = 0; i < 4; i++) {
            TextView t = Ui.tool(this, names[i]);
            t.setMinHeight(dp(48));               // 评审：触控热区 ≥48dp
            t.setOnClickListener(acts[i]);
            if (i == 2) toolFav = t;
            toolsRow.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        dock.addView(toolsRow, new LinearLayout.LayoutParams(-1, -2));
        root.addView(dock);

        practiceRoot = root;
        applyFeatures();
        return root;
    }

    /** DUMP_LAYOUT：把每个关键 View 的真实坐标/尺寸/文字回传，以后不用再靠截图猜。 */
    private JSONObject dumpLayout() {
        JSONObject o = new JSONObject();
        try {
            o.put("app", BuildConfig.VERSION_NAME)
             .put("device", remote.device())
             .put("ts", System.currentTimeMillis())
             .put("screen", getResources().getDisplayMetrics().widthPixels + "x"
                    + getResources().getDisplayMetrics().heightPixels)
             .put("cards", cards.size()).put("idx", idx).put("page", page)
             .put("layout_ready", practiceRoot != null && practiceRoot.getWidth() > 0
                     && practiceRoot.getHeight() > 0);
            if (practiceRoot instanceof PracticeLayout)
                o.put("blocks", ((PracticeLayout) practiceRoot).measuredSummary());
            View[] vs = {rootView, content, practiceRoot, streakChip, kindChip, sentence,
                         whyText, sourceText, practiceHint, verdictChip, ruler, inkLine, waveHint,
                         wave, recBtn, practiceStatus, toolsRow, tabBarView};
            String[] ns = {"rootView", "content", "practiceRoot", "streakChip", "kindChip",
                           "sentence", "whyText", "sourceText", "practiceHint", "verdictChip", "progressFill",
                           "progressTrack", "waveHint", "wave", "recBtn",
                           "practiceStatus", "toolsRow", "tabBar"};
            JSONArray rows = new JSONArray();
            for (int i = 0; i < vs.length; i++) {
                View v = vs[i];
                if (v == null) continue;
                JSONObject j = new JSONObject()
                    .put("name", ns[i])
                    .put("l", v.getLeft()).put("t", v.getTop())
                    .put("r", v.getRight()).put("b", v.getBottom())
                    .put("w", v.getWidth()).put("h", v.getHeight())
                    .put("mw", v.getMeasuredWidth()).put("mh", v.getMeasuredHeight())
                    .put("vis", v.getVisibility());
                if (v instanceof TextView) {
                    TextView tv = (TextView) v;
                    j.put("text", tv.getText().toString());
                    j.put("color", String.format(Locale.US, "#%08X", tv.getTextColors().getDefaultColor()));
                    j.put("size", tv.getTextSize());
                }
                rows.put(j);
            }
            o.put("views", rows);
        } catch (Exception e) { log.error("dump_layout", e); }
        return o;
    }

    // ── 语料页（这页允许滚动）───────────────────────────────────
    private LinearLayout buildLibrary() {
        ScrollView sv = new ScrollView(this);
        LinearLayout out = Ui.vbox(this, Ui.PAPER);
        out.setPadding(dp(20), dp(22), dp(20), dp(24));
        out.addView(Ui.label(this, "语料库", 24, Ui.INK, true));
        libCount = Ui.label(this, "", 15, Ui.QUIET, false);
        libCount.setPadding(0, dp(6), 0, dp(14));
        out.addView(libCount);

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        libChips = Ui.hbox(this);
        hs.addView(libChips, new HorizontalScrollView.LayoutParams(-2, -2));  // B5
        out.addView(hs, new LinearLayout.LayoutParams(-1, -2));

        libList = Ui.vbox(this, Ui.PAPER);
        libList.setPadding(0, dp(14), 0, dp(18));
        out.addView(libList);

        Button add = Ui.rectButton(this, "贴一句我自己收的好话", Ui.ACCENT, Ui.WHITE, 17);
        add.setOnClickListener(v -> askAddCard());
        out.addView(add, new LinearLayout.LayoutParams(-1, dp(56)));
        out.addView(Ui.label(this, "句子只存本机，重启还在；音频仍然不出手机", 14, Ui.QUIET, false));
        sv.addView(out);
        LinearLayout wrap = Ui.vbox(this, Ui.PAPER);
        wrap.addView(sv, new LinearLayout.LayoutParams(-1, -1));
        return wrap;
    }

    // ── 我的页 v6：四组分组 + 真开关 + 同步状态卡 ───────────────
    // 依据「资深 UI 设计师」原型诊断：① 设置不再平铺成 7 行 + 细线
    // ② 深色/大字号改成真滑动开关，点了有状态与反馈
    // ③ 同步一次是主操作（主色实底），上传日志是次操作（灰底深字），不再深底橙字
    // ④ 错误信息写进同步状态卡并说明「下次同步会自动重试」，不再截断在页面底部
    private LinearLayout buildMe() {
        ScrollView sv = new ScrollView(this);
        LinearLayout out = Ui.vbox(this, Ui.PAPER);
        out.setPadding(dp(20), dp(22), dp(20), dp(24));
        out.addView(Ui.label(this, "我的", 24, Ui.INK, true));

        meStats = Ui.label(this, "", 19, Ui.INK, true);
        meStats.setPadding(0, dp(18), 0, dp(10));
        out.addView(meStats);
        meDays = Ui.label(this, "", 15, Ui.QUIET, false);
        out.addView(meDays);
        meBest = Ui.label(this, "", 15, Ui.QUIET, false);
        meBest.setPadding(0, dp(8), 0, dp(8));
        out.addView(meBest);

        // ── 组 1 · 数据同步 ──
        out.addView(groupTitle("数据同步"));
        LinearLayout card = Ui.vbox(this, Ui.HAZE);
        GradientDrawable cd = new GradientDrawable();
        cd.setColor(Ui.HAZE); cd.setCornerRadius(dp(16));
        card.setBackground(cd);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        syncCardTitle = Ui.label(this, "已连接 · 刚刚同步", 16, Ui.INK, true);
        card.addView(syncCardTitle);
        syncCardBody = Ui.label(this, "", 14, Ui.QUIET, false);
        syncCardBody.setPadding(0, dp(6), 0, 0);
        card.addView(syncCardBody);
        syncCardError = Ui.label(this, "", 14, Ui.APRICOT, false);
        syncCardError.setPadding(0, dp(8), 0, 0);
        syncCardError.setVisibility(View.GONE);
        card.addView(syncCardError);
        out.addView(card, new LinearLayout.LayoutParams(-1, -2));

        syncBtn = Ui.rectButton(this, "同步一次（拉配置和调试指令）", Ui.ACCENT, Ui.WHITE, 17);
        syncBtn.setMinHeight(dp(56));
        syncBtn.setOnClickListener(v -> {
            lastSyncError = "";              // 手动同步后清掉旧错误
            syncConfig(); syncCommands(true);
            toast("已同步，回执写进中转仓");
            renderMe();
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, dp(56));
        slp.setMargins(0, dp(12), 0, 0);
        out.addView(syncBtn, slp);

        uploadBtn = Ui.rectButton(this, "上传运行日志", Ui.HAZE, Ui.INK, 16);
        uploadBtn.setMinHeight(dp(52));
        uploadBtn.setOnClickListener(v -> doUpload());
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(-1, dp(52));
        ulp.setMargins(0, dp(8), 0, 0);
        out.addView(uploadBtn, ulp);
        meStatus = Ui.label(this, "上传只包含文字和数字，不含录音", 14, Ui.QUIET, false);
        meStatus.setPadding(0, dp(8), 0, 0);
        out.addView(meStatus);

        meRemote = Ui.label(this, "", 13, Ui.QUIET, false);
        meRemote.setPadding(0, dp(8), 0, 0);
        out.addView(meRemote);

        // ── 组 2 · 打分：分数线步进器 + 灵敏度三段 ──
        out.addView(groupTitle("打分"));
        LinearLayout lineRow = Ui.hbox(this);
        lineRow.setMinimumHeight(dp(48));
        lineRow.addView(Ui.label(this, "通过分数线", 16, Ui.INK, false),
                new LinearLayout.LayoutParams(0, -2, 1f));
        lineValue = Ui.label(this, String.valueOf(passLine), 18, Ui.ACCENT, true);
        lineValue.setGravity(Gravity.CENTER);
        lineValue.setMinWidth(dp(56));
        Button minus = Ui.rectButton(this, "−", Ui.HAZE, Ui.INK, 20);
        Button plus  = Ui.rectButton(this, "+", Ui.HAZE, Ui.INK, 20);
        minus.setMinWidth(dp(48)); minus.setMinHeight(dp(48));
        plus.setMinWidth(dp(48));  plus.setMinHeight(dp(48));
        minus.setOnClickListener(v -> stepLine(-5));
        plus.setOnClickListener(v -> stepLine(5));
        lineRow.addView(minus); lineRow.addView(lineValue); lineRow.addView(plus);
        out.addView(lineRow, new LinearLayout.LayoutParams(-1, -2));

        out.addView(Ui.label(this, "打分灵敏度", 14, Ui.QUIET, false));
        LinearLayout seg = Ui.hbox(this);
        String[] sn = {"宽松", "标准", "严格"};
        for (int i = 0; i < 3; i++) {
            final int which = i;
            TextView t = Ui.pill(this, sn[i], Ui.QUIET, Ui.HAZE, 15);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(dp(48));
            t.setOnClickListener(v -> { sensitivity = which; save(); renderMe(); });
            seg.addView(t, new LinearLayout.LayoutParams(0, dp(48), 1f));
            sensSeg[i] = t;
        }
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-1, -2);
        glp.setMargins(0, dp(8), 0, 0);
        out.addView(seg, glp);

        // ── 组 3 · 显示：真滑动开关 ──
        out.addView(groupTitle("显示"));
        swDark = makeSwitch("深色模式", dark);
        out.addView((View) swDark.getTag());
        swBig = makeSwitch("大字号", big);
        out.addView((View) swBig.getTag());
        bindSwitches();

        // ── 组 4 · 账号与数据 ──
        out.addView(groupTitle("账号与数据"));
        tokenRow = settingRow("GitHub 令牌", "已保存在本机", v -> askToken());
        out.addView(tokenRow);
        out.addView(settingRow("清除本机记录", "", v -> clearRecords()));
        out.addView(settingRow("关于这个软件", "", v -> showAbout()));

        meLog = Ui.label(this, "", 13, Ui.QUIET, false);
        meLog.setPadding(0, dp(20), 0, 0);
        out.addView(meLog);
        sv.addView(out);
        LinearLayout wrap = Ui.vbox(this, Ui.PAPER);
        wrap.addView(sv, new LinearLayout.LayoutParams(-1, -1));
        return wrap;
    }

    private TextView groupTitle(String s) {
        TextView t = Ui.label(this, s, 14, Ui.QUIET, true);
        t.setPadding(0, dp(22), 0, dp(10));
        return t;
    }

    /** 一行设置：左边名称，右边当前值，整行 ≥48dp 可点。 */
    private TextView settingRow(String name, String value, View.OnClickListener act) {
        TextView t = Ui.label(this, name + "     " + value, 16, Ui.INK, false);
        t.setMinHeight(dp(48));
        t.setPadding(0, dp(12), 0, dp(12));
        t.setOnClickListener(act);
        return t;
    }

    /** 真滑动开关：整行 ≥48dp，开关与状态一眼可见；监听器由 bindSwitches 统一挂。 */
    private Switch makeSwitch(String name, boolean checked) {
        LinearLayout row = Ui.hbox(this);
        row.setMinimumHeight(dp(48));
        row.addView(Ui.label(this, name, 16, Ui.INK, false),
                new LinearLayout.LayoutParams(0, -2, 1f));
        Switch sw = new Switch(this);
        sw.setMinHeight(dp(48));
        sw.setChecked(checked);
        row.addView(sw);
        row.setOnClickListener(v -> sw.toggle());
        sw.setTag(row);          // 行随 Switch 带出去
        return sw;
    }

    /** renderMe 会回填状态，回填必须再挂一次监听器，否则开关点第二次没反应。 */
    private void bindSwitches() {
        if (swDark == null || swBig == null) return;
        swDark.setOnCheckedChangeListener(null); swDark.setChecked(dark);
        swBig.setOnCheckedChangeListener(null);  swBig.setChecked(big);
        swDark.setOnCheckedChangeListener((btn, checked) -> {
            if (checked == dark) return;
            dark = checked; save(); Ui.setDark(dark); recreate();
            toast(dark ? "已开深色，配色单独调过" : "已回到浅色");
        });
        swBig.setOnCheckedChangeListener((btn, checked) -> {
            if (checked == big) return;
            big = checked; save(); recreate();
            toast(big ? "字已调大" : "字已调回标准");
        });
    }

    private void stepLine(int delta) {
        int v = Math.max(40, Math.min(95, passLine + delta));
        if (v == passLine) return;
        passLine = v; save(); renderMe();
        toast("通过线定在 " + v + " 分");
    }

    // ── 语料 ────────────────────────────────────────────────────
    private void loadCards(boolean fromAssets) {
        if (fromAssets) {
            try (InputStream in = getAssets().open("drill_cards.json")) {
                parseCards(readAll(in));
            } catch (Exception e) { log.error("assets_cards", e); }
            return;
        }
        if (!features.optBoolean("autoReloadCards", true)) return;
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
        applyInjectedCards();
        if (idx >= cards.size()) idx = 0;
        updateHead();
    }

    private void mergeCustom() {
        try {
            JSONArray a = new JSONArray(prefs.getString(KEY_CUSTOM, "[]"));
            Set<String> ids = new LinkedHashSet<>();
            for (JSONObject c : cards) ids.add(c.optString("id"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject c = a.getJSONObject(i);
                if (!ids.contains(c.optString("id"))) { cards.add(c); ids.add(c.optString("id")); }
            }
        } catch (Exception e) { log.error("custom_merge", e); }
    }

    /** 公开配置 / INJECT 指令塞进来的临时卡：不写本机，重启后由仓库重新注入。 */
    private void applyInjectedCards() {
        try {
            JSONArray a = new JSONArray(prefs.getString("remote_inject_cards", "[]"));
            Set<String> ids = new LinkedHashSet<>();
            for (JSONObject c : cards) ids.add(c.optString("id"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject c = a.getJSONObject(i);
                if (!c.has("id")) c.put("id", "R-" + String.format(Locale.US, "%08x",
                        c.optString("text").hashCode()));
                if (!c.has("targetMs")) c.put("targetMs",
                        Math.max(1600, c.optString("text").length() * 140));
                if (!c.has("chars")) c.put("chars", c.optString("text").length());
                if (!c.has("kind")) c.put("kind", "远程注入");
                if (!c.has("why")) c.put("why", "从仓库临时塞进来的句子");
                if (!c.has("source")) c.put("source", "公开配置 / 调试指令");
                if (!ids.contains(c.optString("id"))) { cards.add(c); ids.add(c.optString("id")); }
            }
        } catch (Exception e) { log.error("inject_merge", e); }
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
            boolean on = k.equals(filterKind);
            TextView chip = Ui.pill(this, k, on ? Ui.WHITE : Ui.ACCENT,
                    on ? Ui.ACCENT : Ui.HAZE, 15);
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
            LinearLayout row = Ui.vbox(this, Ui.HAZE);
            GradientDrawable rg = new GradientDrawable();
            rg.setColor(Ui.HAZE); rg.setCornerRadius(dp(16));
            row.setBackground(rg);
            row.setPadding(dp(16), dp(14), dp(16), dp(14));
            TextView s = Ui.label(this, "「" + c.optString("text") + "」", 19, Ui.INK, true);
            s.setTypeface(Ui.serif());
            s.setLineSpacing(0, 1.5f);
            row.addView(s);
            String mark = fav.contains(c.optString("id")) ? "已收藏    " : "";
            TextView kl = Ui.label(this, mark + k, 13, Ui.ACCENT, true);
            kl.setPadding(0, dp(8), 0, 0);
            row.addView(kl);
            TextView src = Ui.label(this, c.optString("source", ""), 12, Ui.QUIET, false);
            src.setPadding(0, dp(2), 0, 0);
            row.addView(src);
            row.setOnClickListener(v -> { idx = pos; save(); switchPage(PAGE_PRACTICE); renderCard(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(0, 0, 0, dp(10));
            libList.addView(row, lp);
            shown++;
        }
        libCount.setText("共 " + cards.size() + " 句，当前显示 " + shown + " 句");
        if (shown == 0)
            libList.addView(Ui.label(this, "这一类还没有句子，点下面贴一句进来", 15, Ui.QUIET, false));
    }

    // ── 我的页数据 ──────────────────────────────────────────────
    private void renderMe() {
        if (meStats == null) return;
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

        // 同步状态卡：错误信息内联、完整不截断，并写清会自动重试
        if (syncCardTitle != null) {
            boolean hasErr = !lastSyncError.isEmpty();
            syncCardTitle.setText(hasErr ? "同步有一次没成功" : "已连接 · 刚刚同步");
            syncCardTitle.setTextColor(hasErr ? Ui.APRICOT : Ui.INK);
            Map<String, String> pal = Ui.currentPalette();
            syncCardBody.setText("配置 v" + configVersion + " · 已执行指令 " + executedCount
                    + " 条 · 设备 " + remote.device()
                    + "\n配色 " + pal.get("accent") + " / " + pal.get("apricot")
                    + " · 通过线 " + effectiveLine() + " 分");
            if (hasErr) {
                syncCardError.setVisibility(View.VISIBLE);
                syncCardError.setText(lastSyncError + "\n下次同步会自动重试，不用手动处理");
            } else syncCardError.setVisibility(View.GONE);
        }
        if (meRemote != null)
            meRemote.setText("令牌 " + (getToken().isEmpty() ? "未填" : "已存本机")
                    + "    ·    只传文字和数字，不含录音");
        if (tokenRow != null)
            tokenRow.setText("GitHub 令牌     " + (getToken().isEmpty() ? "未填" : "已保存在本机"));
        if (lineValue != null) lineValue.setText(String.valueOf(passLine));
        for (int i = 0; i < sensSeg.length; i++) {
            if (sensSeg[i] == null) continue;
            boolean on = i == sensitivity;
            sensSeg[i].setTextColor(on ? Ui.WHITE : Ui.QUIET);
            ((GradientDrawable) sensSeg[i].getBackground()).setColor(on ? Ui.ACCENT : Ui.HAZE);
        }
        bindSwitches();   // 回填状态并重新挂监听器
    }

    // ── 练习：渲染一句 ──────────────────────────────────────────
    private void renderCard() {
        if (cards.isEmpty()) {
            kindChip.setText("语料");
            sentence.setText("语料还没装好");
            whyText.setText("去「语料」页看看，或者到「我的」点一次同步");
            sourceText.setText("联网后会自动拉最新卡组，离线也有内置 60 句");
            return;
        }
        JSONObject c = cards.get(Math.min(idx, cards.size() - 1));
        String text = c.optString("text", "");
        kindChip.setText(c.optString("kind", "语料").replace('·', ' '));
        int chars = text.length();
        int sp = chars <= 20 ? 30 : (chars <= 38 ? 27 : (chars <= 58 ? 24 : 21));
        if (big) sp += 3;
        sentence.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        sentence.setText("「" + text + "」");     // 完整显示，不截断、不加省略号
        whyText.setText("这句好在哪  " + c.optString("why", ""));
        sourceText.setText("出处  " + c.optString("source", ""));
        String practice = c.optString("practice", "");
        if (practice.isEmpty()) {
            String k = c.optString("kind", "");
            if (k.contains("幽默") || k.contains("接梗")) practice = "接得住、不冷场";
            else if (k.contains("守边界") || k.contains("高情商")) practice = "拒绝得体，不硬扛也不甩锅";
            else if (k.contains("化解")) practice = "把僵住的话接回来";
            else if (k.contains("职场")) practice = "把话说清楚又不刺人";
            else if (k.contains("关系")) practice = "把在意说出口";
            else practice = "把一句话说得顺、说得稳";
        }
        practiceHint.setText("这一句练的是  " + practice);
        verdictChip.setVisibility(View.GONE);
        ruler.setBackgroundColor(Ui.HAZE);
        wave.setLive(false);
        wave.setVisibility(View.GONE);            // 静默态不留空胶囊
        waveHint.setTypeface(Typeface.DEFAULT);
        waveHint.setText("点一下开始，说完再点一下结束");
        practiceStatus.setText("照着上面这句，读出来");
        resultRow.setVisibility(View.GONE);
        setMain("开始读", Ui.ACCENT, Ui.WHITE, true);   // 五态之一：待读
        setToolsEnabled(true);
        toolFav.setText(fav.contains(c.optString("id")) ? "已收藏" : "收藏");
        st = ST_IDLE;
        updateHead();
    }

    /** 录音中把工具行整体禁用并降到 38%，避免误触打断这一遍。 */
    private void setToolsEnabled(boolean on) {
        if (toolsRow == null) return;
        toolsRow.setAlpha(on ? 1f : 0.38f);
        for (int i = 0; i < toolsRow.getChildCount(); i++)
            toolsRow.getChildAt(i).setEnabled(on);
    }

    private void updateHead() {
        if (streakChip != null)
            streakChip.setText(passed.size() + " / " + cards.size() + "   连过 " + streak + " 天");
        renderMe();
    }

    // ── 点击说：点一下开始，说完再点一下 ────────────────────────
    private void onRecordTap() {
        if (st == ST_SCORING) return;                       // 判定中不可重复点
        if (st == ST_REC) { stopAndScore(); return; }       // 读完再点一下 = 收尾
        if (st == ST_RESULT) {                              // 同一按钮、同一位置换词
            if (lastResult != null && lastResult.pass) { nextCard(); log.event("CARD_NEXT"); }
            else { renderCard(); log.event("RETRY"); }
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            practiceStatus.setText("没给麦克风权限，去设置里开一下");
            return;
        }
        if (cards.isEmpty()) { practiceStatus.setText("语料还没装好，等一下"); return; }
        JSONObject c = cards.get(Math.min(idx, cards.size() - 1));
        int maxSec = 12;                                    // 评审：12 秒自动收尾
        capture = new AudioCapture();
        capture.setLevelListener((rms, ms) -> ui.post(() -> wave.push(rms)));
        capture.setAutoStopListener(reason -> ui.post(() -> {
            if (st == ST_REC) {
                appendLog("录音自动结束（" + reason + "），已自动算分");
                stopAndScore();
            }
        }));
        if (!capture.start(maxSec)) {
            practiceStatus.setText("麦克风没起来，再点一次试试");
            log.event("ERROR", "AudioRecord init"); return;
        }
        st = ST_REC; recStart = System.currentTimeMillis(); attemptNo++;
        wave.setLive(true);
        wave.setVisibility(View.VISIBLE);
        ruler.setBackgroundColor(Ui.APRICOT);               // 进度条转警示色
        setMain("读完了", Ui.APRICOT, Ui.WHITE, true);       // 按钮说真话：现在点=结束
        waveHint.setTypeface(Typeface.MONOSPACE);
        waveHint.setText("00:00  正在听，读完再点一下");
        practiceStatus.setText("不用一直按着，说完再点一下就行");
        verdictChip.setVisibility(View.GONE);
        setToolsEnabled(false);
        ui.post(ticker); ui.post(pulse);
        log.event("REC_START", "card=" + c.optString("id") + " attempt=" + attemptNo);
    }

    private void stopAndScore() {
        if (capture == null) return;
        st = ST_SCORING;
        ui.removeCallbacks(ticker); ui.removeCallbacks(pulse);
        recBtn.setAlpha(1f);
        final short[] pcm = capture.pcm();
        final int samples = capture.samples();
        final int elapsed = capture.elapsedMs();
        capture.stop(); capture = null;
        wave.setLive(false);
        ruler.setBackgroundColor(Ui.HAZE);
        setMain("正在判…", Ui.HAZE, Ui.QUIET, false);       // 五态之一：判定中
        waveHint.setTypeface(Typeface.MONOSPACE);
        waveHint.setText(String.format(Locale.CHINA, "%02d:%02d  我这一遍", elapsed / 60000, (elapsed / 1000) % 60));
        practiceStatus.setText("正在判，稍等一下");
        setToolsEnabled(true);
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
        lastResult = r;
        st = ST_RESULT;
        verdictChip.setText(r.pass ? "这句过了  " + r.score : "差一点  " + r.score);
        verdictChip.setTextColor(r.pass ? Ui.ACCENT : Ui.APRICOT);
        ((GradientDrawable) verdictChip.getBackground()).setColor(Ui.HAZE);
        verdictChip.setVisibility(View.VISIBLE);
        ruler.setBackgroundColor(r.pass ? Ui.ACCENT : Ui.APRICOT);
        // 单一主按钮、同一位置换词：过了给下一句，没过只给再读一遍
        setMain(r.pass ? "下一句" : "再读一遍",
                r.pass ? Ui.ACCENT : Ui.APRICOT, Ui.WHITE, true);
        resultRow.setVisibility(View.GONE);
        setToolsEnabled(true);
        // 结果态只给一句中文结论 + 一句「下次只改这一点」；四维数字折进「详情」
        String tip = r.tip + "  ·  四维分在「详情」里";
        String id = card.optString("id");
        int failN = fails.containsKey(id) ? fails.get(id) : 0;
        if (!r.pass && failN >= 2) tip = r.tip + "  ·  已卡 3 次，可以先点「示范」听一遍";
        practiceStatus.setText(tip);
        recBtn.performHapticFeedback(HapticFeedbackConstants.CONFIRM);

        scoreSum += r.score; scoreN++;
        if (r.pass) {
            passed.add(id); streak++;
            log.event("PASS", "card=" + id + " streak=" + streak);
            appendLog("这句过了  " + r.score + " 分");
        } else {
            streak = 0;
            fails.put(id, failN + 1);
            log.event("FAIL", "card=" + id + " score=" + r.score + " failN=" + (failN + 1));
            appendLog("差一点  " + r.score + " 分  " + r.tip);
        }
        save(); updateHead();
        syncCommands(false);   // 读完一句也顺手看看有没有新指令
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
                + "\n\n通过线 " + effectiveLine() + " 分\n判定 " + (r.pass ? "过了" : "没过")
                + "\n\n打分参数  " + ScoreEngine.CFG.toJson().toString().replace(",", "\n")
                + "\n\n原始指标  " + r.raw.toString().replace(",", "\n");
        new AlertDialog.Builder(this).setTitle("这一遍的详情")
            .setMessage(s).setPositiveButton("知道了", null).show();
    }

    private void speak() {
        if (!features.optBoolean("tts", true)) { toast("示范音已被远程关掉"); return; }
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

    // ── 远程公开配置 ────────────────────────────────────────────
    private void syncConfig() {
        new Thread(() -> {
            JSONObject cfg = remote.fetchConfigSync();
            if (cfg == null) { ui.post(() -> appendLog("远程配置没拉到，用本机默认")); return; }
            ui.post(() -> applyConfig(cfg));
        }).start();
    }

    private void applyConfig(JSONObject cfg) {
        try {
            configVersion = cfg.optInt("version", 0);
            // 1) 配色（B6：setDark 已在 onCreate 做过，这里覆盖；sig 变了才重建一次）
            JSONObject pal = cfg.optJSONObject("palette");
            String sig = pal == null ? "" : pal.toString();
            String savedSig = prefs.getString(KEY_PALETTE_SIG, "");
            // manual = 调试指令 SET_PALETTE 定的色，公开配置不许冲掉
            boolean locked = "manual".equals(savedSig);
            if (!locked && pal != null && !sig.equals(savedSig)) {
                prefs.edit().putString(KEY_PALETTE_JSON, pal.toString())
                        .putString(KEY_PALETTE_SIG, sig).apply();
                Ui.applyRemotePalette(pal);
                recreate();       // 重建一次，界面直接用仓库里的新色
                return;
            }
            // 2) 打分模型
            ScoreEngine.CFG = ScoreEngine.Config.from(cfg.optJSONObject("score"));
            // 3) 功能开关
            JSONObject f = cfg.optJSONObject("features");
            if (f != null) {
                features = defaultFeatures();
                for (java.util.Iterator<String> it = f.keys(); it.hasNext(); ) {
                    String k = it.next(); features.put(k, f.opt(k));
                }
                prefs.edit().putString(KEY_FEATURES, features.toString()).apply();
                applyFeatures();
            }
            // 4) 临时注入语料
            JSONArray inj = cfg.optJSONArray("injectCards");
            prefs.edit().putString("remote_inject_cards",
                    inj == null ? "[]" : inj.toString()).apply();
            if (inj != null && inj.length() > 0) {
                List<JSONObject> base = new ArrayList<>();
                try (InputStream in = getAssets().open("drill_cards.json")) {
                    JSONArray arr = new JSONObject(readAll(in)).getJSONArray("cards");
                    for (int i = 0; i < arr.length(); i++) base.add(arr.getJSONObject(i));
                } catch (Exception ignored) { }
                cards.clear(); cards.addAll(base); mergeCustom(); applyInjectedCards();
            }
            // 5) 界面提示
            notice = cfg.optString("notice", "");
            prefs.edit().putString(KEY_NOTICE, notice).apply();
            applyNotice();
            renderCard(); renderLibrary(); renderMe();
            appendLog("远程配置 v" + configVersion + " 已应用（配色 / 打分 / 语料）");
        } catch (Exception e) { log.error("config_apply", e); }
    }

    private void applyNotice() {
        if (noticeText == null) return;
        if (notice.isEmpty()) noticeText.setVisibility(View.GONE);
        else { noticeText.setText(notice); noticeText.setVisibility(View.VISIBLE); }
    }

    private void applyFeatures() {
        // 工具键按远程开关显示/隐藏（不重建界面）
        if (toolFav == null) return;
        View parent = (View) toolFav.getParent();
        if (parent instanceof LinearLayout) {
            LinearLayout tools = (LinearLayout) parent;
            if (tools.getChildCount() == 4) {
                tools.getChildAt(0).setVisibility(features.optBoolean("tts", true) ? View.VISIBLE : View.GONE);
                tools.getChildAt(1).setVisibility(features.optBoolean("skip", true) ? View.VISIBLE : View.GONE);
                tools.getChildAt(2).setVisibility(features.optBoolean("fav", true) ? View.VISIBLE : View.GONE);
                tools.getChildAt(3).setVisibility(features.optBoolean("detail", true) ? View.VISIBLE : View.GONE);
            }
        }
    }

    // ── 远程调试指令 ────────────────────────────────────────────
    private void syncCommands(boolean force) {
        if (!force && System.currentTimeMillis() - lastCmdSync < 60000) return;
        lastCmdSync = System.currentTimeMillis();
        final String token = getToken();
        if (token.isEmpty()) return;
        new Thread(() -> {
            JSONArray cmds = remote.fetchCommandsSync(token);
            if (cmds.length() == 0) return;
            ui.post(() -> executeCommands(token, cmds));
        }).start();
    }

    private void executeCommands(String token, JSONArray cmds) {
        Set<String> done = remote.doneIds();
        executedCount = done.size();
        for (int i = 0; i < cmds.length(); i++) {
            JSONObject c = cmds.optJSONObject(i);
            if (c == null) continue;
            final String id = c.optString("id", "");
            final String action = c.optString("action", "");
            if (id.isEmpty()) continue;
            if (done.contains(id)) continue;
            if (!Remote.allowed(action)) {
                remote.ackAsync(token, id, action, false, "不在白名单里，已拒绝");
                remote.markDone(id);
                continue;
            }
            String detail;
            try { detail = runCommand(token, c, action); }
            catch (Exception e) { detail = "执行出错：" + e.getMessage(); log.error("cmd_" + action, e); }
            // 回执的 ok 必须反映真实结果；失败的不 markDone，下次同步再试
            boolean cmdOk = !Remote.looksFailed(detail);
            remote.ackAsync(token, id, action, cmdOk, detail);
            if (cmdOk) {
                remote.markDone(id);
                executedCount++;
                appendLog("执行指令 " + action + "（" + id + "）");
                if (!lastSyncError.isEmpty()) { lastSyncError = ""; renderMe(); }
            } else {
                String stamp = new java.text.SimpleDateFormat("HH:mm", Locale.US)
                        .format(new java.util.Date());
                lastSyncError = stamp + " " + action + " 没成功（" + detail + "）";
                appendLog("指令 " + action + " 没成功，下次同步会再试：" + detail);
                renderMe();
            }
        }
        renderMe();
    }

    private String runCommand(String token, JSONObject c, String action) throws Exception {
        JSONObject a = c.optJSONObject("args") == null ? new JSONObject() : c.getJSONObject("args");
        switch (action) {
            case "PING":
                return "版本 " + BuildConfig.VERSION_NAME + " · 页 " + page
                        + " · 当前卡 " + (cards.isEmpty() ? "无" : cards.get(Math.min(idx, cards.size()-1)).optString("id"))
                        + " · 卡组 " + cards.size() + " 句";
            case "SNAPSHOT": {
                String res = remote.snapshot(token, buildSnapshot());
                return "快照已写 " + res;
            }
            case "SET_LINE": {
                int v = a.optInt("value", passLine);
                if (v < 40 || v > 95) return "拒绝：分数线要在 40 到 95 之间";
                passLine = v; save(); renderMe();
                return "通过线改为 " + v + " 分（当前生效 " + effectiveLine() + "）";
            }
            case "SET_SENSITIVITY": {
                int v = a.optInt("value", sensitivity);
                if (v < 0 || v > 2) return "拒绝：灵敏度只能是 0/1/2";
                sensitivity = v; save(); renderMe();
                return "灵敏度改为 " + new String[]{"宽松", "标准", "严格"}[v];
            }
            case "SET_PALETTE": {
                JSONObject old = new JSONObject(prefs.getString(KEY_PALETTE_JSON, "{}"));
                for (java.util.Iterator<String> it = a.keys(); it.hasNext(); ) {
                    String k = it.next(); old.put(k, a.opt(k));
                }
                prefs.edit().putString(KEY_PALETTE_JSON, old.toString())
                        .putString(KEY_PALETTE_SIG, "manual").apply();
                Ui.applyRemotePalette(old);
                recreate();
                return "配色已覆盖 " + a.length() + " 个色值，界面已重绘";
            }
            case "SET_FEATURE": {
                for (java.util.Iterator<String> it = a.keys(); it.hasNext(); ) {
                    String k = it.next(); features.put(k, a.opt(k));
                }
                prefs.edit().putString(KEY_FEATURES, features.toString()).apply();
                applyFeatures(); renderMe();
                return "功能开关已更新：" + features;
            }
            case "SET_SCORE_PARAM": {
                ScoreEngine.CFG = ScoreEngine.Config.from(a);
                return "打分参数已改：" + ScoreEngine.CFG.toJson();
            }
            case "GOTO": {
                String target = a.optString("cardId", "");
                for (int i = 0; i < cards.size(); i++)
                    if (cards.get(i).optString("id").equals(target)) {
                        idx = i; attemptNo = 0; save(); renderCard();
                        switchPage(PAGE_PRACTICE);
                        return "已跳到 " + target + "（第 " + (i+1) + " 句）";
                    }
                return "没找到卡号 " + target;
            }
            case "INJECT": {
                String text = a.optString("text", "");
                if (text.length() < 4) return "拒绝：句子太短";
                JSONObject card = new JSONObject()
                    .put("id", "R-" + String.format(Locale.US, "%08x", text.hashCode()))
                    .put("text", text).put("kind", a.optString("kind", "远程注入"))
                    .put("why", "调试指令临时塞进来的").put("source", "中转仓 INJECT")
                    .put("chars", text.length())
                    .put("targetMs", Math.max(1600, text.length() * 140));
                JSONArray inj = new JSONArray(prefs.getString("remote_inject_cards", "[]"));
                inj.put(card);
                prefs.edit().putString("remote_inject_cards", inj.toString()).apply();
                applyInjectedCards(); renderLibrary(); renderMe();
                return "临时塞了一句，卡组现在 " + cards.size() + " 句（不写进公开仓）";
            }
            case "RELOAD_CARDS":
                loadCards(false); return "已触发重拉云端语料";
            case "RELOAD_CONFIG":
                syncConfig(); return "已触发重拉公开配置";
            case "UPLOAD_LOGS":
                doUpload(); return "已触发上传运行日志";
            case "SELF_TEST": {
                // 合成 3 秒「说—停—说」波形，本机跑一次打分，验证引擎没坏
                short[] pcm = new short[ScoreEngine.SR * 3];
                for (int i = 0; i < pcm.length; i++) {
                    int ms = i * 1000 / ScoreEngine.SR;
                    if (ms < 1100 || ms > 1600) {
                        pcm[i] = (short) (Math.sin(2 * Math.PI * 180 * i / ScoreEngine.SR) * 5000);
                    }
                }
                ScoreEngine.Result r = ScoreEngine.score(pcm, pcm.length, 2600, effectiveLine());
                return "自测完成：score=" + r.score + " pass=" + r.pass
                        + " 四维=" + r.completeness + "/" + r.fluency + "/" + r.clarity + "/" + r.prosody
                        + " 参数=" + ScoreEngine.CFG.toJson();
            }
            case "CLEAR_RECORDS":
                clearRecordsSilent(); return "本机记录已清空（令牌与语料保留）";
            case "RESET_PALETTE":
                prefs.edit().putString(KEY_PALETTE_JSON, "{}")
                        .putString(KEY_PALETTE_SIG, "").apply();
                Ui.applyRemotePalette(new JSONObject());
                recreate();
                return "已清掉指令配色，下次启动回到公开仓配置";
            case "DUMP_LAYOUT": {
                // v5 真机回执实测：指令跑在首帧布局之前，四块都是 0x0 @0,0。
                // 等到 View 真正有尺寸再写，否则排队到布局完成后执行。
                if (practiceRoot == null) return "练习页还没建好";
                if (practiceRoot.getWidth() <= 0 || practiceRoot.getHeight() <= 0) {
                    practiceRoot.post(() -> remote.layoutDump(token, dumpLayout()));
                    return "布局尚未完成，已排队到布局后写快照（不用重复下发）";
                }
                String res = remote.layoutDump(token, dumpLayout());
                return "布局坐标已写 " + res + " · "
                        + (practiceRoot instanceof PracticeLayout
                           ? ((PracticeLayout) practiceRoot).measuredSummary() : "");
            }
            case "SET_NOTICE":
                notice = a.optString("text", "");
                prefs.edit().putString(KEY_NOTICE, notice).apply();
                applyNotice();
                return "顶部提示已改为「" + notice + "」";
            default:
                return "未实现的动作";
        }
    }

    private JSONObject buildSnapshot() {
        try {
            JSONObject o = new JSONObject()
                .put("app", BuildConfig.VERSION_NAME)
                .put("vc", BuildConfig.VERSION_CODE)
                .put("api", android.os.Build.VERSION.SDK_INT)
                .put("device", android.os.Build.MANUFACTURER + "/" + android.os.Build.MODEL)
                .put("ts", System.currentTimeMillis())
                .put("page", page).put("state", st)
                .put("dark", dark).put("big", big)
                .put("passLine", passLine).put("effectiveLine", effectiveLine())
                .put("sensitivity", sensitivity)
                .put("cards", cards.size()).put("passed", passed.size())
                .put("streak", streak).put("fav", fav.size())
                .put("scoreAvg", scoreN == 0 ? 0 : Math.round((float) scoreSum / scoreN))
                .put("scoreN", scoreN)
                .put("pendingLogs", log.pendingCount())
                .put("executedCommands", executedCount)
                .put("configVersion", configVersion)
                .put("notice", notice)
                .put("features", features)
                .put("scoreConfig", ScoreEngine.CFG.toJson())
                .put("palette", new JSONObject(Ui.currentPalette()))
                .put("currentCard", cards.isEmpty() ? "" : cards.get(Math.min(idx, cards.size()-1)).optString("id"))
                .put("recentLog", recentLogText(20));
            return o;
        } catch (Exception e) { log.error("snapshot", e); return new JSONObject(); }
    }

    private String recentLogText(int maxLines) {
        try {
            File f = new File(getFilesDir(), "local.jsonl");
            if (!f.exists()) return "";
            java.util.List<String> lines = new ArrayList<>();
            java.io.BufferedReader b = new java.io.BufferedReader(new java.io.FileReader(f));
            String l; while ((l = b.readLine()) != null) lines.add(l);
            b.close();
            StringBuilder s = new StringBuilder();
            for (int i = Math.max(0, lines.size() - maxLines); i < lines.size(); i++)
                s.append(lines.get(i)).append('\n');
            return s.toString();
        } catch (Exception e) { return ""; }
    }

    // ── 日志上传 ────────────────────────────────────────────────
    private void doUpload() {
        if (getToken().isEmpty()) { askToken(); return; }
        meStatus.setText("上传中，只传文字和数字");
        final String t = getToken();
        new Thread(() -> {
            String res = log.upload(t);
            ui.post(() -> {
                meStatus.setText(res); appendLog(res); toast(res); refreshStatus();
                syncCommands(false);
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
            .setMessage("只用来把学习记录、运行日志和调试回执传到你的私密中转仓。声音绝不上传。存在本机，填一次即可。")
            .setView(in)
            .setPositiveButton("保存", (d, w) -> {
                String v = in.getText().toString().trim();
                if (v.isEmpty()) { toast("令牌不能为空"); return; }
                prefs.edit().putString(KEY_TOKEN, v).apply();
                refreshStatus(); appendLog("令牌已存到本机"); renderMe();
                syncCommands(true);
            })
            .setNegativeButton("以后再说", null).show();
    }

    private int effectiveLine() {
        int v = passLine + (sensitivity == 0 ? -5 : (sensitivity == 2 ? 5 : 0));
        return Math.max(40, Math.min(95, v));
    }

    private void clearRecords() {
        new AlertDialog.Builder(this).setTitle("清除本机记录")
            .setMessage("练习记录和收藏会从这台设备删除，无法恢复。令牌和语料保留。")
            .setPositiveButton("清掉", (d, w) -> { clearRecordsSilent(); recreate(); })
            .setNegativeButton("不清", null).show();
    }

    /** 远程 CLEAR_RECORDS 用：静默执行，不弹确认框。 */
    private void clearRecordsSilent() {
        passed.clear(); fav.clear(); fails.clear();
        idx = 0; streak = 0; scoreSum = 0; scoreN = 0; attemptNo = 0;
        save();
        new File(getFilesDir(), "local.jsonl").delete();
        new File(getFilesDir(), "sent.idx").delete();
        appendLog("远程指令清掉了本机记录");
    }

    private void showAbout() {
        new AlertDialog.Builder(this).setTitle("关于")
            .setMessage("开口练习 跟读 v6\n版本 " + BuildConfig.VERSION_NAME
                    + "\n包名 " + BuildConfig.APPLICATION_ID
                    + "\n\n一句人写的好话，读出来，本机打分。点一下开始，说完再点一下。"
                    + "\n声音只在内存里算完就丢，不落盘、不上传。"
                    + "\n\n配色、语料、打分模型来自公开仓 app_config.json；"
                    + "调试指令与诊断快照走私密中转仓。改仓库就能调，不用重装。")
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
        page = prefs.getInt(KEY_PAGE, PAGE_PRACTICE);       // B4
        scoreSum = prefs.getInt(KEY_SCORE_SUM, 0);
        scoreN = prefs.getInt(KEY_SCORE_N, 0);
        notice = prefs.getString(KEY_NOTICE, "");
        try { features = new JSONObject(prefs.getString(KEY_FEATURES, defaultFeatures().toString())); }
        catch (Exception e) { features = defaultFeatures(); }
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
            if (kv.length == 2) try { fails.put(kv[0], Integer.parseInt(kv[1])); }
            catch (Exception ignored) { }
        }
        executedCount = remote == null ? 0 : remote.doneIds().size();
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

    private void setMain(String label, int bg, int fg, boolean enabled) {
        recBtn.setText(label);
        recBtn.setEnabled(enabled);
        recBtn.setTextColor(fg);
        ((GradientDrawable) recBtn.getBackground()).setColor(bg);
    }

    private int dp(int v) { return Ui.dp(this, v); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private static String readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[8192]; int n;
        while ((n = in.read(b)) > 0) o.write(b, 0, n);
        if (in != null) in.close();
        return o.toString("UTF-8");
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req != REQ_MIC) return;
        boolean ok = res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED;
        practiceStatus.setText(ok ? "可以开始读了，点一下就行" : "没给麦克风权限，去设置里开一下");
        log.event(ok ? "MIC_OK" : "MIC_DENIED");
    }

    @Override protected void onDestroy() {
        ui.removeCallbacks(ticker); ui.removeCallbacks(pulse);
        if (st == ST_REC && capture != null) { capture.stop(); capture = null; }
        if (tts != null) { tts.stop(); tts.shutdown(); }
        log.event("APP_STOP");
        super.onDestroy();
    }
}
