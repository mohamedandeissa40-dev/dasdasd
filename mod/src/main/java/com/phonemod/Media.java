package com.phonemod;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Photo / video / frame encoding. Pure Java. Pixels are 0xRRGGBB ints, colours are reduced to 16 levels per channel so they compress and merge well. */
final class Media {
    private Media() {}
    static final class Video { int w, h, fps; List<int[]> frames = new ArrayList<>(); byte[] audio = new byte[0]; }

    static int quant(int c) { return (c & 0xF0) | 0x08; }
    static int q(int rgb) { return quant(rgb >> 16 & 255) << 16 | quant(rgb >> 8 & 255) << 8 | quant(rgb & 255); }

    static byte[] deflate(byte[] raw, int level) {
        Deflater d = new Deflater(level); d.setInput(raw); d.finish();
        ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] buf = new byte[8192];
        while (!d.finished()) o.write(buf, 0, d.deflate(buf));
        d.end(); return o.toByteArray();
    }
    static byte[] inflate(byte[] z, int rawLen) throws IOException {
        Inflater inf = new Inflater(); inf.setInput(z); byte[] out = new byte[rawLen];
        try { int n = 0; while (n < rawLen && !inf.finished()) { int r = inf.inflate(out, n, rawLen - n); if (r == 0 && (inf.needsInput() || inf.needsDictionary())) break; n += r; } if (n != rawLen) throw new IOException("short"); }
        catch (DataFormatException e) { throw new IOException(e); } finally { inf.end(); }
        return out;
    }

    /** Layout: short w, short h, int zlen, zlib(rgb*3). */
    static byte[] packImage(int w, int h, int[] rgb, int level) {
        byte[] raw = new byte[w * h * 3];
        for (int i = 0; i < w * h; i++) { int c = rgb[i]; raw[3 * i] = (byte) quant(c >> 16 & 255); raw[3 * i + 1] = (byte) quant(c >> 8 & 255); raw[3 * i + 2] = (byte) quant(c & 255); }
        byte[] z = deflate(raw, level);
        ByteArrayOutputStream o = new ByteArrayOutputStream(); DataOutputStream d = new DataOutputStream(o);
        try { d.writeShort(w); d.writeShort(h); d.writeInt(z.length); d.write(z); } catch (IOException ignored) {}
        return o.toByteArray();
    }
    static int[] unpackImage(DataInputStream in, int[] dims) throws IOException {
        int w = in.readUnsignedShort(), h = in.readUnsignedShort(), zl = in.readInt();
        if (w < 1 || h < 1 || w > 512 || h > 512 || zl < 0 || zl > 400_000) throw new IOException("bad image");
        byte[] z = new byte[zl]; in.readFully(z);
        byte[] raw = inflate(z, w * h * 3); int[] rgb = new int[w * h];
        for (int i = 0; i < w * h; i++) rgb[i] = (raw[3 * i] & 255) << 16 | (raw[3 * i + 1] & 255) << 8 | (raw[3 * i + 2] & 255);
        dims[0] = w; dims[1] = h; return rgb;
    }

    static byte[] packVideo(int w, int h, int fps, List<int[]> frames, byte[] audio) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(); DataOutputStream d = new DataOutputStream(o);
        try {
            d.writeByte('V'); d.writeByte(fps); d.writeShort(frames.size()); d.writeInt(audio.length);
            for (int[] f : frames) { byte[] p = packImage(w, h, f, Deflater.BEST_COMPRESSION); d.writeInt(p.length); d.write(p); }
            d.write(audio);
        } catch (IOException ignored) {}
        return o.toByteArray();
    }
    static Video unpackVideo(byte[] b) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(b));
        if (in.readByte() != 'V') throw new IOException("not video");
        Video v = new Video(); v.fps = in.readUnsignedByte(); int n = in.readUnsignedShort(); int al = in.readInt();
        if (n > 400 || al < 0 || al > 2_000_000) throw new IOException("bad video");
        int[] dims = new int[2];
        for (int i = 0; i < n; i++) { int len = in.readInt(); byte[] p = new byte[len]; in.readFully(p); v.frames.add(unpackImage(new DataInputStream(new ByteArrayInputStream(p)), dims)); v.w = dims[0]; v.h = dims[1]; }
        v.audio = new byte[al]; in.readFully(v.audio); return v;
    }

    /** Merge equal-colour pixels into rectangles so a picture costs a few hundred fills instead of thousands. Flat array: x,y,w,h,rgb. */
    static int[] rects(int[] rgb, int w, int h) { return rects(rgb, w, h, true); }
    static int[] rects(int[] rgb, int w, int h, boolean quantize) {
        List<int[]> out = new ArrayList<>(); Map<Long, int[]> open = new HashMap<>(), next;
        for (int y = 0; y < h; y++) {
            next = new HashMap<>(); int x = 0;
            while (x < w) {
                int c = quantize ? q(rgb[y * w + x]) : (rgb[y * w + x] & 0xFFFFFF), e = x + 1;
                while (e < w && (quantize ? q(rgb[y * w + e]) : (rgb[y * w + e] & 0xFFFFFF)) == c) e++;
                long key = ((long) x << 40) | ((long) (e - x) << 24) | c; int[] r = open.get(key);
                if (r != null && r[1] + r[3] == y) { r[3]++; next.put(key, r); }
                else { r = new int[]{x, y, e - x, 1, c}; out.add(r); next.put(key, r); }
                x = e;
            }
            open = next;
        }
        int[] flat = new int[out.size() * 5]; int i = 0;
        for (int[] r : out) { System.arraycopy(r, 0, flat, i, 5); i += 5; }
        return flat;
    }

    /** Nearest/box downscale of an arbitrary ARGB/RGB buffer. */
    static int[] scale(int[] src, int sw, int sh, int dw, int dh) {
        int[] d = new int[dw * dh];
        for (int y = 0; y < dh; y++) for (int x = 0; x < dw; x++) d[y * dw + x] = src[Math.min(sh - 1, y * sh / dh) * sw + Math.min(sw - 1, x * sw / dw)] & 0xFFFFFF;
        return d;
    }

    // G.711 mu-law, 8-bit
    static byte lin2ulaw(int pcm) {
        int sign = pcm < 0 ? 0x80 : 0; if (pcm < 0) pcm = -pcm; if (pcm > 32635) pcm = 32635; pcm += 0x84;
        int exp = 7; for (int m = 0x4000; (pcm & m) == 0 && exp > 0; m >>= 1) exp--;
        int man = (pcm >> (exp + 3)) & 0x0F; return (byte) ~(sign | (exp << 4) | man);
    }
    static int ulaw2lin(byte u) {
        u = (byte) ~u; int sign = u & 0x80, exp = (u >> 4) & 7, man = u & 15; int s = ((man << 3) + 0x84) << exp; s -= 0x84; return sign != 0 ? -s : s;
    }

    // ================= v4: sharp pictures (JPEG) =================
    /** A decoded picture. ver changes whenever the pixels change (used by the texture cache). */
    static final class Pic {
        final String key; final int w, h; int[] rgb; long ver; private int[] rects;
        Pic(String key, int w, int h, int[] rgb) { this.key = key; this.w = w; this.h = h; this.rgb = rgb; }
        int[] rects() { if (rects == null) rects = Media.rects(rgb, w, h); return rects; }
        void set(int[] px) { rgb = px; rects = null; ver++; }
    }
    static final class Img { int w, h; int[] rgb; }

    static byte[] packJpeg(int w, int h, int[] rgb, float quality) {
        try {
            java.awt.image.BufferedImage bi = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB); bi.setRGB(0, 0, w, h, rgb, 0, w);
            javax.imageio.ImageWriter wr = javax.imageio.ImageIO.getImageWritersByFormatName("jpg").next(); javax.imageio.ImageWriteParam p = wr.getDefaultWriteParam();
            p.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT); p.setCompressionQuality(quality);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            try (javax.imageio.stream.ImageOutputStream ios = javax.imageio.ImageIO.createImageOutputStream(o)) { wr.setOutput(ios); wr.write(null, new javax.imageio.IIOImage(bi, null, null), p); }
            wr.dispose(); return o.toByteArray();
        } catch (IOException e) { return new byte[0]; }
    }
    static Img unpackJpeg(byte[] b) throws IOException {
        java.awt.image.BufferedImage bi = javax.imageio.ImageIO.read(new ByteArrayInputStream(b));
        if (bi == null || bi.getWidth() > 2048 || bi.getHeight() > 2048) throw new IOException("bad jpeg");
        Img i = new Img(); i.w = bi.getWidth(); i.h = bi.getHeight(); i.rgb = bi.getRGB(0, 0, i.w, i.h, null, 0, i.w); for (int k = 0; k < i.rgb.length; k++) i.rgb[k] &= 0xFFFFFF; return i;
    }
    /** JPEG (new) or the old 16-colour format. */
    static Img unpackAny(byte[] b) throws IOException {
        if (b.length > 2 && (b[0] & 255) == 0xFF && (b[1] & 255) == 0xD8) return unpackJpeg(b);
        int[] d = new int[2]; Img i = new Img(); i.rgb = unpackImage(new DataInputStream(new ByteArrayInputStream(b)), d); i.w = d[0]; i.h = d[1]; return i;
    }

    /** Average of the source pixels that fall in each output pixel (crisp downscale). */
    static int[] box(int[] src, int sw, int sh, int dw, int dh) {
        int[] d = new int[dw * dh];
        for (int y = 0; y < dh; y++) {
            int y0 = y * sh / dh, y1 = Math.max(y0 + 1, (y + 1) * sh / dh), ys = Math.max(1, (y1 - y0 + 2) / 3);
            for (int x = 0; x < dw; x++) {
                int x0 = x * sw / dw, x1 = Math.max(x0 + 1, (x + 1) * sw / dw), xs = Math.max(1, (x1 - x0 + 2) / 3); int r = 0, g = 0, b = 0, n = 0;
                for (int yy = y0; yy < y1; yy += ys) for (int xx = x0; xx < x1; xx += xs) { int c = src[yy * sw + xx]; r += c >> 16 & 255; g += c >> 8 & 255; b += c & 255; n++; }
                d[y * dw + x] = (r / n) << 16 | (g / n) << 8 | (b / n);
            }
        }
        return d;
    }
    static int[] bilinear(int[] src, int sw, int sh, int dw, int dh) {
        int[] d = new int[dw * dh];
        for (int y = 0; y < dh; y++) {
            double fy = Math.max(0, (y + 0.5) * sh / dh - 0.5); int y0 = Math.min(sh - 1, (int) fy), y1 = Math.min(sh - 1, y0 + 1); double wy = fy - y0;
            for (int x = 0; x < dw; x++) {
                double fx = Math.max(0, (x + 0.5) * sw / dw - 0.5); int x0 = Math.min(sw - 1, (int) fx), x1 = Math.min(sw - 1, x0 + 1); double wx = fx - x0;
                int c00 = src[y0 * sw + x0], c10 = src[y0 * sw + x1], c01 = src[y1 * sw + x0], c11 = src[y1 * sw + x1]; int out = 0;
                for (int sft = 16; sft >= 0; sft -= 8) { double v = (c00 >> sft & 255) * (1 - wx) * (1 - wy) + (c10 >> sft & 255) * wx * (1 - wy) + (c01 >> sft & 255) * (1 - wx) * wy + (c11 >> sft & 255) * wx * wy; out |= ((int) Math.round(v)) << sft; }
                d[y * dw + x] = out;
            }
        }
        return d;
    }
    static int[] resize(int[] src, int sw, int sh, int dw, int dh) {
        if (sw == dw && sh == dh) return src; return dw <= sw && dh <= sh ? box(src, sw, sh, dw, dh) : bilinear(src, sw, sh, dw, dh);
    }

    /** New video format: 'W', fps, frame count, audio length, then JPEG frames, then mu-law audio. Reads the old 'V' format too. */
    static byte[] packVideoJ(int fps, List<int[]> frames, int w, int h, byte[] audio, float q) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(); DataOutputStream d = new DataOutputStream(o);
        try {
            d.writeByte('W'); d.writeByte(fps); d.writeShort(frames.size()); d.writeInt(audio.length);
            for (int[] f : frames) { byte[] p = packJpeg(w, h, f, q); d.writeInt(p.length); d.write(p); }
            d.write(audio);
        } catch (IOException ignored) {}
        return o.toByteArray();
    }
    static final class VideoJ { int fps; List<Img> frames = new ArrayList<>(); byte[] audio = new byte[0]; }
    static VideoJ unpackVideoAny(byte[] b) throws IOException {
        if (b.length > 0 && b[0] == 'V') { Video v = unpackVideo(b); VideoJ j = new VideoJ(); j.fps = v.fps; j.audio = v.audio; for (int[] f : v.frames) { Img i = new Img(); i.w = v.w; i.h = v.h; i.rgb = f; j.frames.add(i); } return j; }
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(b));
        if (in.readByte() != 'W') throw new IOException("not video");
        VideoJ j = new VideoJ(); j.fps = in.readUnsignedByte(); int n = in.readUnsignedShort(), al = in.readInt();
        if (n > 600 || al < 0 || al > 2_000_000) throw new IOException("bad video");
        for (int i = 0; i < n; i++) { int len = in.readInt(); if (len < 0 || len > 400_000) throw new IOException("bad frame"); byte[] p = new byte[len]; in.readFully(p); j.frames.add(unpackJpeg(p)); }
        j.audio = new byte[al]; in.readFully(j.audio); return j;
    }
}
