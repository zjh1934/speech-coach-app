package com.yuanbao.speechcoach;

// 录音层：16kHz / mono / PCM16，只留在内存 short[]，不写文件、不编码、不上传。
// v4 修 B1：缓冲满或超时会自己停线程，以前 APP 侧不知道，会永远卡在「录音中」；
// 现在通过 AutoStopListener 通知 APP 自动走「读完了 → 算分」。

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

public class AudioCapture {

    public interface LevelListener { void onLevel(double rms, int elapsedMs); }
    public interface AutoStopListener { void onAutoStop(String reason); }

    private final int sampleRate = ScoreEngine.SR;
    private AudioRecord rec;
    private Thread thread;
    private volatile boolean running;
    private volatile boolean fired = false;
    private short[] buffer;
    private int written = 0;
    private LevelListener listener;
    private AutoStopListener autoStop;
    private long startAt;

    public void setLevelListener(LevelListener l) { this.listener = l; }
    public void setAutoStopListener(AutoStopListener l) { this.autoStop = l; }
    public int elapsedMs() { return (int) (System.currentTimeMillis() - startAt); }
    public short[] pcm() { return java.util.Arrays.copyOf(buffer, written); }
    public int samples() { return written; }

    private void fire(String reason) {
        if (fired) return;
        fired = true;
        if (autoStop != null) autoStop.onAutoStop(reason);
    }

    public boolean start(int maxSeconds) {
        int min = AudioRecord.getMinBufferSize(sampleRate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int buf = Math.max(min, 320 * 4);
        try {
            rec = new AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, buf);
        } catch (Exception e) { return false; }
        if (rec.getState() != AudioRecord.STATE_INITIALIZED) { rec.release(); rec = null; return false; }

        int cap = sampleRate * Math.min(maxSeconds + 6, 26);
        buffer = new short[cap];
        written = 0; running = true; fired = false; startAt = System.currentTimeMillis();
        rec.startRecording();
        thread = new Thread(() -> {
            short[] chunk = new short[320];
            long lastCb = 0;
            while (running) {
                int n = rec.read(chunk, 0, chunk.length);
                if (n <= 0) continue;
                boolean full = false;
                synchronized (buffer) {
                    int room = buffer.length - written;
                    int take = Math.min(n, room);
                    if (take > 0) { System.arraycopy(chunk, 0, buffer, written, take); written += take; }
                    if (take < n) full = true;
                }
                double sum = 0;
                for (int i = 0; i < n; i++) sum += (double) chunk[i] * chunk[i] / (32768.0 * 32768.0);
                long now = System.currentTimeMillis();
                if (listener != null && now - lastCb > 45) {
                    lastCb = now;
                    listener.onLevel(Math.sqrt(sum / n), (int) (now - startAt));
                }
                if (full) { running = false; fire("buffer_full"); break; }
                if (now - startAt > maxSeconds * 1000L + 6000L) {
                    running = false; fire("timeout"); break;
                }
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
