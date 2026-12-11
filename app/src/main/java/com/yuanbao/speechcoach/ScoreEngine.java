package com.yuanbao.speechcoach;

// 打分引擎：参照商用离线跟读 App 的公开评分模型微调（见 README「评分模型来源」）。
// 只解析音频波形本身，不做转写、不需要模型、不联网。音频永远不落盘、不上传。
//
// 四维度（SpeakScore / 驰声 / 流利说公开口径）：
//   完整度 completeness  = 实际读的时长 与 这句期望时长 的接近程度
//   流畅度 fluency       = 有声帧比例 + 长停顿次数
//   清晰度 clarity       = 音量大小适中 + 音量稳定度 + 削波
//   韵律   prosody       = 基频(F0)起伏，平铺直叙扣分
// 总分 = 0.30 完整 + 0.30 流畅 + 0.25 清晰 + 0.15 韵律；分档 <60 红 / 60-79 黄 / ≥80 绿。

import org.json.JSONObject;

public class ScoreEngine {

    public static final int SR = 16000;
    private static final int FRAME = 320;          // 20ms @16k
    private static final double VOICE_ON = 2.2;    // 自适应阈值 = 噪声底 ×2.2
    private static final double MIN_THR = 0.004;

    public static class Result {
        public int score;
        public boolean pass;
        public int completeness, fluency, clarity, prosody;
        public String tip;
        public JSONObject raw;
    }

    public static Result score(short[] pcm, int samples, int targetMs, int passLine) {
        Result r = new Result();
        int n = samples / FRAME;
        if (n < 5) { r.score = 0; r.tip = "没录到声音，靠近麦克风再读一遍"; r.raw = new JSONObject(); return r; }

        // ── 1. 分帧能量 ──────────────────────────────────────────
        double[] rms = new double[n];
        double[] sorted = new double[n];
        int clip = 0;
        for (int i = 0; i < n; i++) {
            double sum = 0;
            int base = i * FRAME;
            for (int j = 0; j < FRAME; j++) {
                double v = pcm[base + j] / 32768.0;
                sum += v * v;
                if (Math.abs(v) > 0.985) clip++;
            }
            rms[i] = Math.sqrt(sum / FRAME);
            sorted[i] = rms[i];
        }
        java.util.Arrays.sort(sorted);
        double floor = sorted[n / 5];                       // 20 分位当噪声底
        double thr = Math.max(floor * VOICE_ON, MIN_THR);

        // ── 2. VAD（能量阈值 + 2 帧滞回，WebRTC VAD 的简化工程做法）──
        boolean[] voiced = new boolean[n];
        int run = 0;
        for (int i = 0; i < n; i++) {
            if (rms[i] > thr) run++; else run = 0;
            voiced[i] = run >= 2;
            if (run >= 2) voiced[i - 1] = true;             // 补起音那一帧
        }
        int first = -1, last = -1, vc = 0, vcInner = 0;
        for (int i = 0; i < n; i++) {
            if (voiced[i]) { if (first < 0) first = i; last = i; vc++; }
        }
        if (first < 0) { r.score = 0; r.tip = "没检测到说话声，再大声一点"; r.raw = new JSONObject(); return r; }
        for (int i = first; i <= last; i++) if (voiced[i]) vcInner++;
        int span = last - first + 1;
        double voicedRatio = (double) vcInner / span;

        // 静音段（>=250ms 记一次卡顿）
        int silRuns = 0, longestSil = 0, cur = 0;
        for (int i = first; i <= last; i++) {
            if (!voiced[i]) cur++;
            else { if (cur * 20 >= 250) { silRuns++; longestSil = Math.max(longestSil, cur * 20); } cur = 0; }
        }
        if (cur * 20 >= 250) { silRuns++; longestSil = Math.max(longestSil, cur * 20); }

        int speechMs = span * 20;                           // 从开口到收尾（含句内停顿）
        int totalMs = n * 20;

        // ── 3. 四维度 ────────────────────────────────────────────
        // 完整度：时长比接近 1 最好；太短=吞了，太长=拖了
        double ratio = (double) speechMs / Math.max(targetMs, 500);
        int completeness = (int) clamp(100 - Math.abs(ratio - 1.0) * 105, 0, 100);
        if (ratio < 0.55) completeness = (int) Math.min(completeness, 35);   // 只读了半句，别放过

        // 流畅度：有声比 + 卡顿惩罚
        int fluency = (int) clamp(voicedRatio * 100 - silRuns * 9 - Math.max(0, longestSil - 700) / 90.0, 0, 100);

        // 清晰度：适中响度（0.02~0.30）+ 稳定度 + 削波
        double mean = 0, var = 0;
        for (int i = first; i <= last; i++) mean += rms[i];
        mean /= span;
        for (int i = first; i <= last; i++) var += (rms[i] - mean) * (rms[i] - mean);
        double std = Math.sqrt(var / span);
        double stability = clamp(1 - std / (mean + 1e-9), 0, 1);
        double loud = mean < 0.012 ? mean / 0.012 : (mean > 0.30 ? 0.30 / mean : 1.0);
        double clipRate = (double) clip / (n * FRAME);
        int clarity = (int) clamp(60 * loud + 40 * stability - clipRate * 500, 0, 100);

        // 韵律：自相关 F0 起伏（无有效 F0 时给中性 62，不误杀）
        int[] f0 = pitchTrack(pcm, samples, voiced, n);
        int prosody = 62;
        if (f0.length >= 6) {
            double m = 0, s = 0;
            for (int v : f0) m += v;
            m /= f0.length;
            for (int v : f0) s += (v - m) * (v - m);
            double cv = Math.sqrt(s / f0.length) / (m + 1e-9);
            double spanF0 = (max(f0) - min(f0)) / (m + 1e-9);
            prosody = (int) clamp(cv < 0.055 ? 45 : (cv > 0.55 ? 68 : 62 + Math.min(cv, 0.30) * 110
                    + Math.min(spanF0, 0.6) * 25), 0, 100);
        }

        r.completeness = completeness; r.fluency = fluency; r.clarity = clarity; r.prosody = prosody;
        r.score = (int) Math.round(0.30 * completeness + 0.30 * fluency + 0.25 * clarity + 0.15 * prosody);
        // 双闸门：光"哼得响"不算过，必须把整句读完、声音清楚
        r.pass = r.score >= passLine && completeness >= 50 && clarity >= 45 && ratio >= 0.55;

        int worst = min4(completeness, fluency, clarity, prosody);
        if (!r.pass) {
            if (worst == completeness) r.tip = "这句没读完整，慢一点把整句读完再收";
            else if (worst == fluency) r.tip = "中间空档太长，连起来一口气读完";
            else if (worst == clarity) r.tip = "音量忽大忽小，嘴离麦克风固定一点";
            else r.tip = "别平着念，句尾稍微降一点、重点词抬一点";
        } else {
            r.tip = "稳，过了。下一句。";
        }

        try {
            r.raw = new JSONObject()
                .put("total_ms", totalMs).put("speech_ms", speechMs).put("target_ms", targetMs)
                .put("voiced_ratio", round(voicedRatio)).put("silence_runs", silRuns)
                .put("longest_silence_ms", longestSil).put("rms_mean", round(mean))
                .put("volume_stability", round(stability)).put("clip_rate", round(clipRate))
                .put("f0_frames", f0.length)
                .put("threshold", round(thr)).put("frames", n);
            if (f0.length >= 6) r.raw.put("f0_cv", round(cvOf(f0)));
        } catch (Exception e) { r.raw = new JSONObject(); }
        return r;
    }

