package com.phonemod;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/** Everything drawn over the game while the phone is closed: ring banner, call bar, recording, countdown, minimap, and the FaceTime phone in your off-hand. */
final class Hud {
    private Hud() {}
    static final MapView mini = new MapView(28, 28);

    static void register() { HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, Identifier.fromNamespaceAndPath("phonemod", "hud"), Hud::render); }

    private static void pill(GuiGraphicsExtractor g, Font f, String s, int cx, int y, int bg, int fg) {
        int w = f.width(s) + 16; Draw.round(g, cx - w / 2, y, w, 14, 7, bg); g.text(f, s, cx - w / 2 + 8, y + 3, fg, false);
    }
    private static String clock(int secs) { return String.format("%d:%02d", secs / 60, secs % 60); }

    static void render(GuiGraphicsExtractor g, DeltaTracker dt) {
        Minecraft mc = Minecraft.getInstance(); if (mc.level == null || mc.player == null) return;
        Draw.probe(g); Capture.pump();
        if (mc.gui.screen() instanceof PhoneScreen) return;
        Font f = mc.font; int W = mc.getWindow().getGuiScaledWidth(), H = mc.getWindow().getGuiScaledHeight(); long now = System.currentTimeMillis();
        if (Phone.st.minimap && Phone.mapOn()) minimap(g, f, mc);
        int cx = W / 2, y = 4;
        Capture.PhotoJob pj = Capture.photo;
        if (pj != null) {
            long left = pj.fireAt - now; String n = left > 0 ? String.valueOf((left + 999) / 1000) : "";
            Draw.text(g, f, n, cx - Draw.width(f, n, 4f) / 2, H / 2 - 18, 0xFFFFFFFF, 4f);
            pill(g, f, pj.front ? "Selfie in " + (left > 0 ? (left + 999) / 1000 : 0) : "Photo", cx, y, 0xCC000000, 0xFFFFFFFF); y += 17;
        }
        Capture.VideoJob vj = Capture.video;
        if (vj != null) { pill(g, f, "REC " + clock((int) ((now - vj.start) / 1000)) + "  (H to stop)", cx, y, 0xDDB00020, 0xFFFFFFFF); y += 17; }
        Calls.Session s = Calls.cur;
        if (s != null) {
            if (Calls.ringing()) {
                float e = (float) Math.min(1, (now - s.created) / 250.0); int by = (int) (-20 + 24 * (1 - Math.pow(1 - e, 3)));
                String who = Phone.nameOf(s.inviter) + (s.members.size() > 1 ? " +" + (s.members.size() - 1) : "");
                String l1 = who + " - " + (s.video ? "FaceTime" : "calling you"), l2 = "H answer   P open phone";
                int w = Math.max(f.width(l1), f.width(l2)) + 20; Draw.round(g, cx - w / 2, by, w, 26, 10, 0xEE111111); Draw.round(g, cx - w / 2, by, 4, 26, 2, Theme.GREEN);
                g.text(f, l1, cx - w / 2 + 10, by + 4, 0xFFFFFFFF, false); g.text(f, l2, cx - w / 2 + 10, by + 15, 0xFF9A9AA0, false);
            } else {
                String t = s.active ? Calls.title(s) + "  " + clock(s.seconds()) + (Calls.muted() ? "  MUTED" : "") : "Calling " + Calls.title(s) + "...";
                pill(g, f, t, cx, y, Calls.muted() ? 0xDDB00020 : 0xDD1F8A3C, 0xFFFFFFFF); y += 17;
            }
        }
        if (s != null && s.active && s.video && mc.player.getOffhandItem().isEmpty()) offhandPhone(g, f, s, W, H, mc);
    }

    // ---- the phone held in your off-hand during FaceTime (only when that hand is empty) ----
    private static boolean leftHanded(Minecraft mc) {
        try { Object o = Capture.member(Capture.member(mc, "options"), "mainHand"); return String.valueOf(o.getClass().getMethod("get").invoke(o)).toLowerCase().contains("left"); } catch (Throwable t) { return false; }
    }
    private static void offhandPhone(GuiGraphicsExtractor g, Font f, Calls.Session s, int W, int H, Minecraft mc) {
        boolean offLeft = !leftHanded(mc); int ph = Math.min(H * 60 / 100, 240), pw = ph * 10 / 19, cx = offLeft ? W * 27 / 100 : W * 73 / 100, x = cx - pw / 2, y = H - ph + 40;
        int skin = 0xFFD9A066, skin2 = 0xFFB9824B;
        for (int i = 0; i < 4; i++) Draw.round(g, offLeft ? x - 7 : x + pw - 1, y + ph - 96 + i * 17, 9, 14, 4, i % 2 == 0 ? skin : skin2);   // fingers wrapped round the side
        Draw.round(g, x - 3, y - 3, pw + 6, ph + 6, 13, 0xFF1B1B1E); Draw.round(g, x, y, pw, ph, 11, 0xFF000000); Draw.round(g, x + pw / 2 - 11, y + 4, 22, 5, 2, 0xFF1B1B1E);
        Draw.round(g, offLeft ? x + pw - 9 : x - 3, y + ph - 120, 12, 28, 6, skin);                                                                         // thumb on the screen edge
        String clk = clock(s.seconds()); g.text(f, clk, x + 7, y + 13, 0xFFFFFFFF, false);
        java.util.List<java.util.UUID> mem = new java.util.ArrayList<>(s.members); int n = Math.max(1, Math.min(2, mem.size()));
        int top = y + 26, avail = ph - 40 - 52, th = Math.min(avail / n - 3, (pw - 8) * 4 / 3), tw = th * 3 / 4;
        for (int i = 0; i < Math.min(2, mem.size()); i++) {
            java.util.UUID u = mem.get(i); int ty = top + i * (th + 3), tx = x + (pw - tw) / 2; Draw.round(g, tx, ty, tw, th, 6, 0xFF1C1C20);
            Media.Pic p = s.rPic.get(u);
            if (p != null) Draw.pic(g, p, tx, ty, tw, th); else Draw.head(g, f, u, Phone.nameOf(u), tx + tw / 2 - 12, ty + th / 2 - 12, 24);
            String nm = Phone.nameOf(u); if (f.width(nm) > tw - 6) nm = f.plainSubstrByWidth(nm, tw - 6); Draw.round(g, tx + 2, ty + th - 11, f.width(nm) + 6, 10, 3, 0xAA000000); g.text(f, nm, tx + 5, ty + th - 9, 0xFFFFFFFF, false);
            if (i == 0 && s.myPic != null) { int mw = tw / 3, mh = mw * 4 / 3; Draw.round(g, tx + tw - mw - 4, ty + 3, mw + 2, mh + 2, 3, 0xFFFFFFFF); Draw.pic(g, s.myPic, tx + tw - mw - 3, ty + 4, mw, mh); }
        }
        String st = Calls.muted() ? "MUTED" : (Phone.offhandFree() ? (s.camBack ? "Back camera" : "Front camera") : "Back camera"); g.text(f, st, x + (pw - f.width(st)) / 2, y + ph - 56, Calls.muted() ? 0xFFFF453A : 0xFF9A9AA0, false);
    }

    // ---- minimap + directions, top-left ----
    private static void minimap(GuiGraphicsExtractor g, Font f, Minecraft mc) {
        double px = mc.player.getX(), pz = mc.player.getZ(); int cell = 2, x0 = 6, y0 = 6, size = 28 * cell;
        mini.tick(mc.level, (int) Math.floor(px), (int) Math.floor(pz), (int) mc.player.getY(), 2, 4);
        Draw.round(g, x0 - 3, y0 - 3, size + 6, size + 6, 7, 0xCC000000);
        if (mini.ready) Draw.rects(g, mini.rects, x0 + (mini.curCx - px) / mini.curStep * cell, y0 + (mini.curCz - pz) / mini.curStep * cell, cell, cell, x0, y0, x0 + size, y0 + size);
        double cxm = x0 + size / 2.0, cym = y0 + size / 2.0, k = cell / (double) mini.curStep; String dim = Phone.dimId(mc);
        for (var e : Phone.friendPos.entrySet()) { var p = e.getValue(); if (System.currentTimeMillis() - p.t() < 6000 && p.dim().equals(dim)) dot(g, cxm + (p.x() - px) * k, cym + (p.z() - pz) * k, x0, y0, size, 0xFF30D158); }
        for (Phone.Wp w : Phone.waypoints()) if (w.dim.equals(dim)) dot(g, cxm + (w.x - px) * k, cym + (w.z - pz) * k, x0, y0, size, 0xFFFF453A);
        double yaw = Math.toRadians(mc.player.getYRot()); int tx = (int) (cxm - Math.sin(yaw) * 4), tz = (int) (cym + Math.cos(yaw) * 4);
        Draw.fill(g, (int) cxm - 2, (int) cym - 2, 5, 5, 0xFF000000); Draw.fill(g, (int) cxm - 1, (int) cym - 1, 3, 3, 0xFFFFFFFF); Draw.fill(g, tx, tz, 2, 2, 0xFFFFD60A);
        g.text(f, "N", x0 + size / 2 - 2, y0 + 1, 0xFFFFFFFF, false);
        double[] t = Phone.navPos(); Phone.Nav nav = Phone.nav;
        if (nav != null && t != null && (nav.friend != null || nav.dim.equals(dim))) {
            double dx = t[0] - px, dz = t[1] - pz; int dist = (int) Math.sqrt(dx * dx + dz * dz);
            double ang = Math.atan2(dz, dx); int ax = (int) (cxm + Math.cos(ang) * (size / 2.0 - 5)), az = (int) (cym + Math.sin(ang) * (size / 2.0 - 5));
            Draw.fill(g, ax - 2, az - 2, 5, 5, 0xFFFF9F0A);
            String label = (nav.name.length() > 9 ? nav.name.substring(0, 9) : nav.name) + " " + dist + "m";
            Draw.round(g, x0 - 3, y0 + size + 5, f.width(label) + 8, 12, 5, 0xCC000000); g.text(f, label, x0 + 1, y0 + size + 8, 0xFFFF9F0A, false);
            if (dist < 4) Phone.nav = null;
        }
    }
    private static void dot(GuiGraphicsExtractor g, double x, double z, int x0, int y0, int size, int c) {
        int ix = (int) Math.max(x0 + 1, Math.min(x0 + size - 4, x)), iz = (int) Math.max(y0 + 1, Math.min(y0 + size - 4, z));
        Draw.fill(g, ix - 1, iz - 1, 4, 4, 0xFF000000); Draw.fill(g, ix, iz, 2, 2, c);
    }
}
