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
        "RESET_PALETTE"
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
        try {
            JSONObject o = new JSONObject()
                .put("id", id).put("action", action).put("ok", ok)
                .put("detail", brief(detail, token))
                .put("device", device()).put("ts", System.currentTimeMillis())
                .put("app", BuildConfig.VERSION_NAME);
            return putFile(token, "ack/" + safe(id) + "_" + device() + ".json",
                    o.toString(), "ack " + id);
        } catch (Exception e) { return "ACK 失败：" + brief(String.valueOf(e.getMessage()), token); }
    }

    /** 异步回执：不阻塞 UI 线程。 */
    public void ackAsync(final String token, final String id, final String action,
                         final boolean ok, final String detail) {
        new Thread(() -> {
            String r = ack(token, id, action, ok, detail);
            log.event("CMD_ACK", "id=" + id + " action=" + action + " " + r);
        }, "cmd-ack").start();
    }

    public String snapshot(String token, JSONObject data) {
        if (token.isEmpty()) return "还没填令牌，快照传不出去";
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        return putFile(token, "snapshots/" + stamp + "_" + device() + ".json",
                data.toString(), "diagnostic snapshot");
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
            return "HTTP " + code + " " + brief(err, token);
        } catch (Exception e) {
            return "失败：" + brief(String.valueOf(e.getMessage()), token);
        }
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
