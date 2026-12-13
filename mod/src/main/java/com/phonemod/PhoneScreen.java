package com.phonemod;

import java.io.File;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

/** The iPhone-style phone. Immediate-mode UI: every frame draws the page and registers its tap targets. */
public class PhoneScreen extends Screen {
    enum P { HOME, PHONE, FACETIME, MESSAGES, CHAT, GROUPINFO, PICK, FRIENDS, CONTACTS, CONTACT, BLOCKED, CAMERA, GALLERY, VIEWER, MAPS, SETTINGS, WALLPAPERS, RELAY, CALL }
    enum Pick { NEW_GROUP, ADD_GROUP, ADD_CALL, SHARE_PIN }
    private record Hit(int x, int y, int w, int h, Runnable r) {}
    private record App(String name, P page, int c1, int c2, int icon) {}
    private static final App[] APPS = {
        new App("Maps", P.MAPS, 0xFF5AC8FA, 0xFF0A84FF, 4), new App("Friends", P.FRIENDS, 0xFFFF9F0A, 0xFFFF6A00, 5), new App("Contacts", P.CONTACTS, 0xFFC4A57B, 0xFF8A6D45, 6), new App("Settings", P.SETTINGS, 0xFF8E8E93, 0xFF48484A, 7),
        new App("Gallery", P.GALLERY, 0xFFFF6B9D, 0xFFB5179E, 8),
        new App("Phone", P.PHONE, 0xFF34C759, 0xFF1E8E3E, 0), new App("Messages", P.MESSAGES, 0xFF4CD964, 0xFF1F9D45, 1), new App("FaceTime", P.FACETIME, 0xFF34C759, 0xFF1E8E3E, 2), new App("Camera", P.CAMERA, 0xFF8E8E93, 0xFF3A3A3C, 3)};
    private static final int[] ZOOM = {1, 2, 4, 8, 16};
    private static final int BEZEL = 0xFF2C2C2E;

    // layout & frame state
    private int pw, ph, px, py, top, bottom; private float sc = 1f; private boolean live = true;
    private P page = P.HOME, animPage = P.HOME; private int anim; private long animStart; private App animApp;
    private final Map<P, int[]> iconRect = new HashMap<>();
    private final List<Hit> hits = new ArrayList<>();
    private int scroll, maxScroll, tab;
    // selections
    private String conv, selMedia; private int selMediaType; private UUID sel; private Phone.Wp selWp; private Pick pick; private final Set<UUID> picked = new LinkedHashSet<>();
    private boolean galleryFromCamera, viewerFromChat; private double panX, panZ; private boolean dragging, wasDown; private int lastMx, lastMy, curMx, curMy, sheetTop = 9999; private List<Hit> prevHits = new ArrayList<>();
    private boolean gallerySend, camVideo, camFront = true, pinsTab, friendsTab; private int mapTab, zoomIdx = 1;
    private String confirmText; private Runnable confirmAct;
    private long viewStart; private boolean viewPlaying;
    // input
    private EditBox input; private String inputKey = ""; private Runnable onEnter = () -> {}; private String placeholder = "";
    private MapView map; private List<File> wallList = new ArrayList<>(); private boolean naming;

    public PhoneScreen() { super(Component.literal("Phone")); if (Calls.cur != null) page = P.CALL; }

    @Override protected void init() {
        ph = Math.min(380, height - 6); pw = Math.min(ph * 9 / 19, width - 6); px = (width - pw) / 2; py = (height - ph) / 2; bottom = py + ph - 18; top = py + 46;
        input = null; inputKey = ""; clearWidgets();
        int cols = Math.max(20, pw / 3), rows = Math.max(20, (bottom - (py + 44)) / 3); map = new MapView(cols, rows);
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { Clip.stop(); super.onClose(); }

    // =============== primitives ===============
    private void fill(GuiGraphicsExtractor g, int x, int y, int w, int h, int c) { Draw.fill(g, x, y, w, h, c); }
    private void rr(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int c) { Draw.round(g, x, y, w, h, r, c); }
    /** Every piece of text is clipped to the phone: it can never run past the screen edge. */
    private void txt(GuiGraphicsExtractor g, String s, int x, int y, int c) { txt(g, s, x, y, c, 1f); }
    private void txt(GuiGraphicsExtractor g, String s, int x, int y, int c, float k) {
        int max = px + pw - 7 - x; if (max < 6 || s == null) return;
        if (tw(s, k) > max) { while (s.length() > 1 && tw(s + "…", k) > max) s = s.substring(0, s.length() - 1); s = s + "…"; }
        Draw.text(g, font, s, x, y, c, sc * k);
    }
    private int tw(String s) { return Draw.width(font, s, sc); }
    private int tw(String s, float k) { return Draw.width(font, s, sc * k); }
    private int th() { return Draw.height(sc); }
    private void ctr(GuiGraphicsExtractor g, String s, int cx, int y, int c) { s = fit(s, pw - 14); int x = Math.max(px + 6, Math.min(px + pw - 6 - tw(s), cx - tw(s) / 2)); txt(g, s, x, y, c); }
    private void rgt(GuiGraphicsExtractor g, String s, int rx, int y, int c) { s = fit(s, Math.max(10, rx - (px + 6))); txt(g, s, rx - tw(s), y, c); }
    private String fit(String s, int mw) { if (s == null) return ""; if (tw(s) <= mw) return s; while (s.length() > 1 && tw(s + "…") > mw) s = s.substring(0, s.length() - 1); return s + "…"; }
    private void tap(int x, int y, int w, int h, Runnable r) { if (live) hits.add(new Hit(x, y, w, h, r)); }
    private int rowH() { return Math.max(30, 2 * th() + 10); }
    private boolean vis(int y, int h) { return y >= top - 1 && y + h <= bottom + 1; }
    private void setMax(int contentH) { maxScroll = Math.max(0, contentH - (bottom - top)); scroll = Math.max(0, Math.min(scroll, maxScroll)); }

    private void btn(GuiGraphicsExtractor g, String label, int x, int y, int w, int h, int bg, int fg, Runnable r) {
        rr(g, x, y, w, h, Math.min(h / 2, 9), bg); ctr(g, fit(label, w - 6), x + w / 2, y + (h - th()) / 2, fg); tap(x, y, w, h, r);
    }
    private int pillBtn(GuiGraphicsExtractor g, String label, int rightX, int y, int bg, int fg, Runnable r) { int w = tw(label) + 12, h = th() + 7; btn(g, label, rightX - w, y, w, h, bg, fg, r); return rightX - w - 4; }
    private void toggle(GuiGraphicsExtractor g, int x, int y, boolean on) { rr(g, x, y, 26, 14, 7, on ? Theme.GREEN : Theme.card2()); rr(g, x + (on ? 13 : 1), y + 1, 12, 12, 6, 0xFFFFFFFF); }
    private void seg(GuiGraphicsExtractor g, int x, int y, int w, String[] labels, int selected, java.util.function.IntConsumer set) {
        int h = th() + 8; rr(g, x, y, w, h, 7, Theme.card2()); int cw = w / labels.length;
        for (int i = 0; i < labels.length; i++) { int cx = x + i * cw; if (i == selected) rr(g, cx + 2, y + 2, cw - 4, h - 4, 6, Theme.card()); ctr(g, fit(labels[i], cw - 6), cx + cw / 2, y + 4, Theme.text()); final int k = i; tap(cx, y, cw, h, () -> { set.accept(k); scroll = 0; }); }
    }
    private void bg(GuiGraphicsExtractor g) { rr(g, px, py, pw, ph, 19, Theme.bg()); }
    private void card(GuiGraphicsExtractor g, int x, int y, int w, int h) { rr(g, x, y, w, h, 9, Theme.card()); }
    private void sectionTitle(GuiGraphicsExtractor g, String s, int y) { txt(g, s.toUpperCase(), px + 14, y, Theme.sub(), 0.85f); }
    private void avatar(GuiGraphicsExtractor g, UUID u, String name, int x, int y, int size, boolean dot) {
        Draw.head(g, font, u, name, x, y, size);
        if (dot) { Draw.circle(g, x + size - 2, y + size - 2, 4, Theme.bg()); Draw.circle(g, x + size - 2, y + size - 2, 3, Theme.GREEN); }
    }
    private String fmtTime(long t) {
        LocalDateTime d = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(t), ZoneId.systemDefault());
        return d.toLocalDate().equals(LocalDate.now()) ? String.format("%d:%02d", d.getHour(), d.getMinute()) : d.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + " " + d.getDayOfMonth();
    }
    private List<String> wrap(String s, int mw) {
        List<String> out = new ArrayList<>(); StringBuilder line = new StringBuilder();
        for (String word : s.split(" ")) {
            while (tw(word) > mw && word.length() > 1) { int n = word.length(); while (n > 1 && tw(word.substring(0, n)) > mw) n--; if (line.length() > 0) { out.add(line.toString()); line.setLength(0); } out.add(word.substring(0, n)); word = word.substring(n); }
            String t = line.length() == 0 ? word : line + " " + word;
            if (tw(t) > mw && line.length() > 0) { out.add(line.toString()); line = new StringBuilder(word); } else { line = new StringBuilder(t); }
        }
        if (line.length() > 0 || out.isEmpty()) out.add(line.toString()); return out;
    }

    /** Navigation bar. large=true draws a big iOS-style title under the bar. */
    private void nav(GuiGraphicsExtractor g, String title, P back, String right, Runnable rightAct, boolean large) {
        int y = py + 28;
        if (back != null) { txt(g, "‹ Back", px + 12, y, Theme.accent()); tap(px + 6, y - 4, tw("‹ Back") + 12, th() + 10, () -> go(back)); }
        if (right != null) { rgt(g, right, px + pw - 12, y, Theme.accent()); tap(px + pw - 16 - tw(right), y - 4, tw(right) + 16, th() + 10, rightAct); }
        if (large) { txt(g, title, px + 14, y + th() + 5, Theme.text(), 1.5f); top = y + th() + 5 + Draw.height(sc * 1.5f) + 6; }
        else { ctr(g, fit(title, pw - 100), px + pw / 2, y, Theme.text()); top = py + 46; }
    }

    // =============== input box ===============
    private void ensureInput(String key, int x, int y, int w, String hint, Runnable enter) {
        placeholder = hint; onEnter = enter;
        if (input != null && key.equals(inputKey)) return;
        clearWidgets(); input = new EditBox(font, x + 6, y + 3, w - 12, 12, CommonComponents.EMPTY); input.setBordered(false); input.setMaxLength(200); input.setTextColor(Theme.text()); addWidget(input); setFocused(input); input.setFocused(true); inputKey = key;
    }
    private void dropInput() { if (input != null) { clearWidgets(); input = null; inputKey = ""; } }
    private String inputText() { return input == null ? "" : input.getValue().trim(); }
    private void inputClear() { if (input != null) input.setValue(""); }
    private void drawInput(GuiGraphicsExtractor g, int x, int y, int w) { rr(g, x, y, w, 18, 9, Theme.card2()); if (input != null && input.getValue().isEmpty()) txt(g, fit(placeholder, w - 14), x + 8, y + 5, Theme.sub(), 0.9f); }

