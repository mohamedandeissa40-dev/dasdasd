package com.phonemod;

import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;

/**
 * Camera: grabs the game picture (sharp, box-filtered) and swings the game camera into third person (front = selfie, back = over the shoulder).
 * Everything touching Minecraft internals goes through reflection, so a rename cannot stop the mod building; if something is missing the camera says "unavailable".
 */
final class Capture {
    private Capture() {}
    static volatile boolean available = true;
    private static volatile boolean grabbing;
    private static Method take, getW, getH, getPx, close, bulk; private static boolean bulkProbed;
    static final ExecutorService io = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "phonemod-encode"); t.setDaemon(true); return t; });

    // ---------- grab one frame: centre-cropped to the aspect of tw:th, box-filtered down to tw x th, as 0xRRGGBB ----------
    static boolean grab(int tw, int th, Consumer<int[]> cb) {
        if (grabbing || !available) return false;
        try {
            Minecraft mc = Minecraft.getInstance(); Class<?> rtc = Class.forName("com.mojang.blaze3d.pipeline.RenderTarget");
            if (take == null) for (Method m : Class.forName("net.minecraft.client.Screenshot").getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (Modifier.isStatic(m.getModifiers()) && p.length == 2 && p[0] == rtc && Consumer.class.isAssignableFrom(p[1])) { take = m; take.setAccessible(true); }
            }
            Object rt = renderTarget(mc, rtc);
            if (take == null || rt == null) { available = false; return false; }
            grabbing = true;
            Consumer<Object> c = img -> {
                try { cb.accept(read(img, tw, th)); } catch (Throwable t) { available = false; } finally { grabbing = false; try { if (close == null) close = img.getClass().getMethod("close"); close.invoke(img); } catch (Throwable ignored) {} }
            };
            take.invoke(null, rt, c); return true;
        } catch (Throwable t) { grabbing = false; available = false; return false; }
    }
    private static Object renderTarget(Minecraft mc, Class<?> rtc) throws Exception {
        Object o = noArg(mc, rtc); if (o == null) { Object gr = member(mc, "gameRenderer"); if (gr != null) o = noArg(gr, rtc); } return o;
    }
    private static Object noArg(Object owner, Class<?> ret) throws Exception { for (Method m : owner.getClass().getMethods()) if (m.getParameterCount() == 0 && m.getReturnType() == ret) return m.invoke(owner); return null; }
    static Object member(Object owner, String name) {
        try { return owner.getClass().getField(name).get(owner); } catch (Throwable ignored) {}
        try { Field f = owner.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(owner); } catch (Throwable ignored) {}
        try { return owner.getClass().getMethod(name).invoke(owner); } catch (Throwable ignored) {}
        return null;
    }
    private static int[] read(Object img, int tw, int th) throws Exception {
        Class<?> c = img.getClass();
        if (getW == null) {
            getW = c.getMethod("getWidth"); getH = c.getMethod("getHeight");
            for (String n : new String[]{"getPixel", "getPixelRGBA"}) { try { getPx = c.getMethod(n, int.class, int.class); if (getPx.getReturnType() == int.class) break; } catch (NoSuchMethodException ignored) {} }
        }
        if (!bulkProbed) { bulkProbed = true; for (String n : new String[]{"getPixelsABGR", "getPixelsRGBA", "makePixelArray", "getPixels"}) { try { Method m = c.getMethod(n); if (m.getReturnType() == int[].class) { bulk = m; break; } } catch (NoSuchMethodException ignored) {} } }
        int w = (int) getW.invoke(img), h = (int) getH.invoke(img); boolean swap = Phone.st.swapRB;
        double aspect = tw / (double) th; int cw = w, ch = (int) Math.round(w / aspect); if (ch > h) { ch = h; cw = (int) Math.round(h * aspect); } int x0 = (w - cw) / 2, y0 = (h - ch) / 2;
        int[] px = null; if (bulk != null) { try { px = (int[]) bulk.invoke(img); if (px.length < w * h) px = null; } catch (Throwable t) { px = null; } }
        int[] out = new int[tw * th];
        for (int y = 0; y < th; y++) {
            int sy0 = y0 + y * ch / th, sy1 = Math.max(sy0 + 1, y0 + (y + 1) * ch / th), ys = Math.max(1, (sy1 - sy0 + 2) / 3);
            for (int x = 0; x < tw; x++) {
                int sx0 = x0 + x * cw / tw, sx1 = Math.max(sx0 + 1, x0 + (x + 1) * cw / tw), xs = Math.max(1, (sx1 - sx0 + 2) / 3), r = 0, g = 0, b = 0, n = 0;
                if (px == null) { sy1 = sy0 + 1; sx1 = sx0 + 1; }   // slow path: one sample per output pixel
                for (int yy = sy0; yy < sy1; yy += ys) for (int xx = sx0; xx < sx1; xx += xs) {
                    int p = px != null ? px[yy * w + xx] : (int) getPx.invoke(img, Math.min(w - 1, xx), Math.min(h - 1, yy));
                    r += swap ? p & 255 : p >> 16 & 255; g += p >> 8 & 255; b += swap ? p >> 16 & 255 : p & 255; n++;
                }
                out[y * tw + x] = (r / n) << 16 | (g / n) << 8 | (b / n);
            }
        }
        return out;
    }

    // ---------- game camera: 0 normal, 1 third person from behind ("back camera"), 2 third person from the front ("front camera") ----------
    private static Object prevCam; static volatile int view;
    static boolean setView(int mode) {
        try {
            Minecraft mc = Minecraft.getInstance(); Object opts = member(mc, "options"); if (opts == null) return false;
            Method get = opts.getClass().getMethod("getCameraType"); Class<?> ct = get.getReturnType(); Method set = opts.getClass().getMethod("setCameraType", ct);
            if (mode == 0) { if (prevCam != null) { set.invoke(opts, prevCam); prevCam = null; } }
            else { if (prevCam == null) prevCam = get.invoke(opts); set.invoke(opts, Enum.valueOf((Class) ct, mode == 2 ? "THIRD_PERSON_FRONT" : "THIRD_PERSON_BACK")); }
            view = mode; return true;
        } catch (Throwable t) { return false; }
    }

    // ---------- photo / video jobs (driven from Hud every frame) ----------
    static final class PhotoJob { boolean front; long fireAt; boolean fired; }
    static final class VideoJob { boolean front; long start, last; final List<int[]> frames = Collections.synchronizedList(new ArrayList<>()); Recorder rec = new Recorder(); }
    static volatile PhotoJob photo; static volatile VideoJob video;
    static final int PW = 640, PH = 360, VW = 192, VH = 108, MAXF = 40, VFPS = 5;

    static void startPhoto(boolean front) {
        if (photo != null || video != null) return;
        PhotoJob j = new PhotoJob(); j.front = front; j.fireAt = System.currentTimeMillis() + 3000; photo = j;
        if (!setView(front ? 2 : 1)) Phone.toast("Third-person camera not available here, using your normal view");
    }
    static void startVideo(boolean front) {
        if (photo != null || video != null) return;
        VideoJob j = new VideoJob(); j.front = front; j.start = System.currentTimeMillis(); video = j;
        if (!setView(front ? 2 : 1)) Phone.toast("Third-person camera not available here, using your normal view");
        j.rec.start();
    }
    static void stopVideo() {
        VideoJob j = video; if (j == null) return; video = null;
        byte[] audio = j.rec.stop(); Calls.restoreView();
        List<int[]> fr; synchronized (j.frames) { fr = new ArrayList<>(j.frames); }
        if (fr.isEmpty()) { Phone.toast("Nothing recorded"); return; }
        io.execute(() -> { byte[] blob = Media.packVideoJ(VFPS, fr, VW, VH, audio, 0.82f); Phone.saveMedia(blob, 2); Phone.toast("Video saved to Gallery"); });
    }
    /** Called every HUD frame, BEFORE the phone is drawn, so the phone itself is not in the picture. */
    static void pump() {
        long now = System.currentTimeMillis(); PhotoJob p = photo;
        if (p != null && !p.fired && now >= p.fireAt) {
            p.fired = true;
            boolean ok = grab(PW, PH, rgb -> { photo = null; Calls.restoreView(); io.execute(() -> { byte[] blob = Media.packJpeg(PW, PH, rgb, 0.92f); Phone.saveMedia(blob, 1); Phone.toast("Photo saved to Gallery"); }); });
            if (!ok) { photo = null; Calls.restoreView(); Phone.toast("Camera is not available on this version"); }
        }
        VideoJob v = video;
        if (v != null) {
            if (now - v.start >= 8000 || v.frames.size() >= MAXF) stopVideo();
            else if (now - v.last >= 1000 / VFPS && grab(VW, VH, rgb -> v.frames.add(rgb))) v.last = now;
        }
        Calls.pumpVideo(now);
    }
}
