package com.yuanbao.speechcoach;

// 开口练习 · 跟读（v2）
// 形态：给我一句精品语料 → 我读出来 → APP 本地算分 → 过就下一句，不过卡住重读。
// 音频只在内存里，不落盘、不上传。传到 GitHub 的只有「学习记录 + 运行日志」。
// 界面参照商用离线跟读 App（SpeakScore / Fluent / 驰声）：语料大卡、实时电平条、
// 环形分数盘、四维分项、绿/黄/红分档、连过计数、下一题/再试一次双态。

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class MainActivity extends Activity {

    private static final String CARDS_URL =
        "https://raw.githubusercontent.com/zjh1934/speech-coach-app/main/drill_cards.json";
    private static final String PREFS = "drill_prefs";
    private static final String KEY_TOKEN = "gh_token";
    private static final String KEY_IDX = "card_idx";
    private static final String KEY_PASSED = "passed_ids";
    private static final String KEY_STREAK = "streak";
    private static final int REQ_MIC = 1;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<JSONObject> cards = new ArrayList<>();
    private final Set<String> passed = new HashSet<>();
    private SharedPreferences prefs;
    private DrillLog log;
    private AudioCapture capture;

    private int idx = 0, streak = 0, attemptNo = 0, passLine = 70;
    private boolean recording = false, whyOpen = false;
    private long recStart;

    // ── UI ────────────────────────────────────────────────────
    private TextView headInfo, kindChip, cardText, whyText, targetText, recHint, timerText;
    private TextView verdictText, tipText, statusText, logText, streakText;
    private ProgressBar progress;
    private WaveView wave;
    private ScoreRingView ring;
    private LinearLayout resultPanel, barsBox, nextBox;
    private Button recBtn, nextBtn, retryBtn, uploadBtn, tokenBtn, whyBtn;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (!recording) return;
            int s = (int) ((System.currentTimeMillis() - recStart) / 1000);
            timerText.setText("● 录音中  " + s + " 秒 · 再点一下结束");
            ui.postDelayed(this, 500);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        log = new DrillLog(this);
        restore();
        buildUi();
        log.event("APP_START");
        if (getToken().isEmpty()) askToken(); else refreshStatus();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        loadCards(true);
        loadCards(false);   // 异步拉云端最新语料（我维护后 push 即生效）
        renderCard();
    }

    // ── 界面构建 ───────────────────────────────────────────────
    private void buildUi() {
        LinearLayout root = box(LinearLayout.VERTICAL, 0xFFF4F6F8);
        root.setPadding(dp(18), dp(24), dp(18), dp(28));

        TextView title = text("开口练习 · 跟读", 23, 0xFF16202B, true);
        root.addView(title);
        headInfo = text("语料加载中…", 12, 0xFF8A94A2, false);
        headInfo.setPadding(0, dp(4), 0, dp(12));
        root.addView(headInfo);

        // 今日进度条 + 连过
        LinearLayout meta = box(LinearLayout.HORIZONTAL, 0);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100); progress.setProgress(0);
        meta.addView(progress, new LinearLayout.LayoutParams(0, dp(8), 1f));
        streakText = text("连过 0", 12, 0xFFE07A1F, true);
        streakText.setPadding(dp(12), 0, 0, 0);
        meta.addView(streakText);
        root.addView(meta, new LinearLayout.LayoutParams(-1, -2));

        // 语料大卡（商用 App 的「评测前」态）
        LinearLayout card = box(LinearLayout.VERTICAL, 0xFFFFFFFF);
        GradientDrawable cd = (GradientDrawable) card.getBackground();
        cd.setCornerRadius(dp(20)); cd.setColor(0xFFFFFFFF);
        card.setPadding(dp(20), dp(20), dp(20), dp(18));
        card.setElevation(dp(3));
        kindChip = text("高情商", 11, 0xFF2E7D62, true);
        kindChip.setPadding(dp(10), dp(5), dp(10), dp(5));
        GradientDrawable kd = new GradientDrawable(); kd.setColor(0xFFE3F4EC); kd.setCornerRadius(dp(20));
        kindChip.setBackground(kd);
        card.addView(kindChip, new LinearLayout.LayoutParams(-2, -2));
        cardText = text("正在装载语料…", 23, 0xFF16202B, true);
        cardText.setPadding(0, dp(16), 0, dp(8));
        cardText.setLineSpacing(dp(6), 1f);
        card.addView(cardText);
        whyText = text("", 13, 0xFF6B7684, false);
        whyText.setVisibility(View.GONE);
        card.addView(whyText);
        whyBtn = smallBtn("这句好在哪 ▾");
        whyBtn.setOnClickListener(v -> {
            whyOpen = !whyOpen;
            whyText.setVisibility(whyOpen ? View.VISIBLE : View.GONE);
            whyBtn.setText(whyOpen ? "收起 ▴" : "这句好在哪 ▾");
        });
        card.addView(whyBtn, new LinearLayout.LayoutParams(-2, -2));
        targetText = text("", 12, 0xFF9AA3AE, false);
        targetText.setPadding(0, dp(10), 0, 0);
        card.addView(targetText);
        root.addView(card, new LinearLayout.LayoutParams(-1, -2));

        // 实时电平条
        wave = new WaveView(this);
        root.addView(wave, new LinearLayout.LayoutParams(-1, dp(64)));
        recHint = text("照着上面这句，读出来", 13, 0xFF6B7684, false);
        recHint.setGravity(Gravity.CENTER); recHint.setPadding(0, dp(8), 0, dp(6));
        root.addView(recHint);

        // 大录音按钮
        recBtn = new Button(this);
        recBtn.setText("●  开始跟读"); recBtn.setTextSize(18); recBtn.setAllCaps(false);
        recBtn.setTextColor(0xFFFFFFFF);
        GradientDrawable rb = new GradientDrawable(); rb.setColor(0xFF2E9E6B); rb.setCornerRadius(dp(34));
        recBtn.setBackground(rb);
        root.addView(recBtn, new LinearLayout.LayoutParams(-1, dp(66)));
        recBtn.setOnClickListener(v -> onRecordTap());
        timerText = text("", 12, 0xFF8A94A2, false);
        timerText.setGravity(Gravity.CENTER); timerText.setPadding(0, dp(8), 0, dp(4));
        root.addView(timerText);

        // 结果面板（「评测后」态）
        resultPanel = box(LinearLayout.VERTICAL, 0xFFFFFFFF);
        GradientDrawable rd = (GradientDrawable) resultPanel.getBackground();
        rd.setCornerRadius(dp(20)); rd.setColor(0xFFFFFFFF);
        resultPanel.setPadding(dp(18), dp(18), dp(18), dp(18));
        resultPanel.setElevation(dp(3));
        resultPanel.setVisibility(View.GONE);

        LinearLayout top = box(LinearLayout.HORIZONTAL, 0);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ring = new ScoreRingView(this);
        top.addView(ring, new LinearLayout.LayoutParams(dp(112), dp(112)));
        LinearLayout rt = box(LinearLayout.VERTICAL, 0);
        verdictText = text("", 20, 0xFF2E9E6B, true); rt.addView(verdictText);
        tipText = text("", 13, 0xFF6B7684, false); tipText.setPadding(0, dp(6), 0, 0); rt.addView(tipText);
        top.addView(rt, new LinearLayout.LayoutParams(0, -2, 1f));
        resultPanel.addView(top);

        barsBox = box(LinearLayout.VERTICAL, 0);
        barsBox.setPadding(0, dp(14), 0, 0);
        resultPanel.addView(barsBox);

        nextBox = box(LinearLayout.HORIZONTAL, 0);
        nextBox.setPadding(0, dp(14), 0, 0);
        retryBtn = bigBtn("再读一遍", 0xFFE9EDF1, 0xFF3A4552);
        nextBtn = bigBtn("下一句 →", 0xFF2E9E6B, 0xFFFFFFFF);
        nextBox.addView(retryBtn, new LinearLayout.LayoutParams(0, dp(52), 1f));
        nextBox.addView(nextBtn, new LinearLayout.LayoutParams(0, dp(52), 1f));
        resultPanel.addView(nextBox);
        retryBtn.setOnClickListener(v -> { resultPanel.setVisibility(View.GONE); wave.setLive(false); });
        nextBtn.setOnClickListener(v -> {
            idx = (idx + 1) % Math.max(cards.size(), 1);
            attemptNo = 0; save(); resultPanel.setVisibility(View.GONE);
            wave.setLive(false); renderCard(); log.event("CARD_NEXT", "idx=" + idx);
        });
        root.addView(resultPanel, new LinearLayout.LayoutParams(-1, -2));

        // 底部：日志 / 令牌 / 状态
        LinearLayout foot = box(LinearLayout.HORIZONTAL, 0);
        uploadBtn = smallBtn("↑ 上传运行日志");
        tokenBtn = smallBtn("重填令牌");
        foot.addView(uploadBtn); foot.addView(tokenBtn);
        root.addView(foot);
        uploadBtn.setOnClickListener(v -> doUpload());
        tokenBtn.setOnClickListener(v -> askToken());

        statusText = text("", 12, 0xFF8A94A2, false);
        statusText.setPadding(0, dp(10), 0, 0);
        root.addView(statusText);
        logText = text("", 11, 0xFF9AA3AE, false);
        logText.setPadding(0, dp(6), 0, 0);
        root.addView(logText);

        ScrollView sv = new ScrollView(this); sv.addView(root);
        setContentView(sv);
    }

    // ── 语料 ──────────────────────────────────────────────────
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
                if (b == null) { appendLog("语料云端拉取失败，用内置卡组（离线可用）"); return; }
                try { parseCards(b); appendLog("语料已更新到最新（" + cards.size() + " 句）"); renderCard(); }
                catch (Exception e) { log.error("cards_parse", e); }
            });
        }).start();
    }

    private void parseCards(String body) throws Exception {
        JSONObject root = new JSONObject(body);
        passLine = root.optInt("passScore", 70);
        JSONArray arr = root.getJSONArray("cards");
        List<JSONObject> tmp = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) tmp.add(arr.getJSONObject(i));
        if (tmp.isEmpty()) throw new Exception("empty cards");
        cards.clear(); cards.addAll(tmp);
        if (idx >= cards.size()) idx = 0;
        updateHead();
    }

    private void renderCard() {
        if (cards.isEmpty()) return;
        JSONObject c = cards.get(Math.min(idx, cards.size() - 1));
        kindChip.setText(c.optString("kind", "语料"));
        cardText.setText(c.optString("text", ""));
        whyText.setText(c.optString("why", "") + "\n出处：" + c.optString("source", ""));
        targetText.setText("第 " + (idx + 1) + " / " + cards.size() + " 句 · "
                + c.optInt("chars") + " 字 · 目标约 " + (c.optInt("targetMs") / 1000) + " 秒"
                + (passed.contains(c.optString("id")) ? " · 已过 ✓" : ""));
        recHint.setText("照着上面这句，读出来");
        timerText.setText("");
        resultPanel.setVisibility(View.GONE);
        wave.setLive(false);
        updateHead();
    }

    private void updateHead() {
        headInfo.setText("今日 " + passed.size() + " / " + Math.max(cards.size(), 1)
                + " 句已过 · 过 " + passLine + " 分才解锁下一句");
        progress.setProgress(cards.isEmpty() ? 0 : passed.size() * 100 / cards.size());
        streakText.setText("🔥 连过 " + streak);
        refreshStatus();
    }

    // ── 录音 → 本地打分 → 过/不过 ────────────────────────────────
    private void onRecordTap() {
        if (recording) { stopAndScore(); return; }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            toast("先给麦克风权限"); return;
        }
        if (cards.isEmpty()) { toast("语料还没装好"); return; }
        JSONObject c = cards.get(Math.min(idx, cards.size() - 1));
        int maxSec = Math.min(20, Math.max(4, c.optInt("targetMs") / 1000 + 5));
        capture = new AudioCapture();
        capture.setLevelListener((rms, ms) -> ui.post(() -> wave.push(rms)));
        if (!capture.start(maxSec)) { toast("麦克风启动失败"); log.event("ERROR", "AudioRecord init"); return; }
        recording = true; recStart = System.currentTimeMillis(); attemptNo++;
        wave.setLive(true);
        recBtn.setText("■  停止并打分"); recBtn.setTextColor(0xFFFFFFFF);
        GradientDrawable rb = (GradientDrawable) recBtn.getBackground(); rb.setColor(0xFFE5484D);
        resultPanel.setVisibility(View.GONE);
        timerText.setText("● 录音中  0 秒 · 再点一下结束");
        ui.post(ticker);
        log.event("REC_START", "card=" + c.optString("id") + " attempt=" + attemptNo);
    }

    private void stopAndScore() {
        recording = false; ui.removeCallbacks(ticker);
        final short[] pcm = capture.pcm(); final int samples = capture.samples();
        final int elapsed = capture.elapsedMs(); capture.stop(); capture = null;
        wave.setLive(false);
        recBtn.setText("●  开始跟读");
        GradientDrawable rb = (GradientDrawable) recBtn.getBackground(); rb.setColor(0xFF2E9E6B);
        timerText.setText("正在本地算分…");
        log.event("REC_STOP", "samples=" + samples + " ms=" + elapsed);
        final JSONObject card = cards.get(Math.min(idx, cards.size() - 1));
        final long t0 = System.currentTimeMillis();
        new Thread(() -> {
            ScoreEngine.Result r;
            try { r = ScoreEngine.score(pcm, samples, card.optInt("targetMs"), passLine); }
            catch (Throwable e) {
                log.error("score", e);
                ui.post(() -> { timerText.setText("算分出错，已记日志"); toast("算分出错，日志里留了栈"); });
                return;
            }
            log.event("SCORE_DONE", "ms=" + (System.currentTimeMillis() - t0) + " score=" + r.score);
            log.attempt(card, r, attemptNo, elapsed);
            ui.post(() -> showResult(card, r));
        }).start();
    }

    private void showResult(JSONObject card, ScoreEngine.Result r) {
        resultPanel.setVisibility(View.VISIBLE);
        String color = r.score >= 80 ? "#2E9E6B" : (r.score >= 60 ? "#F5A524" : "#E5484D");
        ring.set(r.score, color);
        verdictText.setText(r.pass ? "通过 ✓" : (r.score >= 60 ? "差一点 · 卡住" : "没过 · 卡住"));
        verdictText.setTextColor(Color.parseColor(color));
        tipText.setText(r.tip);
        barsBox.removeAllViews();
        barRow("完整度", r.completeness); barRow("流畅度", r.fluency);
        barRow("清晰度", r.clarity); barRow("韵律", r.prosody);
        retryBtn.setVisibility(View.VISIBLE);
        nextBtn.setVisibility(r.pass ? View.VISIBLE : View.GONE);   // 不过就卡住，不给下一句
        timerText.setText(r.pass ? "过了，点「下一句」继续" : "再读一遍，过 " + passLine + " 分才走");
        if (r.pass) {
            passed.add(card.optString("id")); streak++;
            log.event("PASS", "card=" + card.optString("id") + " streak=" + streak);
        } else {
            streak = 0;
            log.event("FAIL", "card=" + card.optString("id") + " score=" + r.score);
        }
        save(); updateHead();
        appendLog((r.pass ? "通过 " : "未过 ") + r.score + " 分 · " + card.optString("id"));
    }

    private void barRow(String label, int v) {
        LinearLayout row = box(LinearLayout.HORIZONTAL, 0);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView l = text(label, 12, 0xFF6B7684, false);
        row.addView(l, new LinearLayout.LayoutParams(dp(58), -2));
        LinearLayout track = box(LinearLayout.HORIZONTAL, 0xFFEDF0F3);
        View fill = new View(this);
        GradientDrawable fd = new GradientDrawable();
        fd.setColor(v >= 80 ? 0xFF2E9E6B : (v >= 60 ? 0xFFF5A524 : 0xFFE5484D));
        fd.setCornerRadius(dp(6)); fill.setBackground(fd);
        track.addView(fill, new LinearLayout.LayoutParams(0, dp(9), Math.max(v, 1)));
        track.addView(new View(this), new LinearLayout.LayoutParams(0, dp(9), Math.max(100 - v, 1)));
        row.addView(track, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView n = text(String.valueOf(v), 12, 0xFF3A4552, true);
        n.setGravity(Gravity.END);
        row.addView(n, new LinearLayout.LayoutParams(dp(30), -2));
        barsBox.addView(row, new LinearLayout.LayoutParams(-1, -2));
        barsBox.addView(new View(this), new LinearLayout.LayoutParams(-1, dp(6)));
    }

    // ── 日志上传（手动；只有数字，没有音频）─────────────────────
    private void doUpload() {
        if (getToken().isEmpty()) { askToken(); return; }
        statusText.setText("上传中…（只传日志，不传音频）");
        final String t = getToken();
        new Thread(() -> {
            String res = log.upload(t);
            ui.post(() -> { statusText.setText(res); appendLog(res); toast(res); updateHead(); });
        }).start();
    }

    // ── 令牌 / 进度 / 小工具 ───────────────────────────────────
    private String getToken() { return prefs.getString(KEY_TOKEN, "").trim(); }

    private void askToken() {
        EditText in = new EditText(this);
        in.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        in.setHint("ghp_ 开头的 PAT"); in.setText(getToken());
        new AlertDialog.Builder(this)
            .setTitle("首次设置 · GitHub 令牌")
            .setMessage("只用来把「学习记录 + 运行日志」传到你的私密日志仓。音频绝不上传。存在本机，填一次即可；公开软件仓里没有任何令牌。")
            .setView(in)
            .setPositiveButton("保存", (d, w) -> {
                String v = in.getText().toString().trim();
                if (v.isEmpty()) { toast("令牌不能为空"); return; }
                prefs.edit().putString(KEY_TOKEN, v).apply();
                refreshStatus(); appendLog("令牌已保存到本机");
            })
            .setNegativeButton("取消", null).show();
    }

    private void refreshStatus() {
        int n = log.pendingCount();
        if (uploadBtn != null) uploadBtn.setText("↑ 上传运行日志" + (n > 0 ? "（" + n + " 条）" : ""));
        if (statusText != null && statusText.getText().length() == 0)
            statusText.setText("状态：就绪 · 音频只在本机算分 · 日志手动提交");
    }

    private void restore() {
        idx = prefs.getInt(KEY_IDX, 0); streak = prefs.getInt(KEY_STREAK, 0);
        String s = prefs.getString(KEY_PASSED, "");
        passed.clear();
        if (!s.isEmpty()) for (String x : s.split(",")) if (!x.isEmpty()) passed.add(x);
    }

    private void save() {
        StringBuilder b = new StringBuilder();
        for (String p : passed) { if (b.length() > 0) b.append(','); b.append(p); }
        prefs.edit().putInt(KEY_IDX, idx).putInt(KEY_STREAK, streak).putString(KEY_PASSED, b.toString()).apply();
    }

    private void appendLog(String s) {
        String old = logText.getText().toString();
        String t = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(new java.util.Date());
        logText.setText(t + "  " + s + (old.isEmpty() ? "" : "\n" + old));
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private LinearLayout box(int orient, int color) {
        LinearLayout l = new LinearLayout(this); l.setOrientation(orient);
        GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(16));
        l.setBackground(g);
        return l;
    }

    private TextView text(String s, int size, int color, boolean bold) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color);
        t.getPaint().setFakeBoldText(bold); return t;
    }

    private Button smallBtn(String s) {
        Button b = new Button(this); b.setText(s); b.setTextSize(11); b.setAllCaps(false);
        GradientDrawable g = new GradientDrawable(); g.setColor(0xFFE9EDF1); g.setCornerRadius(dp(14));
        b.setBackground(g); b.setTextColor(0xFF3A4552);
        return b;
    }

    private Button bigBtn(String s, int bg, int fg) {
        Button b = new Button(this); b.setText(s); b.setTextSize(16); b.setAllCaps(false);
        GradientDrawable g = new GradientDrawable(); g.setColor(bg); g.setCornerRadius(dp(16));
        b.setBackground(g); b.setTextColor(fg);
        return b;
    }

    private static String readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[8192]; int n;
        while ((n = in.read(b)) > 0) o.write(b, 0, n);
        in.close(); return o.toString("UTF-8");
    }

    @Override protected void onDestroy() {
        ui.removeCallbacks(ticker);
        if (recording && capture != null) { capture.stop(); capture = null; }
        log.event("APP_STOP");
        super.onDestroy();
    }
}
