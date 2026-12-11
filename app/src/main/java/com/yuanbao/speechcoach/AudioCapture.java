package com.yuanbao.speechcoach;

// 录音层：参照开源 Shadowing Trainer / ZlwAudioRecorder 的 AudioRecord 管线（16kHz / mono / PCM16）。
// 与上一版最大的不同：音频只留在内存 short[]，不写文件、不编码、不上传。
// 实时电平回调给界面画波形，停止后整段 PCM 直接交给 ScoreEngine。

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

public class AudioCapture {

    public interface LevelListener { void onLevel(double rms, int elapsedMs); }

    private final int sampleRate = ScoreEngine.SR;
    private AudioRecord rec;
    private Thread thread;
    private volatile boolean running;
    private short[] buffer;
    private int written = 0;
    private LevelListener listener;
    private long startAt;

    public void setLevelListener(LevelListener l) { this.listener = l; }
    public int elapsedMs() { return (int) (System.currentTimeMillis() - startAt); }
    public short[] pcm() { return java.util.Arrays.copyOf(buffer, written); }
    public int samples() { return written; }

    public boolean start(int maxSeconds) {
        int min = AudioRecord.getMinBufferSize(sampleRate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int buf = Math.max(min, 320 * 4);
        try {
            rec = new AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, buf);
        } catch (Exception e) { return false; }
        if (rec.getState() != AudioRecord.STATE_INITIALIZED) { rec.release(); rec = null; return false; }
        // 上限 20 秒（最长卡 ~68 字 ≈ 16 秒），留一点余量
        int cap = sampleRate * Math.min(maxSeconds + 6, 26);
        buffer = new short[cap];
        written = 0; running = true; startAt = System.currentTimeMillis();
        rec.startRecording();
        thread = new Thread(() -> {
            short[] chunk = new short[320];
            long lastCb = 0;
            while (running) {
                int n = rec.read(chunk, 0, chunk.length);
                if (n <= 0) continue;
                synchronized (buffer) {
                    int room = buffer.length - written;
                    int take = Math.min(n, room);
                    if (take > 0) { System.arraycopy(chunk, 0, buffer, written, take); written += take; }
                    if (take < n) running = false;      // 缓冲区满自动停
                }
                double sum = 0;
                for (int i = 0; i < n; i++) sum += (double) chunk[i] * chunk[i] / (32768.0 * 32768.0);
                long now = System.currentTimeMillis();
                if (listener != null && now - lastCb > 45) {
                    lastCb = now;
                    listener.onLevel(Math.sqrt(sum / n), (int) (now - startAt));
                }
                if (now - startAt > maxSeconds * 1000L + 6000L) running = false;
            }
        }, "audio-capture");
        thread.start();
        return true;
    }

    public void stop() {
        running = false;
        try { if (thread != null) thread.join(1200); } catch (InterruptedException ignored) { }
        try { if (rec != null) { rec.stop(); rec.release(); } } catch (Exception ignored) { }
        rec = null; thread = null;
    }
}
