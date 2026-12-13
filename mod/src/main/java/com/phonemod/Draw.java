package com.phonemod;

import java.lang.reflect.Method;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.DefaultPlayerSkin;

/** Every low-level drawing call lives here, so a Minecraft rename means ONE file to fix. */
final class Draw {
    private Draw() {}

    // ---- text scaling (uses the pose stack through reflection; if that is not available text stays at normal size) ----
    private static boolean probed, scaleOk; private static Method mPose, mPush, mPop, mScale; private static Object pose;
    static void probe(GuiGraphicsExtractor g) {
        if (probed) return; probed = true;
        try {
            mPose = g.getClass().getMethod("pose"); pose = mPose.invoke(g); Class<?> c = pose.getClass();
            mPush = c.getMethod("pushMatrix"); mPop = c.getMethod("popMatrix"); mScale = c.getMethod("scale", float.class, float.class);
            mPush.invoke(pose); mScale.invoke(pose, 1f, 1f); mPop.invoke(pose); scaleOk = true;
        } catch (Throwable t) { scaleOk = false; }
    }
    static boolean scaleSupported() { return scaleOk; }
    /** Text size multiplier chosen in Settings (1.0 if scaling is not available). */
    static float ts() { return 1f; }

    // ---- pose scaling used by texture drawing ----
    static boolean pushScale(GuiGraphicsExtractor g, float f) { if (!scaleOk) return false; try { mPush.invoke(pose); mScale.invoke(pose, f, f); return true; } catch (Throwable t) { return false; } }
    static void popScale() { try { mPop.invoke(pose); } catch (Throwable ignored) {} }

    // ---- left mouse button state (polled, used to drag the map) ----
    private static Method mDown, mHandle; private static boolean mouseProbed;
    static boolean mouseDown() {
        try {
            Object win = Minecraft.getInstance().getWindow();
            if (!mouseProbed) { mouseProbed = true; for (Method m : win.getClass().getMethods()) if (m.getParameterCount() == 0 && m.getReturnType() == long.class && (m.getName().equals("handle") || m.getName().equals("getWindow"))) mHandle = m; mDown = Class.forName("org.lwjgl.glfw.GLFW").getMethod("glfwGetMouseButton", long.class, int.class); }
            return mHandle != null && mDown != null && ((Number) mDown.invoke(null, (long) mHandle.invoke(win), 0)).intValue() == 1;
        } catch (Throwable t) { return false; }
    }

    static void fill(GuiGraphicsExtractor g, int x, int y, int w, int h, int c) { if (w > 0 && h > 0) g.fill(x, y, x + w, y + h, c); }

    static void round(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int c, boolean top, boolean bottom) {
        if (w <= 0 || h <= 0) return;
        r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
        for (int i = 0; i < r; i++) {
            double d = r - i - 0.5; int inset = r - (int) Math.round(Math.sqrt(Math.max(0, r * r - d * d)));
            if (top) g.fill(x + inset, y + i, x + w - inset, y + i + 1, c); else g.fill(x, y + i, x + w, y + i + 1, c);
            if (bottom) g.fill(x + inset, y + h - i - 1, x + w - inset, y + h - i, c); else g.fill(x, y + h - i - 1, x + w, y + h - i, c);
        }
        g.fill(x, y + r, x + w, y + h - r, c);
    }
    static void round(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int c) { round(g, x, y, w, h, r, c, true, true); }
    /** Paints the area OUTSIDE rounded corners with a colour (turns a rectangle into a rounded one on top of anything). */
    static void cornerMask(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int c) {
        for (int i = 0; i < r; i++) {
            double d = r - i - 0.5; int inset = r - (int) Math.round(Math.sqrt(Math.max(0, r * r - d * d)));
            if (inset <= 0) continue;
            g.fill(x, y + i, x + inset, y + i + 1, c); g.fill(x + w - inset, y + i, x + w, y + i + 1, c);
            g.fill(x, y + h - i - 1, x + inset, y + h - i, c); g.fill(x + w - inset, y + h - i - 1, x + w, y + h - i, c);
        }
    }
    static void circle(GuiGraphicsExtractor g, int cx, int cy, int r, int c) { round(g, cx - r, cy - r, r * 2, r * 2, r, c); }

