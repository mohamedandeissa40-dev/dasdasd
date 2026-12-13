package com.phonemod;

import javax.sound.sampled.*;

/** Ring tone (incoming) and ring-back tone (outgoing), generated in code so no sound files or game sound API are needed. */
final class Sfx {
    private Sfx() {}
    private static volatile int mode; // 0 off, 1 ring, 2 ringback
    private static Thread thread;
    static final float SR = 22050f;

    static synchronized void ring() { set(1); }
    static synchronized void ringback() { set(2); }
    static synchronized void stop() { mode = 0; }
    private static synchronized void set(int m) {
        mode = m;
        if (thread == null || !thread.isAlive()) { thread = new Thread(Sfx::loop, "phonemod-sfx"); thread.setDaemon(true); thread.start(); }
    }

    private static byte[] tone(double f1, double f2, int ms, double vol) {
        int n = (int) (SR * ms / 1000); byte[] b = new byte[n * 2];
        for (int i = 0; i < n; i++) {
            double env = Math.min(1, Math.min(i, n - i) / (SR * 0.01));
            double s = (Math.sin(2 * Math.PI * f1 * i / SR) + (f2 > 0 ? Math.sin(2 * Math.PI * f2 * i / SR) : 0)) * 0.5 * env * vol;
            short v = (short) (s * 32000); b[2 * i] = (byte) v; b[2 * i + 1] = (byte) (v >> 8);
        }
        return b;
    }

    private static void loop() {
        SourceDataLine line = null;
        try {
            line = AudioSystem.getSourceDataLine(new AudioFormat(SR, 16, 1, true, false)); line.open(); line.start();
            while (mode != 0) {
                if (mode == 1) { for (int k = 0; k < 2 && mode == 1; k++) { for (double f : new double[]{880, 1175, 880, 1175}) { if (mode != 1) break; line.write(tone(f, f * 1.5, 110, 0.5), 0, (int) (SR * 0.11) * 2); } sleep(180); } sleep(1300); }
                else { byte[] t = tone(440, 480, 1000, 0.25); line.write(t, 0, t.length); sleep(3000); }
            }
        } catch (Exception ignored) {
        } finally { if (line != null) { line.stop(); line.close(); } }
    }
    private static void sleep(int ms) { long end = System.currentTimeMillis() + ms; while (mode != 0 && System.currentTimeMillis() < end) try { Thread.sleep(40); } catch (InterruptedException ignored) {} }
}

/** Plays a recorded 8 kHz mu-law clip (video audio) without blocking the game. */
final class Clip {
    private Clip() {}
    private static volatile boolean playing; private static volatile int gen;
    static void play(byte[] ulaw) {
        stop(); final int my = ++gen; playing = true;
        Thread t = new Thread(() -> {
            SourceDataLine l = null;
            try {
                l = AudioSystem.getSourceDataLine(new AudioFormat(8000, 16, 1, true, false)); l.open(); l.start();
                byte[] pcm = new byte[ulaw.length * 2];
                for (int i = 0; i < ulaw.length; i++) { int v = Media.ulaw2lin(ulaw[i]); pcm[2 * i] = (byte) v; pcm[2 * i + 1] = (byte) (v >> 8); }
                for (int o = 0; o < pcm.length && gen == my; o += 640) l.write(pcm, o, Math.min(640, pcm.length - o));
                if (gen == my) l.drain();
            } catch (Exception ignored) { } finally { if (l != null) { l.stop(); l.close(); } if (gen == my) playing = false; }
        }, "phonemod-clip");
        t.setDaemon(true); t.start();
    }
    static void stop() { gen++; playing = false; }
    static boolean isPlaying() { return playing; }
}
