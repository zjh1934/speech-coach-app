package com.yuanbao.speechcoach;

// 基于现成开源录音 App（treynetcodes/Audio-Recorder-App，MediaRecorder + 权限处理）
// 与 GitHub Contents API 官方上传模式微调而成。详见仓库 README「代码来源与改动」。
// 交互只有两步：录音 → 交题。令牌只在首次打开时填一次，存在本机私有 SharedPreferences。

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    // ── 预设：中转仓、题库、文件名协议都固定，用户不用填空 ─────────────────
    private static final String RELAY_OWNER = "zjh1934";
    private static final String RELAY_REPO = "speech-coach-relay";   // 私密仓
    private static final String BRANCH = "main";
    private static final String ANSWERS_DIR = "answers";
    private static final String QUESTIONS_URL =
            "https://raw.githubusercontent.com/zjh1934/speech-coach-app/main/questions.json";
    private static final String PREFS = "speech_coach_prefs";
    private static final String KEY_TOKEN = "gh_token";
    private static final long MAX_RECORD_MS = 90_000L;
    private static final int REQ_MIC = 1;

    // 题库拉不到时的兜底（与软件仓库 questions.json / 腾讯文档今日题一致）
    private static final String[][] DEFAULT_QUESTIONS = {
            {"Q-516cce425b", "A 带梗社交", "对方说「最好的社交，是你抛梗、我接梗」。开口接一句：接得住、不装懂、不尬吹，顺手把话往前推。"},
            {"Q-2728867dcd", "B 阴阳怪气", "同事阴阳你「就你事多」。开口回应：先接住对方，再把立场守住，不上升不对骂。"},
            {"Q-efa21116b5", "C 被冷落", "发言被无视、群聊没人理。开口把这一下化解掉：坦然、有趣，别解释别翻脸。"},
            {"Q-d76c598272", "D 2026热点评述", "「幸福者退让」被质疑像受害者有罪论。开口讲 45 秒：第一句给结论，中间一层反转，最后收住。"},
    };

    private SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<String[]> questions = new ArrayList<>();
    private ArrayAdapter<String> qAdapter;

    private TextView statusView, promptView, timerView, logView;
    private Spinner qSpinner;
    private Button recBtn, submitBtn;

    private MediaRecorder recorder;
    private File currentFile;
    private long recordStart;
    private boolean recording;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (!recording) return;
            long s = (System.currentTimeMillis() - recordStart) / 1000;
            timerView.setText("录音中  " + s + " 秒 / 最长 90 秒");
            if (System.currentTimeMillis() - recordStart >= MAX_RECORD_MS) stopRecording();
            else ui.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        buildUi();
        if (getToken().isEmpty()) askToken();
        else refreshStatus();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        loadQuestions();
    }

    // ── 界面：竖屏、大按钮、只有「录音」和「交题」两个主操作 ──────────────
    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFF7F8FA);
        int pad = dp(20);
        root.setPadding(pad, dp(28), pad, pad);

        TextView title = new TextView(this);
        title.setText("开口练习 · 交题");
        title.setTextSize(24);
        title.setTextColor(0xFF1A1A1A);
        title.getPaint().setFakeBoldText(true);
        root.addView(title);

        statusView = new TextView(this);
        statusView.setTextSize(13);
        statusView.setTextColor(0xFF5A6472);
        statusView.setPadding(0, dp(6), 0, dp(18));
        root.addView(statusView);

        TextView qLabel = new TextView(this);
        qLabel.setText("今日题目");
        qLabel.setTextSize(13);
        qLabel.setTextColor(0xFF8A94A2);
        root.addView(qLabel);

        qSpinner = new Spinner(this);
        qAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, new ArrayList<String>());
        qAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        qSpinner.setAdapter(qAdapter);
        qSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                if (pos >= 0 && pos < questions.size()) promptView.setText(questions.get(pos)[2]);
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> p) { }
        });
        root.addView(qSpinner, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52)));

        promptView = new TextView(this);
        promptView.setTextSize(16);
        promptView.setTextColor(0xFF222831);
        promptView.setPadding(0, dp(14), 0, dp(20));
        promptView.setLineSpacing(dp(4), 1f);
        root.addView(promptView);

        recBtn = new Button(this);
        recBtn.setText("●  开始录音");
        recBtn.setTextSize(19);
        recBtn.setAllCaps(false);
        root.addView(recBtn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(72)));
        recBtn.setOnClickListener(v -> {
            if (recording) { stopRecording(); return; }
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
                toast("先给麦克风权限，再点录音");
                return;
            }
            startRecording();
        });

        timerView = new TextView(this);
        timerView.setTextSize(13);
        timerView.setTextColor(0xFF8A94A2);
        timerView.setGravity(Gravity.CENTER);
        timerView.setPadding(0, dp(8), 0, dp(8));
        root.addView(timerView, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        submitBtn = new Button(this);
        submitBtn.setText("↑  交题（上传录音）");
        submitBtn.setTextSize(18);
        submitBtn.setAllCaps(false);
        root.addView(submitBtn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(64)));
        submitBtn.setOnClickListener(v -> submitAnswer());

        logView = new TextView(this);
        logView.setTextSize(13);
        logView.setTextColor(0xFF5A6472);
        logView.setPadding(0, dp(18), 0, dp(10));
        root.addView(logView);

        Button tokenBtn = new Button(this);
        tokenBtn.setText("重填 GitHub 令牌");
        tokenBtn.setTextSize(12);
        tokenBtn.setAllCaps(false);
        root.addView(tokenBtn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44)));
        tokenBtn.setOnClickListener(v -> askToken());

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        setContentView(sv);
    }

    // ── 令牌：只在首次打开时填一次，绝不写进公开仓库/日志 ─────────────────
    private String getToken() {
        return prefs.getString(KEY_TOKEN, "").trim();
    }

    private void askToken() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint("ghp_ 开头的 Personal Access Token");
        input.setText(getToken());
        new AlertDialog.Builder(this)
                .setTitle("首次设置 · GitHub 令牌")
                .setMessage("用于把录音传到你的私密中转仓。只保存在本机，不会写进公开软件仓库；填一次即可，之后不再问。")
                .setView(input)
                .setPositiveButton("保存", (d, w) -> {
                    String t = input.getText().toString().trim();
                    if (t.isEmpty()) { toast("令牌不能为空"); return; }
                    prefs.edit().putString(KEY_TOKEN, t).apply();
                    refreshStatus();
                    appendLog("令牌已保存到本机（不入库、不打日志）");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void refreshStatus() {
        String t = getToken();
        statusView.setText(t.isEmpty()
                ? "状态：未设置令牌 · 点底部按钮填一次"
                : "状态：已就绪 · 令牌已保存在本机 · 中转仓 " + RELAY_REPO + "（私密）");
    }

    // ── 题目：从公开软件仓库拉最新 questions.json，失败用内置兜底 ─────────
    private void loadQuestions() {
        new Thread(() -> {
            String body = null;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(QUESTIONS_URL).openConnection();
                c.setConnectTimeout(15000); c.setReadTimeout(20000);
                c.setRequestMethod("GET");
                if (c.getResponseCode() == 200) body = readAll(c.getInputStream());
                c.disconnect();
            } catch (Exception ignored) { }
            final List<String[]> parsed = new ArrayList<>();
            if (body != null) {
                try {
                    JSONArray arr = new JSONArray(body);
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        parsed.add(new String[]{o.getString("qid"), o.optString("type", "") + " " + o.optString("scene", ""),
                                o.optString("prompt", "")});
                    }
                } catch (Exception ignored) { }
            }
            if (parsed.isEmpty()) for (String[] q : DEFAULT_QUESTIONS) parsed.add(q);
            final boolean fromCloud = body != null;   // body 被重新赋值，lambda 里要用 final 副本
            ui.post(() -> {
                questions.clear(); questions.addAll(parsed);
                qAdapter.clear();
                for (String[] q : parsed) qAdapter.add(q[0] + "  ·  " + q[1]);
                qAdapter.notifyDataSetChanged();
                if (!parsed.isEmpty()) promptView.setText(parsed.get(0)[2]);
                appendLog("题目已加载 " + parsed.size() + " 题" + (fromCloud ? "（云端最新）" : "（离线兜底）"));
            });
        }).start();
    }

    private String currentQid() {
        int pos = qSpinner.getSelectedItemPosition();
        return (pos >= 0 && pos < questions.size()) ? questions.get(pos)[0] : "Q-unbound";
    }

    // ── 录音：沿用现成开源 App 的 MediaRecorder 配置，改为 AAC/M4A ─────────
    private void startRecording() {
        try {
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            File dir = getExternalFilesDir(null);
            if (dir != null && !dir.exists()) dir.mkdirs();
            currentFile = new File(dir, "answer_" + stamp + "_" + currentQid() + ".m4a");
            recorder = Build.VERSION.SDK_INT >= 31 ? new MediaRecorder(this) : new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioSamplingRate(16000);
            recorder.setAudioEncodingBitRate(64000);
            recorder.setOutputFile(currentFile.getAbsolutePath());
            recorder.prepare();
            recorder.start();
            recording = true;
            recordStart = System.currentTimeMillis();
            recBtn.setText("■  停止录音");
            timerView.setText("录音中  0 秒 / 最长 90 秒");
            ui.post(ticker);
            appendLog("开始录音 · " + currentQid());
        } catch (Exception e) {
            releaseRecorder();
            toast("录音启动失败：" + safeErr(e));
        }
    }

    private void stopRecording() {
        if (!recording) return;
        long dur = System.currentTimeMillis() - recordStart;
        try { recorder.stop(); } catch (RuntimeException ignored) { }
        releaseRecorder();
        recording = false;
        ui.removeCallbacks(ticker);
        recBtn.setText("●  开始录音");
        timerView.setText("已录 " + (dur / 1000) + " 秒 · 点「交题」上传");
        appendLog("录音完成 · " + (dur / 1000) + " 秒 · " + currentQid());
    }

    private void releaseRecorder() {
        try { if (recorder != null) { recorder.release(); } } catch (Exception ignored) { }
        recorder = null;
    }

    // ── 交题：把音频原件 PUT 到私密中转仓 answers/ ────────────────────────
    private void submitAnswer() {
        if (recording) { toast("先停止录音"); return; }
        if (currentFile == null || !currentFile.exists()) { toast("还没有录音，先点「开始录音」"); return; }
        if (getToken().isEmpty()) { askToken(); return; }
        final File file = currentFile;
        final String qid = currentQid();
        final String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        final String remoteName = stamp + "_" + qid + "_" + file.lastModified() + ".m4a";
        submitBtn.setEnabled(false);
        appendLog("上传中 · " + remoteName);
        new Thread(() -> {
            String result;
            try {
                byte[] raw = readFile(file);
                String b64 = Base64.encodeToString(raw, Base64.NO_WRAP);
                JSONObject payload = new JSONObject();
                payload.put("message", "answer " + qid + " " + stamp);
                payload.put("content", b64);
                payload.put("branch", BRANCH);
                String path = ANSWERS_DIR + "/" + remoteName;
                URL u = new URL("https://api.github.com/repos/" + RELAY_OWNER + "/" + RELAY_REPO
                        + "/contents/" + path);
                HttpURLConnection c = (HttpURLConnection) u.openConnection();
                c.setConnectTimeout(30000); c.setReadTimeout(60000);
                c.setRequestMethod("PUT");
                c.setDoOutput(true);
                c.setRequestProperty("Authorization", "Bearer " + getToken());
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("Content-Type", "application/json");
                c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
                try (OutputStream os = c.getOutputStream()) {
                    os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
                }
                int code = c.getResponseCode();
                String resp = code >= 400 ? readAll(c.getErrorStream()) : readAll(c.getInputStream());
                c.disconnect();
                if (code == 200 || code == 201) {
                    result = "已交题 " + qid + " · " + (raw.length / 1024) + " KB · 回来在对话里说「点评」";
                } else {
                    result = "上传失败 HTTP " + code + " · " + brief(resp);
                }
            } catch (Exception e) {
                result = "上传失败：" + safeErr(e);
            }
            final String r = result;
            ui.post(() -> {
                submitBtn.setEnabled(true);
                appendLog(r);
                toast(r);
                if (r.startsWith("已交题")) {
                    currentFile = null;
                    statusView.setText("状态：已交 " + qid + " · 回对话说「点评」就能拿报告");
                }
            });
        }).start();
    }

    // ── 小工具 ────────────────────────────────────────────────────────────
    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toString("UTF-8");
    }

    private static byte[] readFile(File f) throws Exception {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private String safeErr(Exception e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return brief(m);
    }

    private String brief(String s) {
        if (s == null) return "";
        s = s.replace(getToken(), "***");   // 任何回显都不带令牌
        return s.length() > 220 ? s.substring(0, 220) + "…" : s;
    }

    private void appendLog(String line) {
        String old = logView.getText().toString();
        String stamp = new SimpleDateFormat("HH:mm", Locale.US).format(new Date());
        logView.setText(stamp + "  " + line + (old.isEmpty() ? "" : "\n" + old));
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    @Override protected void onDestroy() {
        ui.removeCallbacks(ticker);
        if (recording) stopRecording();
        super.onDestroy();
    }
}