    /** Text with an explicit scale (1 = normal). */
    static void text(GuiGraphicsExtractor g, Font f, String s, int x, int y, int c, float sc) {
        if (sc == 1f || !scaleOk) { g.text(f, s, x, y, c, false); return; }
        try { mPush.invoke(pose); mScale.invoke(pose, sc, sc); g.text(f, s, Math.round(x / sc), Math.round(y / sc), c, false); mPop.invoke(pose); }
        catch (Throwable t) { scaleOk = false; g.text(f, s, x, y, c, false); }
    }
    static int width(Font f, String s, float sc) { return Math.round(f.width(s) * (scaleOk ? sc : 1f)); }
    static int height(float sc) { return Math.round(9 * (scaleOk ? sc : 1f)); }

    static int lerp(int a, int b, float t) {
        int r = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t), gg = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t), bb = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return 0xFF000000 | r << 16 | gg << 8 | bb;
    }
    static int alpha(int argb, float a) { return ((int) (255 * Math.max(0, Math.min(1, a))) << 24) | (argb & 0xFFFFFF); }

    /** Draws merged rectangles (x,y,w,h,rgb) scaled by sx/sy, clipped to a box. */
    static void rects(GuiGraphicsExtractor g, int[] r, double ox, double oy, double sx, double sy, int cx1, int cy1, int cx2, int cy2) {
        if (r == null) return;
        for (int i = 0; i + 4 < r.length; i += 5) {
            int x1 = (int) Math.floor(ox + r[i] * sx), y1 = (int) Math.floor(oy + r[i + 1] * sy), x2 = (int) Math.floor(ox + (r[i] + r[i + 2]) * sx), y2 = (int) Math.floor(oy + (r[i + 1] + r[i + 3]) * sy);
            if (x2 <= x1) x2 = x1 + 1; if (y2 <= y1) y2 = y1 + 1;
            x1 = Math.max(x1, cx1); y1 = Math.max(y1, cy1); x2 = Math.min(x2, cx2); y2 = Math.min(y2, cy2);
            if (x2 > x1 && y2 > y1) g.fill(x1, y1, x2, y2, 0xFF000000 | r[i + 4]);
        }
    }

    /** Sharp texture if possible, blocky rectangles otherwise. */
    static void pic(GuiGraphicsExtractor g, Media.Pic p, int x, int y, int w, int h) {
        if (!Tex.draw(g, p, x, y, w, h)) rects(g, p.rects(), x, y, w / (double) p.w, h / (double) p.h, x, y, x + w, y + h);
    }

    // ---- player faces ----
    static PlayerInfo info(UUID id) { var conn = Minecraft.getInstance().getConnection(); return conn == null ? null : conn.getPlayerInfo(id); }
    static boolean hasSkin(UUID id) { return info(id) != null; }
    static void head(GuiGraphicsExtractor g, Font f, UUID id, String name, int x, int y, int size) {
        PlayerInfo info = info(id);
        if (info != null) { PlayerFaceExtractor.extractRenderState(g, info.getSkin(), x, y, size); return; }
        round(g, x, y, size, size, size / 2, lerp(0xFF5E5CE6, 0xFFFF375F, (Math.abs(name.hashCode()) % 255) / 255f));
        String ini = name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase();
        float sc = size >= 28 ? 1.5f : 1f; text(g, f, ini, x + (size - width(f, ini, sc)) / 2, y + (size - height(sc)) / 2, 0xFFFFFFFF, sc);
    }
    static void selfHead(GuiGraphicsExtractor g, int x, int y, int size) {
        var p = Minecraft.getInstance().player; if (p == null) return;
        PlayerInfo info = info(p.getUUID());
        PlayerFaceExtractor.extractRenderState(g, info != null ? info.getSkin() : DefaultPlayerSkin.get(p.getUUID()), x, y, size);
    }
}