    // =============== navigation & animation ===============
    private void go(P next) {
        if (next == page) return;
        if (page == P.HOME) { gallerySend = false; galleryFromCamera = false; }
        scroll = 0; maxScroll = 0; tab = 0; Clip.stop(); dropInput(); if (next == P.WALLPAPERS) wallList = Theme.wallFiles();
        if (next == P.HOME && page != P.HOME && iconRect.containsKey(page)) { animPage = page; animApp = appFor(page); anim = animApp != null ? 4 : 1; }
        else if (page == P.HOME && iconRect.containsKey(next)) { animApp = appFor(next); anim = animApp != null ? 3 : 1; }
        else anim = 1;
        animStart = System.currentTimeMillis(); page = next;
    }
    private App appFor(P p) { for (App a : APPS) if (a.page == p) return a; return null; }
    private P parentOf(P p) {
        return switch (p) { case CHAT -> P.MESSAGES; case GROUPINFO -> P.CHAT; case CONTACT -> P.CONTACTS; case BLOCKED -> P.CONTACTS; case GALLERY -> gallerySend ? P.CHAT : galleryFromCamera ? P.CAMERA : P.HOME; case VIEWER -> P.GALLERY; case WALLPAPERS, RELAY -> P.SETTINGS; default -> P.HOME; };
    }

