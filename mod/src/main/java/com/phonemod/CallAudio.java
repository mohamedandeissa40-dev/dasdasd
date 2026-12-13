package com.phonemod;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import javax.sound.sampled.*;

/** Mic capture + a small mixer so several people can talk at once, each with their own volume. 16 kHz mono 16-bit, 20 ms frames. */
final class CallAudio {
    static final AudioFormat FMT = new AudioFormat(16000, 16, 1, true, false);
    static final int FRAME = 640;
    private TargetDataLine mic; private SourceDataLine spk;
    private volatile boolean run; volatile boolean muted; volatile double micLevel;
    private final Map<UUID, ArrayDeque<byte[]>> queues = new ConcurrentHashMap<>();
    private final Set<UUID> primed = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Float> vol = new ConcurrentHashMap<>();
    private final Map<UUID, Long> loud = new ConcurrentHashMap<>();

    synchronized void start(Consumer<byte[]> onFrame) {
        stop();
        try {
            mic = AudioSystem.getTargetDataLine(FMT); mic.open(FMT, FRAME * 8); mic.start();
            spk = AudioSystem.getSourceDataLine(FMT); spk.open(FMT, FRAME * 12); spk.start();
        } catch (Exception e) { System.err.println("[phonemod] audio device error: " + e); stop(); return; }
        run = true;
        TargetDataLine m = mic; SourceDataLine s = spk;
        Thread t = new Thread(() -> {
            byte[] buf = new byte[FRAME];
            while (run) { int n = m.read(buf, 0, FRAME); if (n == FRAME) { micLevel = rms(buf); if (!muted) onFrame.accept(buf.clone()); } }
        }, "phonemod-mic"); t.setDaemon(true); t.start();
        Thread mix = new Thread(() -> {
            long next = System.nanoTime();
            while (run) {
                int[] acc = new int[FRAME / 2]; boolean any = false;
                for (Map.Entry<UUID, ArrayDeque<byte[]>> e : queues.entrySet()) {
                    byte[] f = null; ArrayDeque<byte[]> q = e.getValue();
                    synchronized (q) { if (q.size() >= 2 || primed.contains(e.getKey())) { f = q.pollFirst(); if (f == null) primed.remove(e.getKey()); else primed.add(e.getKey()); } }
                    if (f == null) continue; any = true;
                    float g = vol.getOrDefault(e.getKey(), 1f);
                    for (int i = 0; i < acc.length; i++) acc[i] += (int) (((short) ((f[2 * i + 1] << 8) | (f[2 * i] & 255))) * g);
                }
                if (any) {
                    byte[] out = new byte[FRAME];
                    for (int i = 0; i < acc.length; i++) { int v = Math.max(-32768, Math.min(32767, acc[i])); out[2 * i] = (byte) v; out[2 * i + 1] = (byte) (v >> 8); }
                    if (s.available() >= FRAME) s.write(out, 0, FRAME);
                }
                next += 20_000_000L; long w = (next - System.nanoTime()) / 1_000_000; if (w > 0) try { Thread.sleep(w); } catch (InterruptedException ignored) {} else next = System.nanoTime();
            }
        }, "phonemod-mix"); mix.setDaemon(true); mix.start();
    }

    void play(UUID src, byte[] pcm) {
        if (!run || pcm.length != FRAME) return;
        if (rms(pcm) * vol.getOrDefault(src, 1f) > 500) loud.put(src, System.currentTimeMillis());
        ArrayDeque<byte[]> q = queues.computeIfAbsent(src, k -> new ArrayDeque<>());
        synchronized (q) { q.addLast(pcm); while (q.size() > 8) q.pollFirst(); }
    }
    float getVolume(UUID u) { return vol.getOrDefault(u, 1f); }
    void setVolume(UUID u, float v) { vol.put(u, Math.max(0f, Math.min(2f, v))); }
    boolean talking(UUID u) { Long t = loud.get(u); return t != null && System.currentTimeMillis() - t < 300; }
    boolean running() { return run; }

    synchronized void stop() {
        run = false; queues.clear(); primed.clear();
        if (mic != null) { mic.stop(); mic.close(); mic = null; }
        if (spk != null) { spk.stop(); spk.close(); spk = null; }
    }
    static double rms(byte[] b) { double sum = 0; int n = b.length / 2; for (int i = 0; i < n; i++) { short v = (short) ((b[2 * i + 1] << 8) | (b[2 * i] & 255)); sum += v * (double) v; } return n == 0 ? 0 : Math.sqrt(sum / n); }
}

/** Records the microphone for video messages: 8 kHz, stored as 8-bit mu-law. */
final class Recorder {
    private TargetDataLine line; private volatile boolean run; private final java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
    void start() {
        try {
            AudioFormat f = new AudioFormat(8000, 16, 1, true, false);
            line = AudioSystem.getTargetDataLine(f); line.open(f, 8000); line.start(); run = true;
            TargetDataLine l = line;
            Thread t = new Thread(() -> { byte[] b = new byte[320]; while (run) { int n = l.read(b, 0, b.length); synchronized (buf) { for (int i = 0; i + 1 < n; i += 2) buf.write(Media.lin2ulaw((short) ((b[i + 1] << 8) | (b[i] & 255)))); } } }, "phonemod-rec");
            t.setDaemon(true); t.start();
        } catch (Exception e) { System.err.println("[phonemod] recorder: " + e); }
    }
    byte[] stop() { run = false; if (line != null) { line.stop(); line.close(); line = null; } synchronized (buf) { return buf.toByteArray(); } }
}
