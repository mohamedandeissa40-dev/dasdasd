package com.phonemod;

import java.io.File;
import java.util.*;
import javax.imageio.ImageIO;
import net.fabricmc.loader.api.FabricLoader;

/** Colours (dark/light) and wallpapers (12 built in + your own images). */
final class Theme {
    private Theme() {}
    static boolean dark() { return Phone.st.dark; }
    static int bg() { return dark() ? 0xFF000000 : 0xFFF2F2F7; }
    static int card() { return dark() ? 0xFF1C1C1E : 0xFFFFFFFF; }
    static int card2() { return dark() ? 0xFF2C2C2E : 0xFFE5E5EA; }
    static int text() { return dark() ? 0xFFFFFFFF : 0xFF000000; }
    static int sub() { return dark() ? 0xFF8E8E93 : 0xFF6C6C70; }
    static int sep() { return dark() ? 0xFF38383A : 0xFFD1D1D6; }
    static int accent() { return dark() ? 0xFF0A84FF : 0xFF007AFF; }
    static final int GREEN = 0xFF30D158, RED = 0xFFFF453A, ORANGE = 0xFFFF9F0A, WHITE = 0xFFFFFFFF;

    record Wall(String name, int[] stops, int deco) {}
    static final Wall[] WALLS = {
        new Wall("Aurora", new int[]{0x0B1B3A, 0x1F6F78, 0x7B2FF2}, 1), new Wall("Sunset", new int[]{0x2B1055, 0xD53369, 0xFFB75E}, 1),
        new Wall("Ocean", new int[]{0x001F3F, 0x0074D9, 0x7FDBFF}, 2), new Wall("Forest", new int[]{0x0B3D2E, 0x2E8B57, 0xA8E063}, 3),
        new Wall("Midnight", new int[]{0x000000, 0x1B1B2F}, 3), new Wall("Peach", new int[]{0xFF9A9E, 0xFAD0C4}, 1),
        new Wall("Lavender", new int[]{0x667EEA, 0x764BA2}, 2), new Wall("Mint", new int[]{0x00B09B, 0x96C93D}, 1),
        new Wall("Ember", new int[]{0x200122, 0x6F0000, 0xFF8008}, 3), new Wall("Graphite", new int[]{0x232526, 0x414345}, 2),
        new Wall("Candy", new int[]{0xFF6FD8, 0x3813C2}, 1), new Wall("Sand", new int[]{0xF7971E, 0xFFD200}, 3)};

    static int grad(int[] stops, float t) {
        t = Math.max(0, Math.min(1, t)); float p = t * (stops.length - 1); int i = Math.min((int) p, stops.length - 2); return Draw.lerp(0xFF000000 | stops[i], 0xFF000000 | stops[i + 1], p - i);
    }

    // ----- user wallpapers -----
    static File wallDir() { File d = new File(FabricLoader.getInstance().getConfigDir().toFile(), "phonemod/wallpapers"); d.mkdirs(); return d; }
    static List<File> wallFiles() {
        File[] fs = wallDir().listFiles((d, n) -> { String l = n.toLowerCase(); return l.endsWith(".png") || l.endsWith(".jpg") || l.endsWith(".jpeg"); });
        List<File> l = fs == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(fs)); l.sort(Comparator.comparing(File::getName)); return l;
    }
    static final int WW = 60, WH = 120;
    private static final Map<String, int[]> cache = new HashMap<>();
    /** Image -> merged rectangles on a 60x120 grid (cover-cropped). Null if it can't be read. */
    static int[] imageRects(String path) {
        if (path == null || path.isEmpty()) return null;
        if (cache.containsKey(path)) return cache.get(path);
        int[] r = null;
        try {
            var img = ImageIO.read(new File(path));
            if (img != null) {
                int iw = img.getWidth(), ih = img.getHeight(); double sc = Math.max(WW / (double) iw, WH / (double) ih);
                int[] px = new int[WW * WH];
                for (int y = 0; y < WH; y++) for (int x = 0; x < WW; x++) { int sx = (int) ((x - WW / 2.0) / sc + iw / 2.0), sy = (int) ((y - WH / 2.0) / sc + ih / 2.0); px[y * WW + x] = img.getRGB(Math.max(0, Math.min(iw - 1, sx)), Math.max(0, Math.min(ih - 1, sy))) & 0xFFFFFF; }
                r = Media.rects(px, WW, WH, true);
            }
        } catch (Exception ignored) {}
        cache.put(path, r); return r;
    }
}
