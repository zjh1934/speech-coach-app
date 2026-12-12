package com.yuanbao.speechcoach;

// v4 远程控制面：APK 预埋，以后只改仓库 JSON 就能换配色 / 换语料 / 改打分 / 下发调试指令 / 看快照。
// 公开配置走 raw（无需令牌）；私密指令、ACK、快照走「中转仓」并带本机令牌。
// 传出去的永远只有文字与数字：没有音频、没有声纹、没有令牌本身。

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public class Remote {

    public static final String CONFIG_URL =
        "https://raw.githubusercontent.com/zjh1934/speech-coach-app/main/app_config.json";
    private static final String RELAY_OWNER = "zjh1934";
    private static final String RELAY_REPO = "speech-coach-relay";
    private static final String BRANCH = "main";
    private static final String KEY_DONE = "remote_done_ids";

    /** v4 指令白名单：只允许这些动作，绝不执行任意代码 / 任意路径。 */
    public static final String[] ACTIONS = {
        "PING", "SNAPSHOT", "SET_LINE", "SET_SENSITIVITY", "SET_PALETTE",
        "SET_FEATURE", "SET_SCORE_PARAM", "GOTO", "INJECT", "RELOAD_CARDS",
        "RELOAD_CONFIG", "UPLOAD_LOGS", "SELF_TEST", "CLEAR_RECORDS", "SET_NOTICE",
        "RESET_PALETTE", "DUMP_LAYOUT"
    };

    public static boolean allowed(String a) {
        for (String x : ACTIONS) if (x.equals(a)) return true;
        return false;
    }

    private final Context ctx;
    private final SharedPreferences prefs;
    private final DrillLog log;

    public Remote(Context c, SharedPreferences p, DrillLog l) {
        ctx = c; prefs = p; log = l;
    }

    public String device() {
        return Integer.toHexString((Build.MANUFACTURER + Build.MODEL).hashCode());
    }

    // ── 公开配置（无需令牌）─────────────────────────────────────
    public JSONObject fetchConfigSync() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(CONFIG_URL).openConnection();
            c.setConnectTimeout(10000); c.setReadTimeout(12000); c.setRequestMethod("GET");
            if (c.getResponseCode() != 200) { c.disconnect(); return null; }
            String body = readAll(c.getInputStream());
            c.disconnect();
            return new JSONObject(body);
        } catch (Exception e) { log.error("config_fetch", e); return null; }
    }

    // ── 私密指令（带令牌）───────────────────────────────────────
    public JSONArray fetchCommandsSync(String token) {
        if (token.isEmpty()) return new JSONArray();
        try {
            String path = "commands/pending.json";
            JSONObject j = getFile(token, path);
            if (j == null) return new JSONArray();     // 文件不存在 = 没有指令
            String content = j.optString("content", "");
            if (content.isEmpty()) return new JSONArray();
            byte[] b = Base64.decode(content, Base64.DEFAULT);
            JSONObject root = new JSONObject(new String(b, StandardCharsets.UTF_8));
            return root.optJSONArray("commands") == null
                    ? new JSONArray() : root.getJSONArray("commands");
        } catch (Exception e) { log.error("commands_fetch", e); return new JSONArray(); }
    }

    // ── 幂等：已执行指令 id ─────────────────────────────────────
    public Set<String> doneIds() {
        Set<String> s = new HashSet<>();
        String v = prefs.getString(KEY_DONE, "");
        if (!v.isEmpty()) for (String x : v.split(",")) if (!x.isEmpty()) s.add(x);
        return s;
    }

    public void markDone(String id) {
        Set<String> s = doneIds();
        if (s.contains(id)) return;
        s.add(id);
        StringBuilder b = new StringBuilder();
        for (String x : s) { if (b.length() > 0) b.append(','); b.append(x); }
        // 只保留最近 200 个，避免无限增长
        String v = b.toString();
        if (s.size() > 200) {
            String[] arr = v.split(",");
            StringBuilder t = new StringBuilder();
            for (int i = Math.max(0, arr.length - 200); i < arr.length; i++) {
                if (t.length() > 0) t.append(',');
                t.append(arr[i]);
            }
            v = t.toString();
        }
        prefs.edit().putString(KEY_DONE, v).apply();
    }

    // ── ACK 回执 / 诊断快照 ─────────────────────────────────────
    public String ack(String token, String id, String action, boolean ok, String detail) {
        boolean realOk = ok && !looksFailed(detail);
        try {
            JSONObject o = new JSONObject()
                .put("id", id).put("action", action).put("ok", realOk)
                .put("detail", brief(detail, token))
                .put("device", device()).put("ts", System.currentTimeMillis())
                .put("app", BuildConfig.VERSION_NAME);
            String r = putFile(token, "ack/" + safe(id) + "_" + device() + ".json",
                    o.toString(), "ack " + id);
            if (!"OK".equals(r)) return "ACK 写失败：" + r;   // 不再把写失败藏起来
            return realOk ? "OK" : "OK（已如实标记 ok=false）";
        } catch (Exception e) { return "ACK 写失败：" + brief(String.valueOf(e.getMessage()), token); }
    }

    /** 异步回执：不阻塞 UI 线程。 */
    public void ackAsync(final String token, final String id, final String action,
                         final boolean ok, final String detail) {
        new Thread(() -> {
            String r = ack(token, id, action, ok, detail);
            if (r.startsWith("ACK 写失败")) log.error("cmd_ack_write", new Throwable(r));
            log.event("CMD_ACK", "id=" + id + " action=" + action + " " + r);
        }, "cmd-ack").start();
    }

    /** 布局坐标 dump：写 snapshots/layout_*.json，专治「截图看着像空白」但拿不到坐标。 */
    /** 毫秒 + 随机后缀：同一秒里多个 SNAPSHOT / DUMP_LAYOUT 不再撞同一个 sha。 */
    private String stamp() {
        return new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date())
                + "_" + Integer.toHexString((int) (Math.random() * 0xFFFFF));
    }

    public String layoutDump(String token, JSONObject data) {
        if (token.isEmpty()) return "还没填令牌，布局数据传不出去";
        return putFile(token, "snapshots/layout_" + stamp() + "_" + device() + ".json",
                data.toString(), "layout dump " + BuildConfig.VERSION_NAME);
    }

    public String snapshot(String token, JSONObject data) {
        if (token.isEmpty()) return "还没填令牌，快照传不出去";
        return putFile(token, "snapshots/snap_" + stamp() + "_" + device() + ".json",
                data.toString(), "diagnostic snapshot");
    }

    /** detail 里只要出现失败信号，回执的 ok 就必须为 false，不许硬编码 true。 */
    public static boolean looksFailed(String detail) {
        if (detail == null) return false;
        String d = detail.toLowerCase(Locale.US);
        return d.contains("http 4") || d.contains("http 5") || d.contains("失败")
                || d.startsWith("ack 写失败") || d.contains("还没填令牌")
                || d.contains("执行出错") || d.contains("不在白名单");
    }

    // ── GitHub Contents API ─────────────────────────────────────
    private JSONObject getFile(String token, String path) {
        try {
            URL u = new URL("https://api.github.com/repos/" + RELAY_OWNER + "/" + RELAY_REPO
                    + "/contents/" + path + "?ref=" + BRANCH);
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(15000); c.setReadTimeout(20000); c.setRequestMethod("GET");
            headers(c, token);
            int code = c.getResponseCode();
            if (code == 404) { c.disconnect(); return null; }
            if (code != 200) { c.disconnect(); return null; }
            String s = readAll(c.getInputStream()); c.disconnect();
            return new JSONObject(s);
        } catch (Exception e) { return null; }
    }

    private String putFile(String token, String path, String content, String message) {
        if (token.isEmpty()) return "还没填令牌";
        // 409/422 = sha 过期或并发创建：每轮重取一次 sha，最多 3 轮。
        // 日志里那条 "action=SNAPSHOT HTTP 409" 却回执 ok=true，根因就在这里没重试 + 上层硬编码。
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                JSONObject old = getFile(token, path);
                JSONObject payload = new JSONObject()
                    .put("message", message)
                    .put("content", Base64.encodeToString(
                            content.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP))
                    .put("branch", BRANCH);
                if (old != null && old.has("sha")) payload.put("sha", old.getString("sha"));
                URL u = new URL("https://api.github.com/repos/" + RELAY_OWNER + "/" + RELAY_REPO
                        + "/contents/" + path);
                HttpURLConnection c = (HttpURLConnection) u.openConnection();
                c.setConnectTimeout(30000); c.setReadTimeout(60000);
                c.setRequestMethod("PUT"); c.setDoOutput(true);
                headers(c, token);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream os = c.getOutputStream()) {
                    os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
                }
                int code = c.getResponseCode();
                String err = code >= 400 ? readAll(c.getErrorStream()) : "";
                c.disconnect();
                if (code == 200 || code == 201) return "OK";
                if ((code == 409 || code == 422) && attempt < 2) {
                    try { Thread.sleep(250L * (attempt + 1)); } catch (InterruptedException ignored) { }
                    continue;
                }
                return "HTTP " + code + " " + brief(err, token);
            } catch (Exception e) {
                if (attempt < 2) { try { Thread.sleep(250L * (attempt + 1)); }
                                   catch (InterruptedException ignored) { } continue; }
                return "失败：" + brief(e.toString(), token);   // v6：getMessage() 常为 null，看不出类型
            }
        }
        return "失败：重试 3 次仍未写入";
    }

    private static void headers(HttpURLConnection c, String token) {
        c.setRequestProperty("Authorization", "Bearer " + token);
        c.setRequestProperty("Accept", "application/vnd.github+json");
        c.setRequestProperty("User-Agent", "speech-coach-app");
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
    }

    private static String safe(String s) {
        return s.replaceAll("[^A-Za-z0-9_-]", "_");
    }

    private static String brief(String s, String token) {
        if (s == null) return "";
        s = s.replace(token, "***");
        return s.length() > 300 ? s.substring(0, 300) + "…" : s;
    }

    private static String readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[8192]; int n;
        while ((n = in.read(b)) > 0) o.write(b, 0, n);
        if (in != null) in.close();
        return o.toString("UTF-8");
    }
}