    // 自相关基频：2 倍降采样 -> 8k，40ms 窗，lag 20..200（40–400Hz）
    private static int[] pitchTrack(short[] pcm, int samples, boolean[] voiced, int nFrames) {
        java.util.ArrayList<Integer> out = new java.util.ArrayList<>();
        int win = 320, step = 320, maxLag = 200, minLag = 20;
        for (int f = 0; f < nFrames - 1; f += 2) {
            if (!voiced[f]) continue;
            int start = f * FRAME;
            if (start + win + maxLag * 2 + 4 >= samples) break;
            double best = 0; int bestLag = 0;
            for (int lag = minLag; lag <= maxLag; lag++) {
                double num = 0, d1 = 0, d2 = 0;
                for (int i = 0; i < win; i += 2) {
                    double a = pcm[start + i] / 32768.0;
                    double b = pcm[start + i + lag * 2] / 32768.0;
                    num += a * b; d1 += a * a; d2 += b * b;
                }
                double c = num / (Math.sqrt(d1 * d2) + 1e-9);
                if (c > best) { best = c; bestLag = lag; }
            }
            if (best > 0.55 && bestLag > 0) out.add(8000 / bestLag);
            if (out.size() >= 200) break;
        }
        int[] a = new int[out.size()];
        for (int i = 0; i < a.length; i++) a[i] = out.get(i);
        return a;
    }

    private static double cvOf(int[] a) {
        double m = 0; for (int v : a) m += v; m /= a.length;
        double s = 0; for (int v : a) s += (v - m) * (v - m);
        return Math.sqrt(s / a.length) / (m + 1e-9);
    }
    private static int min4(int a, int b, int c, int d) { return Math.min(Math.min(a, b), Math.min(c, d)); }
    private static int min(int[] a) { int m = a[0]; for (int v : a) m = Math.min(m, v); return m; }
    private static int max(int[] a) { int m = a[0]; for (int v : a) m = Math.max(m, v); return m; }
    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
    private static double round(double v) { return Math.round(v * 1000.0) / 1000.0; }
}
