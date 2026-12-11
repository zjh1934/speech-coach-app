package com.yuanbao.speechcoach;

// 运行日志 / 学习记录：APP 唯一会传到 GitHub 的东西。
// 传的是「哪天练了哪句、过没过、多少分、各维度、设备与异常」，**没有音频、没有音频字节**。
// 商用跟读 App 也只留 scores/streaks/history（本地库）；这里额外把日志给我，用来修 bug。
// 触发方式：手动点「上传运行日志」，一次 PUT 新建一个批次文件，无 sha 竞态。

import android.content.Context;
import android.os.Build;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class DrillLog {
    private static final String RELAY_OWNER = "zjh1934";
    private static final String RELAY_REPO = "speech-coach-relay";   // 私密「日志仓」
    private static final String DIR = "logs";
    private static final String BRANCH = "main";

    private final Context ctx;
    private final File file;
    private final File sent;

    public DrillLog(Context c) {
        this.ctx = c;
        file = new File(c.getFilesDir(), "local.jsonl");
        sent = new File(c.getFilesDir(), "sent.idx");
    }

    private JSONObject base(String event) {
        try {
            return new JSONObject()
                .put("ts", System.currentTimeMillis())
                .put("event", event)
                .put("app", BuildConfig.VERSION_NAME)
                .put("vc", BuildConfig.VERSION_CODE)
                .put("api", Build.VERSION.SDK_INT)
                .put("device", Build.MANUFACTURER + "/" + Build.MODEL);
        } catch (Exception e) { return new JSONObject(); }
    }

    public void event(String name) { event(name, null); }

    public void event(String name, String detail) {
        try {
            JSONObject o = base(name);
            if (detail != null) o.put("detail", detail);
            append(o);
        } catch (Exception ignored) { }
    }

    public void error(String where, Throwable t) {
        try {
            JSONObject o = base("ERROR").put("where", where);
            StringBuilder sb = new StringBuilder();
            for (StackTraceElement s : t.getStackTrace()) {
                sb.append(s.toString()).append('\n');
                if (sb.length() > 2200) break;
            }
            o.put("stack", sb.toString());
            append(o);
        } catch (Exception ignored) { }
    }

    /** 一次判定 = 一条学习记录。含题号、句子、分数、过没过、原始声学指标。 */
    public void attempt(JSONObject card, ScoreEngine.Result r, int attemptNo, int elapsedMs) {
        try {
            JSONObject o = base("ATTEMPT")
                .put("card_id", card.optString("id"))
                .put("kind", card.optString("kind"))
                .put("text", card.optString("text"))
                .put("chars", card.optInt("chars"))
                .put("attempt", attemptNo)
                .put("elapsed_ms", elapsedMs)
                .put("score", r.score)
                .put("pass", r.pass)
                .put("subs", new JSONObject()
                    .put("completeness", r.completeness).put("fluency", r.fluency)
                    .put("clarity", r.clarity).put("prosody", r.prosody))
                .put("raw", r.raw)
                .put("tip", r.tip);
            append(o);
        } catch (Exception ignored) { }
    }

    private synchronized void append(JSONObject o) {
        try (FileOutputStream f = new FileOutputStream(file, true)) {
            f.write((o.toString() + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) { }
    }

    public synchronized int pendingCount() {
        int total = countLines(), done = readSent();
        return Math.max(0, total - done);
    }

    private int countLines() {
        try {
            java.io.BufferedReader b = new java.io.BufferedReader(new java.io.FileReader(file));
            int n = 0; while (b.readLine() != null) n++; b.close(); return n;
        } catch (Exception e) { return 0; }
    }

    private int readSent() {
        try (java.io.FileInputStream f = new java.io.FileInputStream(sent)) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[64]; int n;
            while ((n = f.read(b)) > 0) o.write(b, 0, n);
            return Integer.parseInt(o.toString("UTF-8").trim());
        } catch (Exception e) { return 0; }
    }

    private void writeSent(int n) {
        try (FileOutputStream f = new FileOutputStream(sent, false)) {
            f.write(String.valueOf(n).getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) { }
    }

    /** 手动上传：把待传行打成一个 jsonl 批次，单次 PUT 到私密日志仓。 */
    public String upload(String token) {
        int done = readSent(), total = countLines();
        if (total <= done) return "没有待传日志";
        if (token.isEmpty()) return "还没填令牌";
        try {
            java.io.BufferedReader b = new java.io.BufferedReader(new java.io.FileReader(file));
            StringBuilder sb = new StringBuilder(); int i = 0, n = 0;
            String line;
            while ((line = b.readLine()) != null) {
                if (i++ < done) continue;
                sb.append(line).append('\n'); n++;
            }
            b.close();
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            String dev = Integer.toHexString((Build.MANUFACTURER + Build.MODEL).hashCode());
            String name = stamp + "_" + dev + "_" + n + ".jsonl";
            JSONObject payload = new JSONObject()
                .put("message", "drill log " + name)
                .put("content", android.util.Base64.encodeToString(
                        sb.toString().getBytes(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP))
                .put("branch", BRANCH);
            URL u = new URL("https://api.github.com/repos/" + RELAY_OWNER + "/" + RELAY_REPO
                    + "/contents/" + DIR + "/" + name);
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(30000); c.setReadTimeout(60000);
            c.setRequestMethod("PUT"); c.setDoOutput(true);
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            try (OutputStream os = c.getOutputStream()) {
                os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            String resp = code >= 400 ? readAll(c.getErrorStream()) : "";
            c.disconnect();
            if (code == 200 || code == 201) { writeSent(total); return "已上传 " + n + " 条日志（无音频）"; }
            return "上传失败 HTTP " + code + " " + brief(resp, token);
        } catch (Exception e) {
            return "上传失败：" + brief(String.valueOf(e.getMessage()), token);
        }
    }

    private static String readAll(java.io.InputStream in) throws Exception {
        if (in == null) return "";
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[4096]; int n;
        while ((n = in.read(b)) > 0) o.write(b, 0, n);
        in.close(); return o.toString("UTF-8");
    }

    private static String brief(String s, String token) {
        if (s == null) return "";
        s = s.replace(token, "***");
        return s.length() > 200 ? s.substring(0, 200) + "…" : s;
    }
}
