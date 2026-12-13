package com.phonemod;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/** Top-down map from loaded chunks. Rebuilds a few rows per frame (no lag spikes) and keeps merged rectangles ready to draw. */
final class MapView {
    final int cols, rows;
    private int[] cur, next, heights; private int row, ncx, ncz, nstep;
    int[] rects; int curCx, curCz, curStep = 1; boolean ready;

    MapView(int cols, int rows) { this.cols = cols; this.rows = rows; next = new int[cols * rows]; heights = new int[cols * rows]; }

    void tick(ClientLevel lv, int px, int pz, int py, int step, int budget) {
        if (row == 0) { ncx = px; ncz = pz; nstep = step; }
        boolean ceil = lv.dimensionType().hasCeiling();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int end = Math.min(rows, row + budget);
        for (int j = row; j < end; j++) for (int i = 0; i < cols; i++) {
            int wx = ncx + (i - cols / 2) * nstep, wz = ncz + (j - rows / 2) * nstep, k = j * cols + i;
            if (!lv.getChunkSource().hasChunk(wx >> 4, wz >> 4)) { next[k] = 0x1E1E22; heights[k] = Integer.MIN_VALUE; continue; }
            int y;
            if (ceil) { y = py - 48; for (int t = py + 2; t > py - 48; t--) { p.set(wx, t, wz); if (!lv.getBlockState(p).isAir()) { y = t; break; } } }
            else y = lv.getHeight(Heightmap.Types.WORLD_SURFACE, wx, wz) - 1;
            p.set(wx, y, wz); BlockState s = lv.getBlockState(p);
            heights[k] = y; next[k] = s.getMapColor(lv, p).col & 0xFFFFFF;
        }
        row = end;
        if (row >= rows) {
            for (int j = 1; j < rows; j++) for (int i = 0; i < cols; i++) { // relief shading
                int k = j * cols + i, h0 = heights[k], h1 = heights[k - cols]; if (h0 == Integer.MIN_VALUE || h1 == Integer.MIN_VALUE) continue;
                float f = h0 > h1 ? 1.12f : h0 < h1 ? 0.82f : 1f; int c = next[k];
                next[k] = Math.min(255, (int) ((c >> 16 & 255) * f)) << 16 | Math.min(255, (int) ((c >> 8 & 255) * f)) << 8 | Math.min(255, (int) ((c & 255) * f));
            }
            rects = Media.rects(next, cols, rows, false); curCx = ncx; curCz = ncz; curStep = nstep; ready = true; row = 0;
        }
    }
    void reset() { row = 0; ready = false; rects = null; }
}