    // =============== frame ===============
    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
        super.extractRenderState(g, mx, my, dt); Draw.probe(g); sc = 1f; prevHits = new ArrayList<>(hits); hits.clear(); curMx = mx; curMy = my; long now = System.currentTimeMillis();
        if (Calls.cur == null && page == P.CALL) page = P.HOME;
        if (Calls.ringing() && page == P.HOME) { animStart = now; anim = 1; page = P.CALL; }
        double t = anim == 0 ? 1 : Math.min(1, (now - animStart) / (anim >= 3 ? 280.0 : 150.0)); live = t >= 1 && confirmAct == null; if (t >= 1) anim = 0;
        rr(g, px - 3, py - 3, pw + 6, ph + 6, 24, BEZEL);
        P show = page;
        if (anim == 3 && t < 0.45) show = P.HOME; else if (anim == 4 && t < 0.5) show = animPage;
        drawPage(g, show, mx, my);
        statusBar(g, show == P.HOME);
        if (anim == 1) rr(g, px, py, pw, ph, 19, Draw.alpha(Theme.bg(), (float) (1 - t)));
        if ((anim == 3 || anim == 4) && animApp != null) {
            int[] ic = iconRect.get(animApp.page); if (ic == null) ic = new int[]{px + pw / 2 - 16, py + ph / 2, 32, 32};
            double k; float a;
            if (anim == 3) { if (t < 0.45) { k = ease(t / 0.45); a = 1f; } else { k = 1; a = (float) (1 - (t - 0.45) / 0.55); } }
            else { if (t < 0.5) { k = 1; a = (float) (t * 2); } else { k = 1 - ease((t - 0.5) * 2); a = (float) (1 - (t - 0.5) * 2 * 0.8); } }
            int rx = (int) (ic[0] + (px - ic[0]) * k), ry = (int) (ic[1] + (py - ic[1]) * k), rw = (int) (ic[2] + (pw - ic[2]) * k), rh = (int) (ic[3] + (ph - ic[3]) * k);
            rr(g, rx, ry, rw, rh, (int) (9 + 10 * k), Draw.alpha(animApp.c1, Math.max(0f, a)));
        }
        if (confirmAct != null) confirmOverlay(g);
        if (input != null && live) input.extractRenderState(g, mx, my, dt);
        if (page != P.HOME) { rr(g, px + pw / 2 - 20, py + ph - 8, 40, 3, 2, Theme.text()); }
        else rr(g, px + pw / 2 - 20, py + ph - 8, 40, 3, 2, 0xFFFFFFFF);
        if (page != P.CALL && page != P.HOME) tap(px + pw / 2 - 34, py + ph - 16, 68, 14, () -> go(P.HOME));
        if (page == P.CALL) tap(px + pw / 2 - 34, py + ph - 16, 68, 14, () -> go(P.HOME));
    }
    private static double ease(double t) { return 1 - Math.pow(1 - Math.max(0, Math.min(1, t)), 3); }

    private void statusBar(GuiGraphicsExtractor g, boolean onHome) {
        int c = onHome ? 0xFFFFFFFF : Theme.text(); LocalTime t = LocalTime.now(); Calls.Session s = Calls.cur;
        int iw = s != null ? 74 : 44; rr(g, px + pw / 2 - iw / 2, py + 5, iw, 13, 6, s != null && s.active ? 0xFF1F8A3C : 0xFF000000);
        if (s != null) { String l = s.active ? Draw.width(font, "x", 1f) > 0 ? String.format("%d:%02d", s.seconds() / 60, s.seconds() % 60) : "" : "calling"; Draw.text(g, font, l, px + pw / 2 - font.width(l) / 2, py + 8, 0xFFFFFFFF, 1f); }
        Draw.text(g, font, String.format("%d:%02d", t.getHour(), t.getMinute()), px + 14, py + 8, c, 1f);
        for (int i = 0; i < 4; i++) fill(g, px + pw - 52 + i * 3, py + 14 - i * 2, 2, 2 + i * 2, c);
        Draw.circle(g, px + pw - 59, py + 12, 2, Phone.relay.authed ? Theme.GREEN : Theme.RED);
        rr(g, px + pw - 36, py + 7, 20, 9, 3, c); rr(g, px + pw - 35, py + 8, 18, 7, 2, onHome ? 0xFF222222 : Theme.bg()); rr(g, px + pw - 35, py + 8, 13, 7, 2, Theme.GREEN);
    }
    private void confirmOverlay(GuiGraphicsExtractor g) {
        hits.clear(); rr(g, px, py, pw, ph, 19, 0x99000000); int w = pw - 36, h = 74, x = px + 18, y = py + ph / 2 - h / 2; rr(g, x, y, w, h, 12, Theme.card());
        List<String> ls = wrap(confirmText, w - 16); int ty = y + 8; for (String l : ls) { ctr(g, l, x + w / 2, ty, Theme.text()); ty += th() + 1; }
        boolean was = live; live = true;
        btn(g, "Cancel", x + 8, y + h - 24, w / 2 - 12, 18, Theme.card2(), Theme.text(), () -> confirmAct = null);
        btn(g, "Confirm", x + w / 2 + 4, y + h - 24, w / 2 - 12, 18, Theme.RED, 0xFFFFFFFF, () -> { Runnable r = confirmAct; confirmAct = null; r.run(); });
        live = was;
    }
    private void ask(String text, Runnable act) { confirmText = text; confirmAct = act; }

    private void drawPage(GuiGraphicsExtractor g, P p, int mx, int my) {
        if (p != P.HOME) bg(g);
        switch (p) {
            case HOME -> home(g); case PHONE -> pagePhone(g); case FACETIME -> pageFaceTime(g); case MESSAGES -> pageMessages(g); case CHAT -> pageChat(g); case GROUPINFO -> pageGroupInfo(g); case PICK -> pagePick(g);
            case FRIENDS -> pageFriends(g); case CONTACTS -> pageContacts(g); case CONTACT -> pageContact(g); case BLOCKED -> pageBlocked(g); case CAMERA -> pageCamera(g); case GALLERY -> pageGallery(g); case VIEWER -> pageViewer(g);
            case MAPS -> pageMaps(g); case SETTINGS -> pageSettings(g); case WALLPAPERS -> pageWallpapers(g); case RELAY -> pageRelay(g); case CALL -> pageCall(g);
        }
    }

    // =============== wallpapers ===============
    private void drawWall(GuiGraphicsExtractor g, int x, int y, int w, int h, int idx, String file, int radius) {
        int[] cr = idx < 0 ? Theme.imageRects(file) : null;
        if (cr != null) Draw.rects(g, cr, x, y, w / (double) Theme.WW, h / (double) Theme.WH, x, y, x + w, y + h);
        else {
            Theme.Wall wl = Theme.WALLS[Math.max(0, Math.min(Theme.WALLS.length - 1, idx))]; int bands = 24;
            for (int b = 0; b < bands; b++) { int y1 = y + b * h / bands, y2 = y + (b + 1) * h / bands; fill(g, x, y1, w, y2 - y1, Theme.grad(wl.stops(), b / (float) (bands - 1))); }
            int d = wl.deco(), a = 0x22FFFFFF;
            if (d == 1) { Draw.circle(g, x + w * 3 / 4, y + h / 4, w / 3, a); Draw.circle(g, x + w / 4, y + h * 2 / 3, w / 4, a); Draw.circle(g, x + w * 4 / 5, y + h * 5 / 6, w / 6, a); }
            else if (d == 2) { for (int i = 0; i < 6; i++) fill(g, x, y + h / 6 * i + h / 12, w, Math.max(1, h / 40), a); }
            else { for (int i = 0; i < 8; i++) for (int j = 0; j < 12; j++) fill(g, x + w * (i * 2 + 1) / 16, y + h * (j * 2 + 1) / 24, Math.max(1, w / 60), Math.max(1, w / 60), 0x33FFFFFF); }
        }
        Draw.cornerMask(g, x, y, w, h, radius, BEZEL);
    }

    // =============== home ===============
    private void home(GuiGraphicsExtractor g) {
        drawWall(g, px, py, pw, ph, Phone.st.wallpaper, Phone.st.wallFile, 19);
        LocalTime t = LocalTime.now(); String ts = String.format("%d:%02d", t.getHour(), t.getMinute()); float k = 2.6f;
        txt(g, ts, px + (pw - tw(ts, k)) / 2, py + 34, 0xFFFFFFFF, k);
        LocalDate d = LocalDate.now(); String ds = d.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + ", " + d.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + " " + d.getDayOfMonth();
        txt(g, ds, px + (pw - tw(ds, 0.95f)) / 2, py + 34 + Draw.height(sc * k) + 4, 0xDDFFFFFF, 0.95f);
        int gap = 8, size = (pw - 24 - 3 * gap) / 4, y0 = py + 112;
        for (int i = 0; i < 5; i++) appIcon(g, APPS[i], px + 12 + (i % 4) * (size + gap), y0 + (i / 4) * (size + 24), size, true);
        rr(g, px + 8, py + ph - size - 34, pw - 16, size + 18, 16, 0x44FFFFFF); // dock
        for (int i = 0; i < 4; i++) appIcon(g, APPS[5 + i], px + 12 + i * (size + gap), py + ph - size - 25, size, false);
    }
    private int badge(P p) { return switch (p) { case PHONE -> Phone.missedUnseen; case FRIENDS -> Phone.st.inReq.size(); case MESSAGES -> Phone.unread.values().stream().mapToInt(Integer::intValue).sum(); default -> 0; }; }
    private void appIcon(GuiGraphicsExtractor g, App a, int x, int y, int size, boolean label) {
        Draw.round(g, x, y, size, size / 2 + 1, 9, a.c1, true, false); Draw.round(g, x, y + size / 2, size, size - size / 2, 9, a.c2, false, true);
        icon(g, a.icon, x + size / 2, y + size / 2, a.c2);
        if (label) { String n = a.name; ctr(g, n, x + size / 2, y + size + 3, 0xFFFFFFFF); }
        int b = badge(a.page); if (b > 0) { Draw.circle(g, x + size - 2, y + 2, 6, Theme.RED); String s = b > 9 ? "9+" : String.valueOf(b); Draw.text(g, font, s, x + size - 2 - font.width(s) / 2, y - 1, 0xFFFFFFFF, 1f); }
        iconRect.put(a.page, new int[]{x, y, size, size}); P target = a.page;
        tap(x, y, size, size + (label ? 12 : 0), () -> go(target));
    }
    private void icon(GuiGraphicsExtractor g, int kind, int cx, int cy, int inner) {
        int w = 0xFFFFFFFF;
        switch (kind) {
            case 0 -> { rr(g, cx - 7, cy - 7, 5, 14, 2, w); rr(g, cx - 7, cy - 7, 13, 5, 2, w); rr(g, cx - 7, cy + 2, 13, 5, 2, w); }
            case 1 -> { rr(g, cx - 9, cy - 7, 18, 12, 5, w); fill(g, cx - 6, cy + 4, 3, 4, w); }
            case 2 -> { rr(g, cx - 9, cy - 5, 12, 10, 3, w); fill(g, cx + 4, cy - 3, 5, 6, w); }
            case 3 -> { rr(g, cx - 9, cy - 5, 18, 12, 3, w); fill(g, cx - 3, cy - 7, 6, 3, w); Draw.circle(g, cx, cy + 1, 4, inner); Draw.circle(g, cx, cy + 1, 2, w); }
            case 4 -> { Draw.circle(g, cx, cy - 2, 6, w); Draw.circle(g, cx, cy - 2, 2, inner); for (int i = 0; i < 5; i++) fill(g, cx - 4 + i, cy + 3 + i, 9 - 2 * i, 1, w); }
            case 5 -> { Draw.circle(g, cx - 4, cy - 3, 3, w); rr(g, cx - 8, cy + 1, 8, 6, 3, w); Draw.circle(g, cx + 4, cy - 3, 3, w); rr(g, cx, cy + 1, 8, 6, 3, w); }
            case 6 -> { Draw.circle(g, cx, cy - 3, 4, w); rr(g, cx - 7, cy + 2, 14, 6, 3, w); }
            case 8 -> { rr(g, cx - 9, cy - 7, 18, 14, 3, w); rr(g, cx - 8, cy - 6, 16, 12, 2, inner); Draw.circle(g, cx + 3, cy - 2, 2, w); for (int i = 0; i < 5; i++) fill(g, cx - 7 + i, cy + 5 - i, 1 + 2 * i, 1, w); }
            default -> { Draw.circle(g, cx, cy, 7, w); Draw.circle(g, cx, cy, 3, inner); fill(g, cx - 1, cy - 9, 2, 3, w); fill(g, cx - 1, cy + 7, 2, 3, w); fill(g, cx - 9, cy - 1, 3, 2, w); fill(g, cx + 7, cy - 1, 3, 2, w); }
        }
    }

    // =============== friend rows ===============
    private void friendRow(GuiGraphicsExtractor g, int y, UUID u, String name, String sub, int subColor, Runnable rowTap, String b1, Runnable a1, int c1, String b2, Runnable a2, int c2) {
        int h = rowH(); card(g, px + 8, y, pw - 16, h - 3); int ay = y + (h - 3 - 22) / 2;
        avatar(g, u, name, px + 14, ay, 22, Phone.online(u));
        int rx = px + pw - 14;
        if (b1 != null) rx = pillBtn(g, b1, rx, y + (h - 3 - th() - 7) / 2, c1, 0xFFFFFFFF, a1);
        if (b2 != null) rx = pillBtn(g, b2, rx, y + (h - 3 - th() - 7) / 2, c2, 0xFFFFFFFF, a2);
        int mw = rx - (px + 42); txt(g, fit(name, mw), px + 42, y + 4, Theme.text()); if (sub != null) txt(g, fit(sub, mw), px + 42, y + 5 + th(), subColor, 0.88f);
        if (rowTap != null) tap(px + 8, y, Math.max(10, rx - px - 8), h - 3, rowTap);
    }
    private List<UUID> friendsSorted() {
        List<UUID> l = new ArrayList<>(); for (String s : Phone.st.friends.keySet()) l.add(UUID.fromString(s));
        l.sort((a, b) -> { int c = Boolean.compare(Phone.online(b), Phone.online(a)); return c != 0 ? c : Phone.nameOf(a).compareToIgnoreCase(Phone.nameOf(b)); }); return l;
    }
    private void emptyNote(GuiGraphicsExtractor g, String s) { int y = top + 14; for (String l : wrap(s, pw - 40)) { ctr(g, l, px + pw / 2, y, Theme.sub()); y += th() + 2; } }

    // =============== Phone ===============
    private void pagePhone(GuiGraphicsExtractor g) {
        nav(g, "Phone", P.HOME, null, null, true); Phone.missedUnseen = 0;
        seg(g, px + 12, top, pw - 24, new String[]{"Recents", "Contacts"}, tab, i -> tab = i); int y0 = top + th() + 14;
        if (!Phone.svcInstalled()) { y0 = voiceChatNote(g, y0); }
        top = y0; int h = rowH(), y = y0 - scroll;
        if (tab == 0) {
            List<Phone.Rec> hist = Phone.st.history; if (hist.isEmpty()) { emptyNote(g, "No recent calls."); return; }
            for (Phone.Rec r : hist) {
                if (vis(y, h)) {
                    UUID u = UUID.fromString(r.uuid); boolean miss = r.dir == 2; String d = (r.dir == 0 ? "Outgoing" : r.dir == 2 ? "Missed" : r.secs == 0 ? "Declined" : "Incoming") + (r.video ? " FaceTime" : "") + (r.secs > 0 ? " " + r.secs / 60 + ":" + String.format("%02d", r.secs % 60) : "") + "  " + fmtTime(r.t);
                    boolean can = Phone.isFriend(u) && Phone.online(u) && Calls.cur == null && (!r.video || Phone.sameServer(u));
                    friendRow(g, y, u, r.name, d, miss ? Theme.RED : Theme.sub(), null, "Call", () -> { if (can) { Calls.start(List.of(u), r.video); go(P.CALL); } }, can ? Theme.GREEN : Theme.card2(), null, null, 0);
                }
                y += h;
            }
            setMax(hist.size() * h);
        } else {
            List<UUID> fl = friendsSorted(); if (fl.isEmpty()) { emptyNote(g, "Add friends in the Friends app."); return; }
            for (UUID u : fl) { if (vis(y, h)) callRow(g, y, u, false); y += h; }
            setMax(fl.size() * h);
        }
    }
    private int voiceChatNote(GuiGraphicsExtractor g, int y) {
        card(g, px + 8, y, pw - 16, 40); int ty = y + 4; for (String l : wrap("Simple Voice Chat isn't installed. It's needed for private calls on the same server. Other calls still work.", pw - 36)) { txt(g, l, px + 14, ty, 0xFFFFD60A, 0.85f); ty += th() - 1; }
        btn(g, "Download", px + pw - 70, y + 44, 56, th() + 6, Theme.accent(), 0xFFFFFFFF, () -> Util.getPlatform().openUri("https://modrinth.com/plugin/simple-voice-chat")); return y + 44 + th() + 12;
    }
    private void callRow(GuiGraphicsExtractor g, int y, UUID u, boolean videoOnly) {
        boolean on = Phone.online(u) && Phone.relay.authed && Calls.cur == null, same = Phone.sameServer(u);
        String name = Phone.nameOf(u);
        friendRow(g, y, u, name, Phone.where(u), Phone.online(u) ? Theme.sub() : Theme.sub(), null,
            videoOnly ? "Video" : "Call", () -> { if (on) { Calls.start(List.of(u), videoOnly); go(P.CALL); } }, on ? Theme.GREEN : Theme.card2(),
            videoOnly ? null : "Video", () -> { if (on) { Calls.start(List.of(u), true); go(P.CALL); } }, on ? Theme.accent() : Theme.card2());
    }
    private void pageFaceTime(GuiGraphicsExtractor g) {
        nav(g, "FaceTime", P.HOME, null, null, true); List<UUID> fl = friendsSorted();
        int y0 = top, h = rowH(), y = y0 - scroll; txt(g, "Works with friends on any server", px + 14, top - 2, Theme.sub(), 0.85f); top += th() + 2; y = top - scroll;
        if (fl.isEmpty()) { emptyNote(g, "Add friends in the Friends app."); return; }
        for (UUID u : fl) { if (vis(y, h)) callRow(g, y, u, true); y += h; }
        setMax(fl.size() * h);
    }

    // =============== Messages ===============
    private List<String> convList() {
        List<String> l = new ArrayList<>(Phone.st.groups.keySet()); l.addAll(Phone.st.friends.keySet());
        l.sort((a, b) -> Long.compare(lastTime(b), lastTime(a))); return l;
    }
    private long lastTime(String c) { List<Phone.Msg> m = Phone.chats.get(c); return m == null || m.isEmpty() ? 0 : m.get(m.size() - 1).t; }
    private String preview(String c) { List<Phone.Msg> m = Phone.chats.get(c); if (m == null || m.isEmpty()) return "No messages yet"; Phone.Msg x = m.get(m.size() - 1); return x.type == 0 ? x.text : x.type == 1 ? "[Photo]" : "[Video]"; }
    private void pageMessages(GuiGraphicsExtractor g) {
        nav(g, "Messages", P.HOME, "New group", () -> { pick = Pick.NEW_GROUP; picked.clear(); go(P.PICK); }, true);
        List<String> cl = convList(); int h = rowH(), y = top - scroll;
        if (cl.isEmpty()) { emptyNote(g, "Add friends to start chatting."); return; }
        for (String c : cl) {
            if (vis(y, h)) {
                boolean grp = Phone.isGroup(c); UUID u = grp ? new UUID(c.hashCode(), 7) : UUID.fromString(c); String name = Phone.convName(c);
                card(g, px + 8, y, pw - 16, h - 3); avatar(g, u, name, px + 14, y + (h - 3 - 22) / 2, 22, !grp && Phone.online(u));
                int rx = px + pw - 14; String tm = lastTime(c) == 0 ? "" : fmtTime(lastTime(c)); if (!tm.isEmpty()) { rgt(g, tm, rx, y + 4, Theme.sub()); }
                int un = Phone.unread.getOrDefault(c, 0); if (un > 0) { Draw.circle(g, rx - 5, y + 6 + th() + 6, 6, Theme.accent()); Draw.text(g, font, un > 9 ? "9+" : String.valueOf(un), rx - 5 - font.width(un > 9 ? "9+" : String.valueOf(un)) / 2, y + 3 + th() + 6, 0xFFFFFFFF, 1f); }
                int mw = rx - 28 - (px + 42); txt(g, fit(name, mw - tw(tm) / 2), px + 42, y + 4, Theme.text()); txt(g, fit(preview(c), mw), px + 42, y + 5 + th(), Theme.sub(), 0.88f);
                tap(px + 8, y, pw - 16, h - 3, () -> { conv = c; Phone.unread.remove(c); go(P.CHAT); });
            }
            y += h;
        }
        setMax(cl.size() * h);
    }

    private void pageChat(GuiGraphicsExtractor g) {
        if (conv == null) { go(P.MESSAGES); return; }
        boolean grp = Phone.isGroup(conv); String name = Phone.convName(conv);
        nav(g, "", P.MESSAGES, null, null, false);
        int ny = py + 26, rx = px + pw - 10; txt(g, fit(name, pw - 150), px + 56, ny + 2, Theme.text()); if (grp) tap(px + 56, ny, pw - 150, th() + 6, () -> go(P.GROUPINFO));
        List<UUID> rec = Phone.recipients(conv); boolean anyOn = rec.stream().anyMatch(Phone::online), allSame = anyOn && Calls.cur == null;
        rx = pillBtn(g, "Call", rx, ny - 1, anyOn && Calls.cur == null ? Theme.GREEN : Theme.card2(), 0xFFFFFFFF, () -> { if (anyOn && Calls.cur == null) { List<UUID> on = new ArrayList<>(); for (UUID u : rec) if (Phone.online(u)) on.add(u); Calls.start(on, false); go(P.CALL); } });
        pillBtn(g, "Video", rx, ny - 1, allSame ? Theme.accent() : Theme.card2(), 0xFFFFFFFF, () -> { if (allSame) { List<UUID> on = new ArrayList<>(); for (UUID u : rec) if (Phone.online(u)) on.add(u); Calls.start(on, true); go(P.CALL); } });
        top = py + 46; int ibY = bottom - 22; ensureInput("chat:" + conv, px + 30, ibY, pw - 74, "Message", () -> sendChat());
        rr(g, px + 8, ibY, 20, 18, 9, Theme.card2()); ctr(g, "+", px + 18, ibY + 5, Theme.accent()); tap(px + 8, ibY, 20, 18, () -> { gallerySend = true; go(P.GALLERY); });
        drawInput(g, px + 30, ibY, pw - 74); btn(g, "Send", px + pw - 42, ibY, 34, 18, Theme.accent(), 0xFFFFFFFF, this::sendChat);
        List<Phone.Msg> ms = Phone.chats.getOrDefault(conv, List.of()); int from = Math.max(0, ms.size() - 60); int areaBottom = ibY - 6, areaTop = top; int mwid = pw - 56; int bubble = pw - 52;
        List<Integer> hs = new ArrayList<>(); List<List<String>> lines = new ArrayList<>(); int total = 0;
        for (int i = from; i < ms.size(); i++) {
            Phone.Msg m = ms.get(i); int bh; List<String> wl = null;
            if (m.type == 0) { wl = wrap(m.text == null ? "" : m.text, mwid - 12); bh = wl.size() * (th() + 1) + 8; } else bh = 56;
            if (grp && !m.mine) bh += th() - 1; hs.add(bh); lines.add(wl); total += bh + 4;
        }
        maxScroll = Math.max(0, total - (areaBottom - areaTop)); scroll = Math.max(0, Math.min(scroll, maxScroll));
        int y = areaBottom + scroll;
        for (int i = ms.size() - 1; i >= from; i--) {
            int idx = i - from, bh = hs.get(idx); y -= bh + 4; if (y < areaTop - 2 || y + bh > areaBottom + 2) continue;
            Phone.Msg m = ms.get(i); int bw; List<String> wl = lines.get(idx);
            if (m.type == 0) { bw = 12; for (String l : wl) bw = Math.max(bw, tw(l) + 12); } else bw = 100; bw = Math.min(bw, mwid);
            int bx = m.mine ? px + pw - 10 - bw : px + 10; int by = y;
            if (grp && !m.mine) { txt(g, fit(Phone.nameOf(UUID.fromString(m.from)), mwid), bx + 4, by, Theme.sub(), 0.85f); by += th() - 1; }
            rr(g, bx, by, bw, bh - (grp && !m.mine ? th() - 1 : 0), 9, m.mine ? Theme.accent() : Theme.card2());
            if (m.type == 0) { int ty = by + 4; for (String l : wl) { txt(g, l, bx + 6, ty, m.mine ? 0xFFFFFFFF : Theme.text()); ty += th() + 1; } }
            else { mediaThumb(g, m.media, m.type, bx + 2, by + 2, bw - 4, bh - 4 - (grp && !m.mine ? th() - 1 : 0)); final String mid = m.media; final int mt = m.type; tap(bx, by, bw, bh, () -> { selMedia = mid; selMediaType = mt; gallerySend = false; viewerFromChat = true; viewStart = 0; viewPlaying = false; go(P.VIEWER); }); }
        }
        if (ms.isEmpty()) ctr(g, "Say hi to " + name, px + pw / 2, top + 20, Theme.sub());
    }
    private void sendChat() { String t = inputText(); if (!t.isEmpty()) { Phone.sendText(conv, t); inputClear(); scroll = 0; } }

    /** Photo or first frame of a video, with a play marker. Drawn from a real texture (sharp) when possible. */
    private void mediaThumb(GuiGraphicsExtractor g, String id, int type, int x, int y, int w, int h) {
        Phone.Decoded d = Phone.decode(id, type); rr(g, x, y, w, h, 7, 0xFF111111);
        if (d == null || d.frames.isEmpty()) { ctr(g, "Unavailable", x + w / 2, y + h / 2 - 4, Theme.sub()); return; }
        Media.Pic pic = d.thumb;
        if (type == 2 && viewPlaying && id.equals(selMedia)) { int fi = (int) ((System.currentTimeMillis() - viewStart) * d.fps / 1000 % d.frames.size()); if (fi != d.liveIdx) { d.liveIdx = fi; d.live.set(d.frames.get(fi)); } pic = d.live; }
        double s = Math.min(w / (double) d.w, h / (double) d.h); int iw = Math.max(2, (int) (d.w * s)), ih = Math.max(2, (int) (d.h * s)); Draw.pic(g, pic, x + (w - iw) / 2, y + (h - ih) / 2, iw, ih);
        if (type == 2 && !(viewPlaying && id.equals(selMedia))) { Draw.circle(g, x + w / 2, y + h / 2, 7, 0xAA000000); fill(g, x + w / 2 - 2, y + h / 2 - 4, 2, 8, 0xFFFFFFFF); fill(g, x + w / 2, y + h / 2 - 3, 2, 6, 0xFFFFFFFF); fill(g, x + w / 2 + 2, y + h / 2 - 1, 2, 2, 0xFFFFFFFF); }
    }
    private String fullDate(long t) { LocalDateTime d = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(t), ZoneId.systemDefault()); return d.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + ", " + d.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + " " + d.getDayOfMonth() + ", " + d.getYear() + "  " + d.format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)); }
    private String dayLabel(long t) {
        LocalDate d = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(t), ZoneId.systemDefault()).toLocalDate(); LocalDate today = LocalDate.now();
        if (d.equals(today)) return "Today"; if (d.equals(today.minusDays(1))) return "Yesterday";
        return d.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + ", " + d.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + " " + d.getDayOfMonth() + (d.getYear() != today.getYear() ? ", " + d.getYear() : "");
    }

    private void pageGroupInfo(GuiGraphicsExtractor g) {
        Phone.Group gr = Phone.st.groups.get(conv); if (gr == null) { go(P.MESSAGES); return; }
        boolean owner = gr.owner.equals(Phone.me().toString()); nav(g, gr.name, P.CHAT, owner ? "Add" : null, () -> { pick = Pick.ADD_GROUP; picked.clear(); go(P.PICK); }, false);
        int h = rowH(), y = top - scroll; txt(g, gr.members.size() + " members", px + 14, top - 2, Theme.sub(), 0.85f); top += th() + 2; y = top - scroll;
        for (String m : gr.members) { if (vis(y, h)) { UUID u = UUID.fromString(m); card(g, px + 8, y, pw - 16, h - 3); avatar(g, u, Phone.nameOf(u), px + 14, y + (h - 3 - 22) / 2, 22, Phone.online(u)); txt(g, fit(u.equals(Phone.me()) ? "You" : Phone.nameOf(u), pw - 80), px + 42, y + 4, Theme.text()); txt(g, m.equals(gr.owner) ? "Owner" : Phone.where(u), px + 42, y + 5 + th(), Theme.sub(), 0.88f); } y += h; }
        setMax(gr.members.size() * h + 30);
        btn(g, "Leave group", px + 14, bottom - 22, pw - 28, 20, Theme.RED, 0xFFFFFFFF, () -> ask("Leave this group?", () -> { Phone.leaveGroup(conv); conv = null; go(P.MESSAGES); }));
    }

    // =============== pick friends (new group / add to group / add to call / share pin) ===============
    private void pagePick(GuiGraphicsExtractor g) {
        String title = switch (pick == null ? Pick.NEW_GROUP : pick) { case NEW_GROUP -> "New group"; case ADD_GROUP -> "Add to group"; case ADD_CALL -> "Add to call"; case SHARE_PIN -> "Share pin with"; };
        P back = pick == Pick.ADD_GROUP ? P.GROUPINFO : pick == Pick.ADD_CALL ? P.CALL : pick == Pick.SHARE_PIN ? P.MAPS : P.MESSAGES; nav(g, title, back, null, null, false);
        boolean multi = pick == Pick.NEW_GROUP; int extra = multi ? 26 : 0; List<UUID> fl = friendsSorted(); int h = rowH(); int saveTop = top; top += 0; int y = top - scroll;
        if (pick == Pick.ADD_CALL) { Calls.Session s = Calls.cur; fl.removeIf(u -> s == null || s.members.contains(u) || !Phone.online(u)); }
        if (pick == Pick.ADD_GROUP) { Phone.Group gr = Phone.st.groups.get(conv); if (gr != null) fl.removeIf(u -> gr.members.contains(u.toString())); }
        if (fl.isEmpty()) emptyNote(g, "No friends to choose from.");
        int saved = bottom; bottom -= extra;
        for (UUID u : fl) {
            if (vis(y, h)) {
                card(g, px + 8, y, pw - 16, h - 3); avatar(g, u, Phone.nameOf(u), px + 14, y + (h - 3 - 22) / 2, 22, Phone.online(u)); txt(g, fit(Phone.nameOf(u), pw - 90), px + 42, y + 4, Theme.text()); txt(g, Phone.where(u), px + 42, y + 5 + th(), Theme.sub(), 0.88f);
                if (multi) { rr(g, px + pw - 30, y + (h - 3 - 14) / 2, 14, 14, 7, picked.contains(u) ? Theme.accent() : Theme.card2()); if (picked.contains(u)) ctr(g, "✓", px + pw - 23, y + (h - 3 - th()) / 2, 0xFFFFFFFF); }
                tap(px + 8, y, pw - 16, h - 3, () -> {
                    switch (pick) {
                        case NEW_GROUP -> { if (!picked.remove(u)) picked.add(u); }
                        case ADD_GROUP -> { Phone.addToGroup(conv, u); go(P.GROUPINFO); }
                        case ADD_CALL -> { Calls.invite(u); go(P.CALL); }
                        case SHARE_PIN -> { if (selWp != null) { Phone.shareWaypoint(selWp, u); Phone.toast("Pin sent to " + Phone.nameOf(u)); } go(P.MAPS); }
                    }
                });
            }
            y += h;
        }
        setMax(fl.size() * h); bottom = saved;
        if (multi) { ensureInput("grp", px + 8, bottom - 22, pw - 90, "Group name", () -> {}); drawInput(g, px + 8, bottom - 22, pw - 90); btn(g, "Create", px + pw - 76, bottom - 22, 68, 18, picked.isEmpty() ? Theme.card2() : Theme.accent(), 0xFFFFFFFF, () -> { if (!picked.isEmpty()) { conv = Phone.createGroup(inputText(), picked); go(P.CHAT); } }); }
        else dropInput();
    }

    // =============== Friends ===============
    private void pageFriends(GuiGraphicsExtractor g) {
        nav(g, "Friends", P.HOME, null, null, true); int reqs = Phone.st.inReq.size();
        seg(g, px + 12, top, pw - 24, new String[]{"Friends", "Requests" + (reqs > 0 ? " (" + reqs + ")" : "")}, tab, i -> tab = i); int y0 = top + th() + 14, h = rowH();
        if (tab == 0) {
            ensureInput("addfriend", px + 8, y0, pw - 62, "Add friend by name", this::addFriend); drawInput(g, px + 8, y0, pw - 62);
            btn(g, "Add", px + pw - 50, y0, 42, 18, Theme.accent(), 0xFFFFFFFF, this::addFriend); top = y0 + 24;
            List<UUID> fl = friendsSorted(); int y = top - scroll; if (fl.isEmpty()) { emptyNote(g, "Type a Minecraft name above to send a friend request."); return; }
            for (UUID u : fl) { if (vis(y, h)) friendRow(g, y, u, Phone.nameOf(u), Phone.where(u), Theme.sub(), () -> { sel = u; go(P.CONTACT); }, null, null, 0, null, null, 0); y += h; }
            setMax(fl.size() * h);
        } else {
            dropInput(); top = y0; int y = top - scroll; int count = 0;
            for (var e : new ArrayList<>(Phone.st.inReq.entrySet())) { count++; if (vis(y, h)) { UUID u = UUID.fromString(e.getKey()); friendRow(g, y, u, e.getValue(), "wants to be friends", Theme.sub(), null, "Accept", () -> Phone.acceptRequest(u), Theme.GREEN, "Decline", () -> Phone.declineRequest(u), Theme.card2()); } y += h; }
            for (var e : new ArrayList<>(Phone.st.outReq.entrySet())) { count++; if (vis(y, h)) { UUID u = UUID.fromString(e.getKey()); friendRow(g, y, u, e.getValue(), "request sent", Theme.sub(), null, "Cancel", () -> Phone.cancelRequest(u), Theme.card2(), null, null, 0); } y += h; }
            if (count == 0) emptyNote(g, "No requests."); setMax(count * h);
        }
    }
    private void addFriend() { String n = inputText(); if (!n.isEmpty()) { Phone.requestByName(n); inputClear(); } }

    // =============== Contacts ===============
    private void pageContacts(GuiGraphicsExtractor g) {
        nav(g, "Contacts", P.HOME, null, null, true); List<UUID> fl = friendsSorted(); int h = rowH(), y = top - scroll;
        for (UUID u : fl) { if (vis(y, h)) friendRow(g, y, u, Phone.nameOf(u), Phone.where(u) + (Phone.muted(u) ? "  (muted)" : ""), Phone.online(u) ? Theme.sub() : Theme.sub(), () -> { sel = u; go(P.CONTACT); }, null, null, 0, null, null, 0); y += h; }
        if (fl.isEmpty()) emptyNote(g, "No contacts yet. Add friends in the Friends app.");
        int by = y; if (vis(by, h)) { card(g, px + 8, by, pw - 16, h - 3); txt(g, "Blocked (" + Phone.st.blocked.size() + ")", px + 16, by + (h - 3 - th()) / 2, Theme.text()); rgt(g, "›", px + pw - 16, by + (h - 3 - th()) / 2, Theme.sub()); tap(px + 8, by, pw - 16, h - 3, () -> go(P.BLOCKED)); }
        setMax((fl.size() + 1) * h);
    }
    private void pageContact(GuiGraphicsExtractor g) {
        UUID u = sel; if (u == null || !Phone.isFriend(u)) { go(P.CONTACTS); return; }
        nav(g, "Contact", P.CONTACTS, null, null, false); String name = Phone.nameOf(u); int cx = px + pw / 2, y = top + 2;
        Draw.head(g, font, u, name, cx - 20, y, 40); y += 44; txt(g, name, cx - tw(name, 1.3f) / 2, y, Theme.text(), 1.3f); y += Draw.height(sc * 1.3f) + 3;
        ctr(g, fit(Phone.where(u), pw - 20), cx, y, Theme.sub()); y += th() + 8;
        int bw = (pw - 16 - 8) / 3; boolean on = Phone.online(u) && Phone.relay.authed && Calls.cur == null;
        btn(g, "Message", px + 8, y, bw, th() + 10, Theme.accent(), 0xFFFFFFFF, () -> { conv = u.toString(); Phone.unread.remove(conv); go(P.CHAT); });
        btn(g, "Call", px + 12 + bw, y, bw, th() + 10, on ? Theme.GREEN : Theme.card2(), 0xFFFFFFFF, () -> { if (on) { Calls.start(List.of(u), false); go(P.CALL); } });
        boolean same = on; btn(g, "FaceTime", px + 16 + bw * 2, y, bw, th() + 10, same ? Theme.GREEN : Theme.card2(), 0xFFFFFFFF, () -> { if (same) { Calls.start(List.of(u), true); go(P.CALL); } });
        y += th() + 18; int rh = th() + 14;
        card(g, px + 8, y, pw - 16, rh); txt(g, "Mute notifications and calls", px + 16, y + (rh - th()) / 2, Theme.text()); toggle(g, px + pw - 40, y + (rh - 14) / 2, Phone.muted(u)); tap(px + 8, y, pw - 16, rh, () -> Phone.setMuted(u, !Phone.muted(u))); y += rh + 4;
        boolean map = Phone.mapOn(); card(g, px + 8, y, pw - 16, rh); txt(g, map ? "Share my location" : "Turn on Maps here to share", px + 16, y + (rh - th()) / 2, map ? Theme.text() : Theme.sub()); if (map) { toggle(g, px + pw - 40, y + (rh - 14) / 2, Phone.isSharing(u)); tap(px + 8, y, pw - 16, rh, () -> Phone.toggleShare(u)); } y += rh + 10;
        btn(g, "Unfriend", px + 8, y, pw - 16, th() + 10, Theme.card(), Theme.RED, () -> ask("Remove " + name + " from your friends?", () -> { Phone.unfriend(u); go(P.CONTACTS); })); y += th() + 14;
        btn(g, "Block", px + 8, y, pw - 16, th() + 10, Theme.card2(), Theme.RED, () -> ask("Block " + name + "? They won't be able to call, message or send requests.", () -> { Phone.block(u); go(P.CONTACTS); }));
    }
    private void pageBlocked(GuiGraphicsExtractor g) {
        nav(g, "Blocked", P.CONTACTS, null, null, false); int h = rowH(), y = top - scroll; int n = 0;
        for (var e : new ArrayList<>(Phone.st.blocked.entrySet())) { n++; if (vis(y, h)) { UUID u = UUID.fromString(e.getKey()); friendRow(g, y, u, e.getValue(), "blocked", Theme.RED, null, "Unblock", () -> Phone.unblock(u), Theme.accent(), null, null, 0); } y += h; }
        if (n == 0) emptyNote(g, "Nobody is blocked."); setMax(n * h);
    }

    // =============== Camera & gallery ===============
    private void pageCamera(GuiGraphicsExtractor g) {
        rr(g, px, py, pw, ph, 19, 0xFF000000); int white = 0xFFFFFFFF; txt(g, "‹ Back", px + 12, py + 28, white); tap(px + 6, py + 24, tw("‹ Back") + 12, th() + 10, () -> go(P.HOME));
        int vy = py + 44, vh = (bottom - vy) * 52 / 100; rr(g, px + 8, vy, pw - 16, vh, 12, 0xFF1C1C1E);
        if (camFront) Draw.selfHead(g, px + pw / 2 - 24, vy + vh / 2 - 30, 48); else ctr(g, "Behind you", px + pw / 2, vy + vh / 2 - 4, 0xFF8E8E93);
        ctr(g, camFront ? "Front: third person from the front" : "Back: third person from behind", px + pw / 2, vy + vh - th() - 6, 0xFF8E8E93);
        int by = vy + vh + 8; String[] modes = {"Photo", "Video"}; int mw = pw - 24; int h = th() + 8; rr(g, px + 12, by, mw, h, 7, 0xFF2C2C2E);
        for (int i = 0; i < 2; i++) { int cx = px + 12 + i * mw / 2; if ((i == 1) == camVideo) rr(g, cx + 2, by + 2, mw / 2 - 4, h - 4, 6, 0xFF48484A); ctr(g, modes[i], cx + mw / 4, by + 4, white); final int k = i; tap(cx, by, mw / 2, h, () -> camVideo = k == 1); }
        int sy = by + h + (bottom - (by + h)) / 2 - 8; boolean rec = Capture.video != null;
        Draw.circle(g, px + pw / 2, sy, 17, white); Draw.circle(g, px + pw / 2, sy, 14, 0xFF000000);
        if (rec) fill(g, px + pw / 2 - 7, sy - 7, 14, 14, Theme.RED); else Draw.circle(g, px + pw / 2, sy, 12, camVideo ? Theme.RED : white);
        tap(px + pw / 2 - 18, sy - 18, 36, 36, () -> {
            if (rec) { Capture.stopVideo(); return; }
            if (!Capture.available) { Phone.toast("Camera is not available on this Minecraft version"); return; }
            onClose(); if (camVideo) Capture.startVideo(camFront); else Capture.startPhoto(camFront);
        });
        btn(g, camFront ? "Front" : "Back", px + pw - 56, sy - 9, 46, 18, 0xFF2C2C2E, white, () -> camFront = !camFront);
        List<Phone.Item> gal = Phone.st.gallery; int gx = px + 12, gs = 30; rr(g, gx, sy - gs / 2, gs, gs, 6, 0xFF2C2C2E);
        if (!gal.isEmpty()) { Phone.Item it = gal.get(gal.size() - 1); mediaThumb(g, it.id, it.type, gx, sy - gs / 2, gs, gs); } else ctr(g, "Gallery", gx + gs / 2, sy - 4, 0xFF8E8E93);
        tap(gx, sy - gs / 2, gs, gs, () -> { gallerySend = false; galleryFromCamera = true; go(P.GALLERY); });
        if (!Capture.available) ctr(g, "Camera unavailable on this version", px + pw / 2, bottom - 8, Theme.RED);
        else ctr(g, "Closes the phone, then counts down 3 seconds", px + pw / 2, bottom - 8, 0xFF8E8E93);
    }
    private void pageGallery(GuiGraphicsExtractor g) {
        nav(g, gallerySend ? "Send" : "Gallery", parentOf(P.GALLERY), null, null, !gallerySend);
        seg(g, px + 12, top, pw - 24, new String[]{"All", "Photos", "Videos"}, tab, i -> tab = i); top += th() + 14;
        List<Phone.Item> gal = new ArrayList<>(); for (Phone.Item it : Phone.st.gallery) if (tab == 0 || (tab == 1 && it.type == 1) || (tab == 2 && it.type == 2)) gal.add(it);
        gal.sort((a, b) -> Long.compare(b.t, a.t));
        if (gal.isEmpty()) { emptyNote(g, tab == 2 ? "No videos yet." : tab == 1 ? "No photos yet." : "No photos or videos yet. Take some with the Camera app."); return; }
        int cw = (pw - 24) / 2, ch = cw * 9 / 16, cellH = ch + th() + 6, yy = 0, col = 0; String lastDay = "";
        for (Phone.Item it : gal) {
            String day = dayLabel(it.t);
            if (!day.equals(lastDay)) { if (col != 0) { yy += cellH + 4; col = 0; } lastDay = day; int hy = top + yy - scroll; if (vis(hy, th() + 6)) txt(g, day, px + 12, hy + 2, Theme.text()); yy += th() + 8; }
            int x = px + 8 + col * (cw + 8), cy = top + yy - scroll;
            if (vis(cy, cellH)) {
                mediaThumb(g, it.id, it.type, x, cy, cw, ch); txt(g, LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it.t), ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)) + (it.type == 2 ? "  Video" : "  Photo"), x + 2, cy + ch + 3, Theme.sub(), 0.9f);
                tap(x, cy, cw, ch, () -> { if (gallerySend) { Phone.sendMedia(conv, it.id, it.type); go(P.CHAT); } else { selMedia = it.id; selMediaType = it.type; viewerFromChat = false; viewStart = 0; viewPlaying = false; go(P.VIEWER); } });
            }
            if (++col == 2) { col = 0; yy += cellH + 4; }
        }
        if (col != 0) yy += cellH + 4; setMax(yy);
    }
    private void pageViewer(GuiGraphicsExtractor g) {
        if (selMedia == null) { go(P.GALLERY); return; }
        nav(g, selMediaType == 2 ? "Video" : "Photo", viewerFromChat ? P.CHAT : P.GALLERY, null, null, false);
        Phone.Decoded d = Phone.decode(selMedia, selMediaType); int w = pw - 16, h = w * 9 / 16 + 14; int y = top + 4;
        if (viewPlaying && d != null && (System.currentTimeMillis() - viewStart) > d.frames.size() * 1000L / Math.max(1, d.fps)) viewPlaying = false;
        mediaThumb(g, selMedia, selMediaType, px + 8, y, w, h); y += h + 6; long tm = Phone.mediaTime(selMedia); if (tm > 0) { ctr(g, fullDate(tm), px + pw / 2, y, Theme.sub()); y += th() + 8; } else y += 4; int bh = th() + 10;
        if (selMediaType == 2 && d != null) btn(g, viewPlaying ? "Stop" : "Play", px + 8, y, (pw - 24) / 2, bh, Theme.accent(), 0xFFFFFFFF, () -> { if (viewPlaying) { viewPlaying = false; Clip.stop(); } else { viewPlaying = true; viewStart = System.currentTimeMillis(); if (d.audio != null && d.audio.length > 0) Clip.play(d.audio); } });
        boolean mine = Phone.st.gallery.stream().anyMatch(i -> i.id.equals(selMedia)); final String mid = selMedia;
        if (mine) btn(g, "Delete", px + 16 + (pw - 24) / 2, y, (pw - 24) / 2, bh, Theme.RED, 0xFFFFFFFF, () -> ask("Delete this from your Gallery?", () -> { Phone.deleteMedia(mid); go(P.GALLERY); }));
        else if (d != null) btn(g, "Save", px + 16 + (pw - 24) / 2, y, (pw - 24) / 2, bh, Theme.GREEN, 0xFFFFFFFF, () -> { Phone.Item it = new Phone.Item(); it.id = mid; it.type = selMediaType; it.t = System.currentTimeMillis(); Phone.st.gallery.add(it); Phone.save(); Phone.toast("Saved to Gallery"); });
    }

    // =============== Maps ===============
    private void pageMaps(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance(); nav(g, "Maps", P.HOME, null, null, false);
        if (!Phone.mapOn()) {
            dropInput(); int cx = px + pw / 2, y = top + 24; ctr(g, "Turn on Maps for", cx, y, Theme.text()); y += th() + 3; ctr(g, fit(Phone.serverDisplay(), pw - 24), cx, y, Theme.accent()); y += th() + 8;
            for (String l : wrap("Maps draws the chunks you have loaded and lets you pin places and share your location with friends you choose.", pw - 30)) { ctr(g, l, cx, y, Theme.sub()); y += th() + 1; }
            y += 8; btn(g, "Not now", px + 12, y, pw / 2 - 16, th() + 10, Theme.card2(), Theme.text(), () -> go(P.HOME)); btn(g, "Turn on", px + pw / 2 + 4, y, pw / 2 - 16, th() + 10, Theme.GREEN, 0xFFFFFFFF, () -> Phone.setMap(true)); return;
        }
        double ppx = mc.player.getX(), ppz = mc.player.getZ(); int cell = 3, vx = px + (pw - map.cols * cell) / 2, vy = py + 44, vw = map.cols * cell, vh = map.rows * cell;
        double k = cell / (double) ZOOM[zoomIdx]; boolean down = Draw.mouseDown();
        if (down && !wasDown && curMx >= vx && curMx < vx + vw && curMy >= vy && curMy < Math.min(vy + vh, sheetTop) && !overButton(curMx, curMy)) { dragging = true; lastMx = curMx; lastMy = curMy; }
        if (!down) dragging = false;
        if (dragging) { panX -= (curMx - lastMx) / k; panZ -= (curMy - lastMy) / k; lastMx = curMx; lastMy = curMy; }
        wasDown = down; double viewX = ppx + panX, viewZ = ppz + panZ;
        map.tick(mc.level, (int) Math.floor(viewX), (int) Math.floor(viewZ), (int) mc.player.getY(), ZOOM[zoomIdx], dragging ? 30 : 14);
        fill(g, vx, vy, vw, vh, 0xFF1E1E22);
        if (map.ready) Draw.rects(g, map.rects, vx + (map.curCx - viewX) / map.curStep * cell, vy + (map.curCz - viewZ) / map.curStep * cell, cell, cell, vx, vy, vx + vw, vy + vh);
        Draw.cornerMask(g, vx, vy, vw, vh, 10, Theme.bg());
        double cxm = vx + vw / 2.0, cym = vy + vh / 2.0; String dim = Phone.dimId(mc);
        for (Phone.Wp w : Phone.waypoints()) if (w.dim.equals(dim)) marker(g, vx, vy, vw, vh, cxm + (w.x - viewX) * k, cym + (w.z - viewZ) * k, Theme.RED, w.name, null);
        long now = System.currentTimeMillis();
        for (var e : Phone.friendPos.entrySet()) { var p = e.getValue(); if (now - p.t() < 6000 && p.dim().equals(dim)) marker(g, vx, vy, vw, vh, cxm + (p.x() - viewX) * k, cym + (p.z() - viewZ) * k, Theme.GREEN, Phone.nameOf(e.getKey()), e.getKey()); }
        double[] nt = Phone.navPos();
        if (nt != null) { double pxs = cxm + (ppx - viewX) * k, pys = cym + (ppz - viewZ) * k, tx = cxm + (nt[0] - viewX) * k, ty = cym + (nt[1] - viewZ) * k; for (int i = 1; i < 12; i++) { int dx = (int) (pxs + (tx - pxs) * i / 12), dy = (int) (pys + (ty - pys) * i / 12); if (dx > vx && dx < vx + vw - 1 && dy > vy && dy < vy + vh - 1) fill(g, dx, dy, 2, 2, Theme.ORANGE); } }
        double yaw = Math.toRadians(mc.player.getYRot()), mxp = cxm + (ppx - viewX) * k, myp = cym + (ppz - viewZ) * k;
        if (mxp > vx + 6 && mxp < vx + vw - 6 && myp > vy + 6 && myp < vy + vh - 6) { Draw.circle(g, (int) mxp, (int) myp, 5, 0xFFFFFFFF); Draw.circle(g, (int) mxp, (int) myp, 4, Theme.accent()); fill(g, (int) (mxp - Math.sin(yaw) * 8) - 1, (int) (myp + Math.cos(yaw) * 8) - 1, 3, 3, 0xFFFFFFFF); }
        String co = (int) viewX + ", " + (int) viewZ; rr(g, vx + 6, vy + 6, tw(co, 0.9f) + 10, th() + 4, 7, 0xBB000000); txt(g, co, vx + 11, vy + 8, 0xFFFFFFFF, 0.9f);
        int cy = vy + 28; if (panX != 0 || panZ != 0) { String l = "Recenter"; int w = tw(l, 0.9f) + 10; rr(g, vx + 6, cy, w, th() + 4, 7, Theme.accent()); txt(g, l, vx + 11, cy + 2, 0xFFFFFFFF, 0.9f); tap(vx + 6, cy, w, th() + 4, () -> { panX = 0; panZ = 0; map.reset(); }); cy += th() + 8; }
        if (Phone.nav != null) { String l = "Stop: " + Phone.nav.name; int w = tw(l, 0.9f) + 10; rr(g, vx + 6, cy, w, th() + 4, 7, Theme.ORANGE); txt(g, l, vx + 11, cy + 2, 0xFF000000, 0.9f); tap(vx + 6, cy, w, th() + 4, () -> Phone.nav = null); cy += th() + 8; }
        if (Phone.anySharing()) { String l = "Stop sharing location"; int w = tw(l, 0.9f) + 10; rr(g, vx + 6, cy, w, th() + 4, 7, Theme.RED); txt(g, l, vx + 11, cy + 2, 0xFFFFFFFF, 0.9f); tap(vx + 6, cy, w, th() + 4, Phone::stopAllSharing); }
        int rx = vx + vw - 16; zoomBtn(g, rx, vy + 14, "+", () -> { if (zoomIdx > 0) { zoomIdx--; map.reset(); } }); zoomBtn(g, rx, vy + 36, "-", () -> { if (zoomIdx < ZOOM.length - 1) { zoomIdx++; map.reset(); } });
        mapSheet(g, vx, vw);
    }
    private boolean overButton(int mx, int my) { for (Hit h : prevHits) if (mx >= h.x() && mx < h.x() + h.w() && my >= h.y() && my < h.y() + h.h()) return true; return false; }
    private void zoomBtn(GuiGraphicsExtractor g, int cx, int cy, String l, Runnable r) { Draw.circle(g, cx, cy, 9, 0xDD1C1C1E); ctr(g, l, cx, cy - th() / 2, 0xFFFFFFFF); tap(cx - 9, cy - 9, 18, 18, r); }
    private void marker(GuiGraphicsExtractor g, int vx, int vy, int vw, int vh, double x, double z, int color, String label, UUID face) {
        int ix = (int) Math.max(vx + 6, Math.min(vx + vw - 7, x)), iz = (int) Math.max(vy + 6, Math.min(vy + vh - 7, z));
        Draw.circle(g, ix, iz, 5, 0xFFFFFFFF); Draw.circle(g, ix, iz, 4, color); if (face != null) Draw.head(g, font, face, label, ix - 4, iz - 4, 8);
        String l = fit(label, 56); int w = tw(l, 0.85f) + 6; int lx = Math.max(vx + 2, Math.min(vx + vw - w - 2, ix - w / 2)); rr(g, lx, iz + 7, w, th() + 2, 4, 0xAA000000); txt(g, l, lx + 3, iz + 8, 0xFFFFFFFF, 0.85f);
    }
    private void mapSheet(GuiGraphicsExtractor g, int vx, int vw) {
        int rowSmall = 24, sheetH = mapTab == 0 ? 28 : mapTab == 3 ? 54 : 28 + rowSmall * 3 + 6; int y1 = bottom - sheetH - 2, x = px + 6, w = pw - 12; sheetTop = y1;
        rr(g, x, y1, w, sheetH, 11, Draw.alpha(Theme.card(), 0.94f)); int bw = (w - 16) / 3; String[] tabs = {"Pins", "Friends", "+ Pin here"};
        for (int i = 0; i < 3; i++) { final int id = i; boolean on = (i == 0 && mapTab == 1) || (i == 1 && mapTab == 2) || (i == 2 && mapTab == 3); btn(g, tabs[i], x + 4 + i * (bw + 4), y1 + 4, bw, 18, on ? Theme.accent() : Theme.card2(), on ? 0xFFFFFFFF : Theme.text(), () -> { int nt = id + 1; mapTab = mapTab == nt ? 0 : nt; scroll = 0; dropInput(); }); }
        if (mapTab == 3) {
            ensureInput("pin", x + 4, y1 + 28, w - 60, "Name this place", this::savePin); drawInput(g, x + 4, y1 + 28, w - 60); btn(g, "Save", x + w - 52, y1 + 28, 48, 18, Theme.GREEN, 0xFFFFFFFF, this::savePin); return;
        }
        dropInput(); if (mapTab == 0) return;
        int ry = y1 + 28; int start = Math.max(0, scroll / rowSmall);
        if (mapTab == 1) {
            List<Phone.Wp> wl = Phone.waypoints(); if (wl.isEmpty()) { txt(g, "No pins yet", x + 10, ry + 6, Theme.sub()); return; }
            for (int i = start; i < wl.size() && i < start + 3; i++) {
                Phone.Wp wp = wl.get(i); int r = x + w - 6; r = pillBtn2(g, "x", r, ry, Theme.card2(), Theme.RED, () -> wl.remove(wp)); r = pillBtn2(g, "Share", r, ry, Theme.card2(), Theme.accent(), () -> { selWp = wp; pick = Pick.SHARE_PIN; picked.clear(); go(P.PICK); }); r = pillBtn2(g, "Go", r, ry, Theme.accent(), 0xFFFFFFFF, () -> Phone.navigateTo(wp));
                txt(g, fit(wp.name, r - x - 12), x + 8, ry + 2, Theme.text()); txt(g, fit(wp.from != null ? "from " + wp.from : (int) wp.x + " " + (int) wp.z, r - x - 12), x + 8, ry + 3 + th(), Theme.sub(), 0.85f); ry += rowSmall;
            }
        } else {
            List<UUID> fl = friendsSorted(); if (fl.isEmpty()) { txt(g, "No friends yet", x + 10, ry + 6, Theme.sub()); return; }
            for (int i = start; i < fl.size() && i < start + 3; i++) {
                UUID u = fl.get(i); int r = x + w - 6; boolean sh = Phone.isSharing(u); boolean seen = Phone.friendPos.containsKey(u);
                r = pillBtn2(g, sh ? "Stop" : "Share", r, ry, sh ? Theme.RED : Theme.card2(), sh ? 0xFFFFFFFF : Theme.accent(), () -> Phone.toggleShare(u)); if (seen) r = pillBtn2(g, "Go", r, ry, Theme.accent(), 0xFFFFFFFF, () -> Phone.navigateTo(u));
                txt(g, fit(Phone.nameOf(u), r - x - 12), x + 8, ry + 2, Theme.text()); txt(g, seen ? "sharing with you" : sh ? "you share with them" : Phone.where(u), x + 8, ry + 3 + th(), seen ? Theme.GREEN : Theme.sub(), 0.85f); ry += rowSmall;
            }
        }
    }
    private int pillBtn2(GuiGraphicsExtractor g, String l, int rightX, int y, int bg, int fg, Runnable r) { int w = tw(l, 0.9f) + 10; btn(g, l, rightX - w, y + 1, w, 17, bg, fg, r); return rightX - w - 3; }
    private void savePin() { String n = inputText(); if (!n.isEmpty()) { Phone.addWaypoint(n); inputClear(); mapTab = 1; dropInput(); } }

    // =============== Settings ===============
    private int setRowToggle(GuiGraphicsExtractor g, int y, String label, boolean on, Runnable r) {
        int h = th() + 12; if (vis(y, h)) { card(g, px + 8, y, pw - 16, h - 2); txt(g, fit(label, pw - 70), px + 16, y + (h - 2 - th()) / 2, Theme.text()); toggle(g, px + pw - 40, y + (h - 2 - 14) / 2, on); tap(px + 8, y, pw - 16, h - 2, r); } return y + h;
    }
    private int setRowNav(GuiGraphicsExtractor g, int y, String label, String value, Runnable r) {
        int h = th() + 12; if (vis(y, h)) { card(g, px + 8, y, pw - 16, h - 2); txt(g, label, px + 16, y + (h - 2 - th()) / 2, Theme.text()); rgt(g, "›", px + pw - 16, y + (h - 2 - th()) / 2, Theme.sub()); if (value != null) rgt(g, fit(value, pw / 2 - 20), px + pw - 28, y + (h - 2 - th()) / 2, Theme.sub()); if (r != null) tap(px + 8, y, pw - 16, h - 2, r); } return y + h;
    }
    private int setHeader(GuiGraphicsExtractor g, int y, String s) { if (vis(y, th() + 6)) sectionTitle(g, s, y + 4); return y + th() + 8; }
    private void pageSettings(GuiGraphicsExtractor g) {
        nav(g, "Settings", P.HOME, null, null, true); int y0 = top, y = y0 - scroll; Phone.State st = Phone.st; String me = Phone.myName();
        if (vis(y, 40)) { card(g, px + 8, y, pw - 16, 38); Draw.selfHead(g, px + 14, y + 6, 26); txt(g, me, px + 46, y + 7, Theme.text()); txt(g, Phone.relay.status, px + 46, y + 8 + th(), Phone.relay.authed ? Theme.GREEN : Theme.RED, 0.88f); } y += 44;
        y = setHeader(g, y, "Appearance");
        y = setRowToggle(g, y, "Dark mode", st.dark, () -> { st.dark = !st.dark; Phone.save(); });
        y = setRowNav(g, y, "Wallpaper", null, () -> go(P.WALLPAPERS));
        y = setHeader(g, y + 4, "Privacy");
        y = setRowToggle(g, y, "Show what I'm playing", st.activity, () -> { st.activity = !st.activity; Phone.save(); });
        y = setRowToggle(g, y, "Do Not Disturb", st.dnd, () -> { st.dnd = !st.dnd; Phone.save(); });
        y = setRowToggle(g, y, "Minimap (top-left)", st.minimap, () -> { st.minimap = !st.minimap; Phone.save(); });
        y = setRowToggle(g, y, "Maps on this server", Phone.mapOn(), () -> Phone.setMap(!Phone.mapOn()));
        int hh = th() + 12; if (vis(y, hh)) btn(g, "Stop sharing my location", px + 8, y, pw - 16, hh - 2, Theme.card(), Theme.RED, Phone::stopAllSharing); y += hh;
        y = setHeader(g, y + 4, "Camera");
        y = setRowToggle(g, y, "Swap red/blue in photos", st.swapRB, () -> { st.swapRB = !st.swapRB; Phone.save(); });
        y = setRowNav(g, y, "Picture quality", Tex.status().startsWith("Sharp") ? "Sharp" : Tex.status().startsWith("Basic") ? "Basic" : "Checking", null);
        y = setHeader(g, y + 4, "Connection");
        y = setRowNav(g, y, "Relay server", Phone.relay.authed ? "Connected" : "Offline", () -> go(P.RELAY));
        y = setRowNav(g, y, "Simple Voice Chat", Phone.svcInstalled() ? "Installed" : "Missing", Phone.svcInstalled() ? null : () -> Util.getPlatform().openUri("https://modrinth.com/plugin/simple-voice-chat"));
        y = setRowNav(g, y, "Server voice calls", Phone.svcReady() ? "Supported" : "Relay only", null);
        setMax(y - y0 + scroll + 6);
    }
    private void pageWallpapers(GuiGraphicsExtractor g) {
        nav(g, "Wallpaper", P.SETTINGS, null, null, false); int cols = 3, gap = 6, tw = (pw - 16 - gap * 2) / cols, th = tw * 17 / 10; int y = top - scroll;
        int total = Theme.WALLS.length + wallList.size();
        for (int i = 0; i < total; i += cols) {
            if (vis(y, th + 14)) for (int j = 0; j < cols && i + j < total; j++) {
                int idx = i + j, x = px + 8 + j * (tw + gap); boolean custom = idx >= Theme.WALLS.length; String file = custom ? wallList.get(idx - Theme.WALLS.length).getAbsolutePath() : "";
                boolean selected = custom ? (Phone.st.wallpaper < 0 && file.equals(Phone.st.wallFile)) : Phone.st.wallpaper == idx;
                if (selected) rr(g, x - 2, y - 2, tw + 4, th + 4, 8, Theme.accent());
                drawWall(g, x, y, tw, th, custom ? -1 : idx, file, 6);
                String nm = custom ? wallList.get(idx - Theme.WALLS.length).getName() : Theme.WALLS[idx].name(); ctr(g, fit(nm, tw), x + tw / 2, y + th + 2, Theme.sub());
                tap(x, y, tw, th, () -> { if (custom) { Phone.st.wallpaper = -1; Phone.st.wallFile = file; } else { Phone.st.wallpaper = idx; Phone.st.wallFile = ""; } Phone.save(); });
            }
            y += th + 16;
        }
        int saved = bottom; setMax(((total + cols - 1) / cols) * (th + 16) + 6); bottom = saved - 0;
        int iy = bottom - 20; ensureInput("wallpath", px + 8, iy, pw - 58, "Add image: paste a file path", this::addWallpaper); drawInput(g, px + 8, iy, pw - 58); btn(g, "Add", px + pw - 46, iy, 38, 18, Theme.accent(), 0xFFFFFFFF, this::addWallpaper);
    }
    private void addWallpaper() {
        String p = inputText().replace("\"", ""); if (p.isEmpty()) return;
        try { File src = new File(p); if (!src.isFile()) { Phone.toast("File not found"); return; } File dst = new File(Theme.wallDir(), src.getName()); Files.copy(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
            Phone.st.wallpaper = -1; Phone.st.wallFile = dst.getAbsolutePath(); Phone.save(); wallList = Theme.wallFiles(); inputClear(); Phone.toast("Wallpaper added"); } catch (Exception e) { Phone.toast("Could not add that image"); }
    }
    private void pageRelay(GuiGraphicsExtractor g) {
        nav(g, "Relay server", P.SETTINGS, null, null, false); int y = top + 4;
        for (String l : wrap("The relay connects calls, messages and locations between players. Everyone must use the same relay.", pw - 28)) { txt(g, l, px + 14, y, Theme.sub(), 0.9f); y += th(); } y += 8;
        ensureInput("relay", px + 8, y, pw - 16, "host:port", this::saveRelay); if (input != null && input.getValue().isEmpty() && !relayFilled) { input.setValue(Phone.st.relay); relayFilled = true; }
        drawInput(g, px + 8, y, pw - 16); y += 26;
        btn(g, "Save and reconnect", px + 8, y, pw - 16, th() + 10, Theme.accent(), 0xFFFFFFFF, this::saveRelay); y += th() + 16;
        btn(g, "Use default", px + 8, y, pw - 16, th() + 10, Theme.card2(), Theme.text(), () -> { Phone.st.relay = Proto.DEFAULT_RELAY; Phone.save(); Phone.relay.reconnect(); if (input != null) input.setValue(Proto.DEFAULT_RELAY); }); y += th() + 18;
        txt(g, "Status: " + Phone.relay.status, px + 14, y, Phone.relay.authed ? Theme.GREEN : Theme.RED);
    }
    private boolean relayFilled;
    private void saveRelay() { String a = inputText(); if (!a.isEmpty()) { Phone.st.relay = a.replace("tcp://", ""); Phone.save(); Phone.relay.reconnect(); Phone.toast("Relay saved"); } }

    // =============== Call screen ===============
    private void pageCall(GuiGraphicsExtractor g) {
        Calls.Session s = Calls.cur; if (s == null) { go(P.HOME); return; }
        rr(g, px, py, pw, ph, 19, 0xFF101014); int white = 0xFFFFFFFF, sub = 0xFF9A9AA0, cx = px + pw / 2; List<UUID> mem = new ArrayList<>(s.members);
        String status = s.active ? String.format("%d:%02d  -  %s", s.seconds() / 60, s.seconds() % 60, s.video ? (Phone.offhandFree() ? (s.camBack ? "back camera" : "front camera") : "back camera (off-hand busy)") : s.mode.equals("SVC") ? "Simple Voice Chat" : "via relay") : s.incoming ? (s.video ? "FaceTime incoming..." : "Incoming call...") : "Calling...";
        int y = py + 28; ctr(g, fit(s.incoming && !s.active && s.inviter != null ? Phone.nameOf(s.inviter) + (mem.size() > 1 ? " +" + (mem.size() - 1) : "") : Calls.title(s), pw - 24), cx, y, white); y += th() + 2; ctr(g, status, cx, y, sub); y += th() + 8;
        int ctrlH = th() + 12, ctrlY = bottom - ctrlH - 4; int area = ctrlY - 8 - y;
        if (s.video && s.active) {
            int n = Math.max(1, Math.min(4, mem.size())), cols = n == 1 ? 1 : 2, rows = (n + cols - 1) / cols, gp = 4;
            int tw0 = (pw - 16 - (cols - 1) * gp) / cols, thh = Math.min((area - (rows - 1) * gp) / rows, tw0 * 4 / 3);
            for (int i = 0; i < n && i < mem.size(); i++) {
                UUID u = mem.get(i); int x = px + 8 + (i % cols) * (tw0 + gp), ty = y + (i / cols) * (thh + gp); rr(g, x, ty, tw0, thh, 9, 0xFF1C1C20);
                Media.Pic pic = s.rPic.get(u);
                if (pic != null) { int pwid = Math.min(tw0, thh * 3 / 4), phgt = pwid * 4 / 3; Draw.pic(g, pic, x + (tw0 - pwid) / 2, ty + (thh - phgt) / 2, pwid, phgt); }
                else { int hs = Math.max(16, Math.min(thh - 20, 40)); Draw.head(g, font, u, Phone.nameOf(u), x + (tw0 - hs) / 2, ty + (thh - 10 - hs) / 2, hs); ctr(g, "waiting for video...", x + tw0 / 2, ty + thh / 2 + hs / 2 + 2, sub); }
                String lab = fit(Phone.nameOf(u), tw0 - 14) + (Boolean.TRUE.equals(s.rMuted.get(u)) ? " (muted)" : ""); rr(g, x + 3, ty + thh - th() - 6, tw(lab, 0.9f) + 8, th() + 3, 4, 0xAA000000); txt(g, lab, x + 7, ty + thh - th() - 4, white, 0.9f);
            }
            int mw = 40, mh = 53, mx0 = px + pw - mw - 12, my0 = ctrlY - mh - 8; rr(g, mx0 - 2, my0 - 2, mw + 4, mh + 4, 7, 0xFFFFFFFF);
            if (s.myPic != null) Draw.pic(g, s.myPic, mx0, my0, mw, mh); else { rr(g, mx0, my0, mw, mh, 5, 0xFF2C2C30); Draw.selfHead(g, mx0 + 4, my0 + 10, 32); }
        } else {
            int rh = Math.max(26, 2 * th() + 6), maxRows = Math.max(1, area / rh);
            for (int i = 0; i < Math.min(mem.size(), maxRows); i++) {
                UUID u = mem.get(i); int ry = y + i * rh; rr(g, px + 8, ry, pw - 16, rh - 3, 9, 0xFF1C1C20);
                boolean talk = Calls.audio.talking(u); if (talk) Draw.circle(g, px + 22, ry + (rh - 3) / 2, 12, Theme.GREEN); Draw.head(g, font, u, Phone.nameOf(u), px + 14, ry + (rh - 3 - 16) / 2, 16);
                txt(g, fit(Phone.nameOf(u), pw - 130), px + 36, ry + 3, white); txt(g, Boolean.TRUE.equals(s.rMuted.get(u)) ? "muted" : (s.active ? (s.mode.equals("SVC") ? "Simple Voice Chat" : (int) (Calls.audio.getVolume(u) * 100) + "%") : "ringing"), px + 36, ry + 4 + th(), sub, 0.85f);
                if (s.active && s.mode.equals("RELAY")) { int bx = px + pw - 14; btn(g, "+", bx - 16, ry + (rh - 3 - 16) / 2, 16, 16, 0xFF2C2C30, white, () -> Calls.audio.setVolume(u, Calls.audio.getVolume(u) + 0.1f)); btn(g, "-", bx - 36, ry + (rh - 3 - 16) / 2, 16, 16, 0xFF2C2C30, white, () -> Calls.audio.setVolume(u, Calls.audio.getVolume(u) - 0.1f)); }
            }
            if (s.active && s.mode.equals("SVC")) ctr(g, "Volume: use Simple Voice Chat's own settings", cx, y + Math.min(mem.size(), maxRows) * rh + 2, sub);
        }
        if (s.incoming && !s.active) {
            btn(g, "Decline", px + 10, ctrlY, (pw - 28) / 2, ctrlH, Theme.RED, white, Calls::hangUp); btn(g, "Accept", px + 18 + (pw - 28) / 2, ctrlY, (pw - 28) / 2, ctrlH, Theme.GREEN, white, Calls::accept);
        } else {
            int n = s.video ? 4 : 3, bw = (pw - 20 - (n - 1) * 5) / n, x = px + 10;
            btn(g, Calls.muted() ? "Unmute" : "Mute", x, ctrlY, bw, ctrlH, Calls.muted() ? white : 0xFF2C2C30, Calls.muted() ? 0xFF000000 : white, Calls::toggleMute); x += bw + 5;
            btn(g, "Add", x, ctrlY, bw, ctrlH, 0xFF2C2C30, white, () -> { if (s.active) { pick = Pick.ADD_CALL; picked.clear(); go(P.PICK); } }); x += bw + 5;
            if (s.video) { btn(g, Phone.offhandFree() ? (s.camBack ? "Back" : "Front") : "Back", x, ctrlY, bw, ctrlH, 0xFF2C2C30, white, () -> { if (Phone.offhandFree()) Calls.setCamBack(!s.camBack); else Phone.toast("Empty your off-hand to use the front camera"); }); x += bw + 5; }
            btn(g, "End", x, ctrlY, bw, ctrlH, Theme.RED, white, Calls::hangUp);
        }
    }

    // =============== events ===============
    @Override public boolean mouseClicked(MouseButtonEvent ev, boolean dbl) {
        for (int i = hits.size() - 1; i >= 0; i--) { Hit h = hits.get(i); if (ev.x() >= h.x() && ev.x() < h.x() + h.w() && ev.y() >= h.y() && ev.y() < h.y() + h.h()) { h.r().run(); return true; } }
        return super.mouseClicked(ev, dbl);
    }
    @Override public boolean mouseScrolled(double x, double y, double sx, double sy) {
        if (page == P.MAPS && Phone.mapOn() && y > py + 44 && y < sheetTop) { zoomIdx = Math.max(0, Math.min(ZOOM.length - 1, zoomIdx + (sy > 0 ? -1 : 1))); map.reset(); return true; }
        int d = (int) Math.signum(sy) * 12; scroll += page == P.CHAT ? d : -d; scroll = Math.max(0, Math.min(scroll, maxScroll)); return true;
    }
    @Override public boolean keyPressed(KeyEvent ev) {
        if (input != null) { if (ev.key() == 257 || ev.key() == 335) { onEnter.run(); return true; } return super.keyPressed(ev); }
        if (ev.key() == 80) { onClose(); return true; }
        return super.keyPressed(ev);
    }
}
