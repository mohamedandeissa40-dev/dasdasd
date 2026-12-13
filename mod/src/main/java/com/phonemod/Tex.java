package com.phonemod;

import java.lang.invoke.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/**
 * Sharp pictures: uploads an image to a real game texture and draws it. Everything is done through reflection so a Minecraft rename can never
 * stop the mod from building; if any step fails the phone falls back to the blocky rectangle drawing automatically.
 */
final class Tex {
    private Tex() {}
    private static boolean probed, broken; private static String status = "Not tested yet";
    private static Object texManager; private static Method mRegister, mRelease, mUpload, mBlit12, mBlit10;
    private static Constructor<?> cImg, cDyn; private static int dynKind; private static MethodHandle hSet; private static Object pipe; private static Method mGuiScale;
    private static final class Dyn { Identifier id; Object tex, img; int w, h; long ver = -1; }
    private static final LinkedHashMap<String, Dyn> cache = new LinkedHashMap<>(16, 0.75f, true);
    private static int counter;

    static String status() { return status; }

    private static boolean probe(GuiGraphicsExtractor g) {
        if (probed) return !broken; probed = true;
        try {
            Minecraft mc = Minecraft.getInstance();
            Class<?> nat = Class.forName("com.mojang.blaze3d.platform.NativeImage"), dyn = Class.forName("net.minecraft.client.renderer.texture.DynamicTexture"), abs = Class.forName("net.minecraft.client.renderer.texture.AbstractTexture"), tm = Class.forName("net.minecraft.client.renderer.texture.TextureManager");
            Class<?> pipeC = Class.forName("com.mojang.blaze3d.pipeline.RenderPipeline"), pipes = Class.forName("net.minecraft.client.renderer.RenderPipelines");
            pipe = pipes.getField("GUI_TEXTURED").get(null);
            for (Method m : mc.getClass().getMethods()) if (m.getParameterCount() == 0 && m.getReturnType() == tm) texManager = m.invoke(mc);
            for (Method m : tm.getMethods()) { Class<?>[] p = m.getParameterTypes(); if (m.getName().equals("register") && p.length == 2 && p[0] == Identifier.class && p[1].isAssignableFrom(dyn)) mRegister = m; if (m.getName().equals("release") && p.length == 1 && p[0] == Identifier.class) mRelease = m; }
            try { cImg = nat.getConstructor(int.class, int.class, boolean.class); } catch (NoSuchMethodException e) { for (Constructor<?> c : nat.getConstructors()) { Class<?>[] p = c.getParameterTypes(); if (p.length == 3 && p[0] == int.class && p[1] == int.class && p[2] == boolean.class) cImg = c; } }
            try { cDyn = dyn.getConstructor(Supplier.class, nat); dynKind = 1; } catch (NoSuchMethodException e) { cDyn = dyn.getConstructor(nat); dynKind = 0; }
            for (Method m : nat.getMethods()) { Class<?>[] p = m.getParameterTypes(); if ((m.getName().equals("setPixel") || m.getName().equals("setPixelABGR") || m.getName().equals("setPixelRGBA")) && p.length == 3 && p[0] == int.class && p[1] == int.class && p[2] == int.class) hSet = MethodHandles.publicLookup().unreflect(m); }
            mUpload = dyn.getMethod("upload");
            for (Method m : g.getClass().getMethods()) {
                Class<?>[] p = m.getParameterTypes(); if (p.length < 10 || p[0] != pipeC || p[1] != Identifier.class) continue;
                boolean ok = true; Class<?>[] want = {int.class, int.class, float.class, float.class, int.class, int.class, int.class, int.class, int.class, int.class};
                for (int i = 0; i < p.length - 2; i++) if (i >= want.length || p[i + 2] != want[i]) ok = false;
                if (ok && p.length == 10) mBlit10 = m; if (ok && p.length == 12) mBlit12 = m;
            }
            try { mGuiScale = mc.getWindow().getClass().getMethod("getGuiScale"); } catch (Throwable ignored) {}
            if (texManager == null || mRegister == null || cImg == null || hSet == null || (mBlit12 == null && mBlit10 == null)) throw new IllegalStateException("missing pieces");
            status = "Sharp (HD textures)"; return true;
        } catch (Throwable t) { broken = true; status = "Basic (blocky) - textures not available"; System.err.println("[phonemod] sharp pictures unavailable: " + t); return false; }
    }
    private static int guiScale() { try { return Math.max(1, (int) Math.round(((Number) mGuiScale.invoke(Minecraft.getInstance().getWindow())).doubleValue())); } catch (Throwable t) { return 2; } }

    /** Draws a picture sharply at x,y,w,h (GUI pixels). Returns false if the texture path is not usable (caller then draws rectangles). */
    static boolean draw(GuiGraphicsExtractor g, Media.Pic p, int x, int y, int w, int h) {
        if (w < 2 || h < 2 || !probe(g)) return false;
        try {
            int gs = guiScale(), dw = Math.min(1100, w * gs), dh = Math.min(1100, h * gs); String key = p.key + "@" + dw + "x" + dh; Dyn d = cache.get(key);
            if (d == null) {
                d = new Dyn(); d.w = dw; d.h = dh; d.img = cImg.newInstance(dw, dh, false);
                d.tex = dynKind == 1 ? cDyn.newInstance((Supplier<String>) () -> "phonemod", d.img) : cDyn.newInstance(d.img);
                d.id = Identifier.fromNamespaceAndPath("phonemod", "pic" + (counter++)); mRegister.invoke(texManager, d.id, d.tex); cache.put(key, d);
                while (cache.size() > 60) { var it = cache.entrySet().iterator(); var e = it.next(); it.remove(); free(e.getValue()); }
            }
            if (d.ver != p.ver) {
                int[] px = Media.resize(p.rgb, p.w, p.h, dw, dh); boolean swap = Phone.st.swapRB; Object img = d.img;
                for (int yy = 0; yy < dh; yy++) for (int xx = 0; xx < dw; xx++) { int c = px[yy * dw + xx]; int v = swap ? 0xFF000000 | (c & 255) << 16 | (c >> 8 & 255) << 8 | (c >> 16 & 255) : 0xFF000000 | c; hSet.invoke(img, xx, yy, v); }
                mUpload.invoke(d.tex); d.ver = p.ver;
            }
            if (mBlit12 != null) mBlit12.invoke(g, pipe, d.id, x, y, 0f, 0f, w, h, dw, dh, dw, dh);
            else if (Draw.pushScale(g, 1f / gs)) { mBlit10.invoke(g, pipe, d.id, x * gs, y * gs, 0f, 0f, dw, dh, dw, dh); Draw.popScale(); }
            else return false;
            return true;
        } catch (Throwable t) { broken = true; status = "Basic (blocky) - " + t.getClass().getSimpleName(); System.err.println("[phonemod] texture draw failed: " + t); return false; }
    }
    private static void free(Dyn d) { try { if (mRelease != null) mRelease.invoke(texManager, d.id); } catch (Throwable ignored) {} }
    /** Frees every texture whose picture key starts with the prefix (call when media is discarded or a call ends). */
    static void release(String prefix) { var it = cache.entrySet().iterator(); while (it.hasNext()) { var e = it.next(); if (e.getKey().startsWith(prefix)) { it.remove(); free(e.getValue()); } } }
}
