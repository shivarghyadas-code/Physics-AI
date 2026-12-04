package com.shivarghya.physics;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;

import java.io.ByteArrayOutputStream;

/**
 * The app's own microphone: records 16 kHz mono speech, reports the loudness for the on-screen bars, notices when
 * the student stops talking, and hands back a WAV file for the AI to write down. No Google voice screen.
 */
final class Voice {
    interface Events {
        /** Loudness 0..1, about 15 times a second. */
        void level(float l);
        /** The student spoke and then paused (or said nothing at all): time to stop. */
        void pause(boolean heardSpeech);
        /** A finished piece of speech (WAV), sent off to be written down while the student goes on talking. */
        void piece(byte[] wav);
        void failed(String why);
    }

    static final int RATE = 16000;
    private static final int MAX_SECONDS = 180;

    private AudioRecord rec;
    private Thread thread;
    private volatile boolean running;
    private final ByteArrayOutputStream pcm = new ByteArrayOutputStream();
    private volatile boolean spoke;
    private NoiseSuppressor ns;
    private AutomaticGainControl agc;

    boolean running() { return running; }

    /** Needs the RECORD_AUDIO permission. */
    synchronized boolean start(Events ev) {
        if (running) return true;
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) return false;
        try {
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, RATE));   // half a second of room
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) { rec.release(); rec = null; return false; }
            try {
                if (NoiseSuppressor.isAvailable()) { ns = NoiseSuppressor.create(rec.getAudioSessionId()); if (ns != null) ns.setEnabled(true); }
                if (AutomaticGainControl.isAvailable()) { agc = AutomaticGainControl.create(rec.getAudioSessionId()); if (agc != null) agc.setEnabled(true); }
            } catch (RuntimeException ignored) {
                // the phone has no such effect: plain recording
            }
            pcm.reset();
            spoke = false;
            rec.startRecording();
        } catch (SecurityException | IllegalStateException | IllegalArgumentException e) {
            if (rec != null) rec.release();
            rec = null;
            return false;
        }
        running = true;
        final AudioRecord r = rec;
        thread = new Thread(() -> loop(r, ev), "voice");
        thread.start();
        return true;
    }

    private void loop(AudioRecord r, Events ev) {
        short[] buf = new short[1024];                      // 64 ms
        byte[] bytes = new byte[buf.length * 2];
        double floor = -1;                                  // background noise, learnt in the first moments
        long started = System.currentTimeMillis(), lastLoud = 0, pieceStart = started;
        boolean pieceSpoke = false;
        int chunks = 0;
        try {
            while (running) {
                int n = r.read(buf, 0, buf.length);
                if (n <= 0) {
                    if (n < 0) { ev.failed("The microphone stopped."); break; }
                    continue;
                }
                double sum = 0;
                for (int i = 0; i < n; i++) {
                    sum += (double) buf[i] * buf[i];
                    bytes[2 * i] = (byte) (buf[i] & 0xff);
                    bytes[2 * i + 1] = (byte) ((buf[i] >> 8) & 0xff);
                }
                synchronized (pcm) { pcm.write(bytes, 0, n * 2); }
                double rms = Math.sqrt(sum / n);
                chunks++;
                if (chunks <= 5) floor = floor < 0 ? rms : (floor * (chunks - 1) + rms) / chunks;
                else if (rms < floor * 1.5) floor = floor * 0.98 + rms * 0.02;   // follow a changing room
                double loudAt = Math.max(450, floor * 3.2);
                long now = System.currentTimeMillis();
                if (rms > loudAt) { spoke = true; lastLoud = now; }
                ev.level((float) Math.max(0, Math.min(1, (20 * Math.log10(Math.max(rms, 1)) - 30) / 50)));
                // a short breath after a few seconds of speech: send that piece off now, so the end comes quickly
                if (pieceSpoke && now - lastLoud > 600 && now - pieceStart > 3500) {
                    byte[] piece;
                    synchronized (pcm) { piece = pcm.toByteArray(); pcm.reset(); }
                    pieceSpoke = false;
                    pieceStart = now;
                    if (piece.length > RATE) ev.piece(wav(piece));
                }
                if (rms > loudAt) pieceSpoke = true;
                if (spoke && now - lastLoud > 1500) { ev.pause(true); break; }       // a pause after speaking
                if (!spoke && now - started > 9000) { ev.pause(false); break; }       // nothing said
                if (now - started > MAX_SECONDS * 1000L) { ev.pause(true); break; }
            }
        } catch (RuntimeException e) {
            ev.failed("The microphone stopped.");
        }
    }

    /** Stops and returns the recording as a WAV file, or null if it is too short to hold speech. */
    synchronized byte[] stop() {
        halt();
        byte[] raw;
        synchronized (pcm) { raw = pcm.toByteArray(); pcm.reset(); }
        if (!spoke || raw.length < RATE * 2 * 4 / 10 || !loud(raw)) return null;     // nothing (more) said
        return wav(raw);
    }

    /** Did this stretch of sound have speech in it? */
    private static boolean loud(byte[] raw) {
        int peakChunks = 0;
        for (int at = 0; at + 2048 <= raw.length; at += 2048) {
            double sum = 0;
            for (int i = at; i < at + 2048; i += 2) {
                short s = (short) ((raw[i] & 0xff) | (raw[i + 1] << 8));
                sum += (double) s * s;
            }
            if (Math.sqrt(sum / 1024) > 600) peakChunks++;
        }
        return peakChunks >= 3;
    }

    boolean heard() { return spoke; }

    synchronized void cancel() {
        halt();
        synchronized (pcm) { pcm.reset(); }
    }

    private void halt() {
        running = false;
        AudioRecord r = rec;
        rec = null;
        if (r != null) {
            try { r.stop(); } catch (IllegalStateException ignored) { }
            r.release();
        }
        if (thread != null && thread != Thread.currentThread()) {
            try { thread.join(500); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        }
        thread = null;
        try { if (ns != null) ns.release(); if (agc != null) agc.release(); } catch (RuntimeException ignored) { }
        ns = null;
        agc = null;
    }

    private static byte[] wav(byte[] pcm) {
        int len = pcm.length;
        byte[] h = new byte[44];
        put(h, 0, "RIFF");
        le32(h, 4, 36 + len);
        put(h, 8, "WAVE");
        put(h, 12, "fmt ");
        le32(h, 16, 16);
        h[20] = 1;                 // PCM
        h[22] = 1;                 // mono
        le32(h, 24, RATE);
        le32(h, 28, RATE * 2);
        h[32] = 2;                 // block align
        h[34] = 16;                // bits
        put(h, 36, "data");
        le32(h, 40, len);
        byte[] out = new byte[44 + len];
        System.arraycopy(h, 0, out, 0, 44);
        System.arraycopy(pcm, 0, out, 44, len);
        return out;
    }

    private static void put(byte[] b, int at, String s) {
        for (int i = 0; i < 4; i++) b[at + i] = (byte) s.charAt(i);
    }

    private static void le32(byte[] b, int at, int v) {
        b[at] = (byte) v;
        b[at + 1] = (byte) (v >> 8);
        b[at + 2] = (byte) (v >> 16);
        b[at + 3] = (byte) (v >> 24);
    }
}
