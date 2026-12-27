package megler.test.data;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageFormat;
import android.renderscript.Allocation;
import android.renderscript.Element;
import android.renderscript.FieldPacker;
import android.renderscript.Float3;
import android.renderscript.Float4;
import android.renderscript.Matrix3f;
import android.renderscript.Matrix4f;
import android.renderscript.RSIllegalArgumentException;
import android.renderscript.RenderScript;
import android.renderscript.Script;
import android.renderscript.ScriptGroup;
import android.renderscript.ScriptIntrinsic3DLUT;
import android.renderscript.ScriptIntrinsicBlend;
import android.renderscript.ScriptIntrinsicBlur;
import android.renderscript.ScriptIntrinsicColorMatrix;
import android.renderscript.ScriptIntrinsicConvolve3x3;
import android.renderscript.ScriptIntrinsicConvolve5x5;
import android.renderscript.ScriptIntrinsicHistogram;
import android.renderscript.ScriptIntrinsicLUT;
import android.renderscript.ScriptIntrinsicResize;
import android.renderscript.ScriptIntrinsicYuvToRGB;
import android.renderscript.Type;

import java.nio.ByteBuffer;

/**
 * RenderScript's intrinsics as apps use them: the blurred picture behind a player's page, above all. What each makes is
 * reckoned here again, by its formula on floats, cell by cell, and compared to within one step.
 */
final class Scripts {
    private Scripts() {}

    static String all(Context c) {
        String s = blur(c);
        if (s.isEmpty()) s = cells(c);
        if (s.isEmpty()) s = copies(c);
        if (s.isEmpty()) s = rest(c);
        return s;
    }

    /** A picture with an edge, a slope and noise, each cell premultiplied. */
    private static Bitmap picture(int w, int h, int seed) {
        final int[] px = new int[w * h];
        final java.util.Random r = new java.util.Random(seed);
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                final int v = x < w / 3 ? 0 : x < 2 * w / 3 ? 255 : 255 * y / h;
                px[y * w + x] = 0xff000000 | v << 16 | (r.nextInt(256) << 8) | (x * 255 / w);
            }
        final Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        b.setPixels(px, 0, w, 0, 0, w, h);
        return b;
    }
    private static byte[] bytes(Bitmap b) {
        final byte[] v = new byte[b.getByteCount()];
        b.copyPixelsToBuffer(ByteBuffer.wrap(v));
        return v;
    }
    private static int clamp(int v, int hi) { return v < 0 ? 0 : v > hi ? hi : v; }

    /** Android's blur (frameworks/rs, rsCpuIntrinsicBlur): its weights, the columns first, then the rows. */
    private static byte[] blurred(byte[] in, int w, int h, int cells, float radius) {
        final int r = (int) Math.ceil(radius);
        final double sigma = 0.4 * radius + 0.6;
        final double[] k = new double[2 * r + 1], mid = new double[w * h * cells];
        double all = 0;
        for (int i = -r; i <= r; i++) all += k[i + r] = Math.exp(-i * i / (2 * sigma * sigma));
        final byte[] out = new byte[in.length];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w * cells; x++) {
                double s = 0;
                for (int i = -r; i <= r; i++) s += k[i + r] / all * (in[clamp(y + i, h - 1) * w * cells + x] & 255);
                mid[y * w * cells + x] = s;
            }
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                for (int j = 0; j < cells; j++) {
                    double s = 0;
                    for (int i = -r; i <= r; i++) s += k[i + r] / all * mid[(y * w + clamp(x + i, w - 1)) * cells + j];
                    out[(y * w + x) * cells + j] = (byte) (int) (s + 0.5);
                }
        return out;
    }
    private static String near(String what, byte[] want, byte[] got, int within) {
        if (want.length != got.length) return what + ": " + got.length + " bytes in place of " + want.length;
        for (int i = 0; i < want.length; i++)
            if (Math.abs((want[i] & 255) - (got[i] & 255)) > within) return what + ": byte " + i + " is " + (got[i] & 255) + " in place of " + (want[i] & 255);
        return "";
    }

    private static String blur(Context c) {
        final RenderScript rs = RenderScript.create(c);
        if (rs != RenderScript.create(c)) return "the process has two contexts of one kind";
        final Bitmap in = picture(77, 52, 1);
        final byte[] was = bytes(in);
        for (float radius : new float[] { 0.5f, 1, 4.2f, 12, 25 }) {
            final Bitmap out = Bitmap.createBitmap(77, 52, Bitmap.Config.ARGB_8888);
            final Allocation a = Allocation.createFromBitmap(rs, in), b = Allocation.createTyped(rs, a.getType());
            final ScriptIntrinsicBlur s = ScriptIntrinsicBlur.create(rs, Element.U8_4(rs));
            s.setRadius(radius);
            s.setInput(a);
            s.forEach(b);
            b.copyTo(out);
            String e = near("a blur of " + radius, blurred(was, 77, 52, 4, radius), bytes(out), 1);
            if (!e.isEmpty()) return e;
            a.destroy();
            b.destroy();
            s.destroy();
        }
        // An allocation made of a bitmap shares it: the script writes into the picture itself.
        final Bitmap shared = Bitmap.createBitmap(77, 52, Bitmap.Config.ARGB_8888);
        final Allocation a = Allocation.createFromBitmap(rs, in), b = Allocation.createFromBitmap(rs, shared);
        final ScriptIntrinsicBlur s = ScriptIntrinsicBlur.create(rs, Element.U8_4(rs));
        s.setInput(a);
        s.forEach(b);
        String e = near("a blur into a shared bitmap", blurred(was, 77, 52, 4, 5), bytes(shared), 1);
        if (!e.isEmpty()) return e;
        if (a.getUsage() != (Allocation.USAGE_SHARED | Allocation.USAGE_SCRIPT | Allocation.USAGE_GRAPHICS_TEXTURE)) return "a bitmap's allocation has the usage " + a.getUsage();
        // The bitmap drawn on since: the script sees it so. And into itself.
        in.eraseColor(0xff204060);
        s.forEach(b);
        b.copyTo(shared);
        if (shared.getPixel(0, 0) != 0xff204060 || shared.getPixel(76, 51) != 0xff204060) return "a bitmap changed since is blurred as it was: " + Integer.toHexString(shared.getPixel(0, 0));
        final Bitmap own = picture(40, 30, 2);
        final byte[] before = bytes(own);
        final Allocation self = Allocation.createFromBitmap(rs, own);
        s.setRadius(3);
        s.setInput(self);
        s.forEach(self);
        self.copyTo(own);
        e = near("a blur into its own input", blurred(before, 40, 30, 4, 3), bytes(own), 1);
        if (!e.isEmpty()) return e;
        // One byte a cell, and a part of the picture alone.
        final byte[] grey = new byte[33 * 20], got = new byte[33 * 20];
        new java.util.Random(3).nextBytes(grey);
        final Type t = new Type.Builder(rs, Element.U8(rs)).setX(33).setY(20).create();
        final Allocation g = Allocation.createTyped(rs, t), o = Allocation.createTyped(rs, t);
        g.copyFrom(grey);
        final ScriptIntrinsicBlur one = ScriptIntrinsicBlur.create(rs, Element.U8(rs));
        one.setInput(g);
        one.setRadius(6);
        one.forEach(o);
        o.copyTo(got);
        e = near("a blur of single bytes", blurred(grey, 33, 20, 1, 6), got, 1);
        if (!e.isEmpty()) return e;
        o.copyFrom(new byte[33 * 20]);
        one.forEach(o, new Script.LaunchOptions().setX(5, 9).setY(2, 4));
        o.copyTo(got);
        final byte[] whole = blurred(grey, 33, 20, 1, 6);
        for (int y = 0; y < 20; y++)
            for (int x = 0; x < 33; x++) {
                final boolean in5 = x >= 5 && x < 9 && y >= 2 && y < 4;
                if (Math.abs((got[y * 33 + x] & 255) - (in5 ? whole[y * 33 + x] & 255 : 0)) > 1) return "a part of a blur: " + x + "," + y + " is " + got[y * 33 + x];
            }
        try {
            s.setRadius(26);
            return "a radius of 26 was taken";
        } catch (RSIllegalArgumentException expected) { }
        // A big one, which several threads share.
        final Bitmap big = picture(700, 500, 4);
        final byte[] bigWas = bytes(big);
        final Allocation ba = Allocation.createFromBitmap(rs, big), bb = Allocation.createTyped(rs, ba.getType());
        s.setRadius(8);
        s.setInput(ba);
        s.forEach(bb);
        bb.copyTo(big);
        return near("a big blur", blurred(bigWas, 700, 500, 4, 8), bytes(big), 1);
    }

    private static Allocation of(RenderScript rs, byte[] v, int w, int h) {
        final Allocation a = Allocation.createTyped(rs, Type.createXY(rs, Element.U8_4(rs), w, h));
        a.copyFrom(v);
        return a;
    }
    private static byte[] read(Allocation a) {
        final byte[] v = new byte[a.getType().getX() * Math.max(1, a.getType().getY()) * a.getElement().getBytesSize()];
        a.copyTo(v);
        return v;
    }

    private static String cells(Context c) {
        final RenderScript rs = RenderScript.create(c);
        final int w = 9, h = 7;
        final byte[] v = new byte[w * h * 4], u = new byte[w * h * 4];
        new java.util.Random(5).nextBytes(v);
        new java.util.Random(6).nextBytes(u);
        final Allocation in = of(rs, v, w, h), out = Allocation.createTyped(rs, in.getType());
        // Grey, by a matrix; a matrix and something added.
        final ScriptIntrinsicColorMatrix m = ScriptIntrinsicColorMatrix.create(rs);
        m.setGreyscale();
        m.forEach(in, out);
        byte[] got = read(out);
        for (int i = 0; i < v.length; i += 4) {
            final double grey = 0.299 * (v[i] & 255) + 0.587 * (v[i + 1] & 255) + 0.114 * (v[i + 2] & 255);
            for (int k = 0; k < 3; k++) if (Math.abs(grey - (got[i + k] & 255)) > 1) return "grey: " + (got[i + k] & 255) + " in place of " + grey;
            if (got[i + 3] != v[i + 3]) return "grey: the alpha is " + got[i + 3];
        }
        m.setColorMatrix(new Matrix3f(new float[] { 0, 0, 1, 0, 1, 0, 1, 0, 0 }));
        m.setAdd(0.1f, 0, 0, 0);
        m.forEach(in, out);
        got = read(out);
        for (int i = 0; i < v.length; i += 4)
            if (Math.abs(Math.min(255, (v[i + 2] & 255) + 25.5) - (got[i] & 255)) > 1 || got[i + 1] != v[i + 1] || got[i + 2] != v[i]) return "red and blue changed places: cell " + i / 4;
        // Neighbours: a box, and the one cell alone.
        final float[] box = new float[9], five = new float[25];
        java.util.Arrays.fill(box, 1 / 9f);
        five[7] = 1;                                                    // (one up)
        final ScriptIntrinsicConvolve3x3 c3 = ScriptIntrinsicConvolve3x3.create(rs, Element.U8_4(rs));
        c3.setInput(in);
        c3.setCoefficients(box);
        c3.forEach(out);
        got = read(out);
        final ScriptIntrinsicConvolve5x5 c5 = ScriptIntrinsicConvolve5x5.create(rs, Element.U8_4(rs));
        c5.setInput(in);
        c5.setCoefficients(five);
        c5.forEach(out);
        final byte[] up = read(out);
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                for (int k = 0; k < 4; k++) {
                    double s = 0;
                    for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) s += (v[(clamp(y + j, h - 1) * w + clamp(x + i, w - 1)) * 4 + k] & 255) / 9.0;
                    final int at = (y * w + x) * 4 + k;
                    if (Math.abs(s - (got[at] & 255)) > 1) return "a box of nine at " + x + "," + y + ": " + (got[at] & 255) + " in place of " + s;
                    if (up[at] != v[(Math.max(0, y - 1) * w + x) * 4 + k]) return "the cell above, at " + x + "," + y + ": " + up[at];
                }
        // Tables.
        final ScriptIntrinsicLUT lut = ScriptIntrinsicLUT.create(rs, Element.U8_4(rs));
        for (int i = 0; i < 256; i++) {
            lut.setRed(i, 255 - i);
            lut.setBlue(i, i / 2);
        }
        lut.forEach(in, out);
        got = read(out);
        for (int i = 0; i < v.length; i += 4)
            if ((got[i] & 255) != 255 - (v[i] & 255) || got[i + 1] != v[i + 1] || (got[i + 2] & 255) != (v[i + 2] & 255) / 2 || got[i + 3] != v[i + 3]) return "tables: cell " + i / 4;
        // Two together.
        final ScriptIntrinsicBlend b = ScriptIntrinsicBlend.create(rs, Element.U8_4(rs));
        out.copyFrom(u);
        b.forEachMultiply(in, out);
        got = read(out);
        for (int i = 0; i < v.length; i++) if ((got[i] & 255) != (v[i] & 255) * (u[i] & 255) >> 8) return "multiplied: byte " + i;
        out.copyFrom(u);
        b.forEachAdd(in, out);
        got = read(out);
        for (int i = 0; i < v.length; i++) if ((got[i] & 255) != Math.min(255, (v[i] & 255) + (u[i] & 255))) return "added: byte " + i;
        out.copyFrom(u);
        b.forEachSrcAtop(in, out);
        got = read(out);
        for (int i = 0; i < v.length; i += 4)
            for (int k = 0; k < 4; k++) {
                final int want = k == 3 ? u[i + 3] & 255 : Math.min(255, (v[i + k] & 255) * (u[i + 3] & 255) + (u[i + k] & 255) * (255 - (v[i + 3] & 255)) >> 8);
                if ((got[i + k] & 255) != want) return "atop: byte " + (i + k) + " is " + (got[i + k] & 255) + " in place of " + want;
            }
        // Counted.
        final ScriptIntrinsicHistogram hist = ScriptIntrinsicHistogram.create(rs, Element.U8_4(rs));
        final Allocation counts = Allocation.createSized(rs, Element.I32_4(rs), 256);
        hist.setOutput(counts);
        hist.forEach(in);
        final int[] n = new int[1024];
        counts.copyTo(n);
        final int[] want = new int[1024];
        for (int i = 0; i < v.length; i++) want[(v[i] & 255) * 4 + (i & 3)]++;
        if (!java.util.Arrays.equals(n, want)) return "the counts of the values are others";
        final Allocation light = Allocation.createSized(rs, Element.U32(rs), 256);
        hist.setOutput(light);
        hist.setDotCoefficients(0, 1, 0, 0);
        hist.forEach_Dot(in);
        final int[] greens = new int[256];
        light.copyTo(greens);
        for (int i = 0; i < 256; i++) if (greens[i] != want[i * 4 + 1]) return "the count of the greens " + i + ": " + greens[i];
        return "";
    }

    private static String copies(Context c) {
        final RenderScript rs = RenderScript.create(c);
        // Rows of 5 cells of 3 bytes and one more: apart by more than they take, and not seen so from outside.
        final Allocation f = Allocation.createTyped(rs, Type.createXY(rs, Element.F32(rs), 5, 3));
        final float[] v = new float[15], got = new float[15];
        for (int i = 0; i < 15; i++) v[i] = i * 1.5f;
        f.copyFrom(v);
        f.copy2DRangeFrom(1, 1, 2, 2, new float[] { 100, 101, 102, 103 });
        f.copyTo(got);
        v[6] = 100;
        v[7] = 101;
        v[11] = 102;
        v[12] = 103;
        if (!java.util.Arrays.equals(v, got)) return "floats and a part of them: " + java.util.Arrays.toString(got);
        final float[] part = new float[4];
        f.copy2DRangeTo(1, 1, 2, 2, part);
        if (part[0] != 100 || part[3] != 103) return "a part read: " + java.util.Arrays.toString(part);
        final Allocation again = Allocation.createTyped(rs, f.getType());
        again.copyFrom(f);
        again.copy2DRangeFrom(0, 0, 2, 1, f, 1, 1);
        again.copyTo(got);
        if (got[0] != 100 || got[1] != 101 || got[2] != v[2] || got[14] != v[14]) return "cells of another allocation: " + java.util.Arrays.toString(got);
        final Allocation line = Allocation.createSized(rs, Element.I32(rs), 10);
        line.copy1DRangeFrom(4, 3, new int[] { 7, 8, 9 });
        final int[] ten = new int[10];
        line.copyTo(ten);
        if (ten[3] != 0 || ten[4] != 7 || ten[6] != 9 || ten[7] != 0) return "a line: " + java.util.Arrays.toString(ten);
        try {
            line.copyFrom(new float[10]);
            return "floats were taken for whole numbers";
        } catch (RSIllegalArgumentException expected) { }
        try {
            line.copyTo(new int[9]);
            return "an array too small was filled";
        } catch (RSIllegalArgumentException expected) { }
        try {
            line.copyFrom(Bitmap.createBitmap(10, 1, Bitmap.Config.ARGB_8888));
            return "a bitmap was taken for whole numbers";
        } catch (RSIllegalArgumentException expected) { }
        final Allocation three = Allocation.createSized(rs, Element.U8_3(rs), 3);
        if (three.getBytesSize() != 12) return "three cells of three are " + three.getBytesSize() + " bytes";
        three.setAutoPadding(true);
        three.copyFrom(new byte[] { 1, 2, 3, 4, 5, 6, 7, 8, 9 });
        final byte[] nine = new byte[9];
        three.copyTo(nine);
        three.setAutoPadding(false);
        final byte[] twelve = new byte[12];
        three.copyTo(twelve);
        if (nine[8] != 9 || twelve[4] != 4 || twelve[8] != 7) return "cells of three: " + java.util.Arrays.toString(nine) + " " + java.util.Arrays.toString(twelve);
        // Bitmaps of the other kinds (of 565 to within what its bits hold).
        for (Bitmap.Config k : new Bitmap.Config[] { Bitmap.Config.RGB_565, Bitmap.Config.ALPHA_8 }) {
            final Bitmap b = Bitmap.createBitmap(6, 4, k), o = Bitmap.createBitmap(6, 4, k);
            b.setPixel(2, 3, 0xffff8000);
            Allocation.createFromBitmap(rs, b).copyTo(o);
            final int p = o.getPixel(2, 3), q = b.getPixel(2, 3);
            if (Math.abs((p >> 16 & 255) - (q >> 16 & 255)) > 7 || Math.abs((p >> 8 & 255) - (q >> 8 & 255)) > 3 || Math.abs((p & 255) - (q & 255)) > 7
                    || p >>> 24 != q >>> 24 || o.getPixel(0, 0) != b.getPixel(0, 0)) return "a bitmap of " + k + ": " + Integer.toHexString(p) + " in place of " + Integer.toHexString(q);
        }
        final Type mips = new Type.Builder(rs, Element.U8(rs)).setX(8).setY(4).setMipmaps(true).create();
        if (mips.getCount() != 32 + 8 + 2 + 1) return "cells with mipmaps: " + mips.getCount();
        if (!Element.U8_4(rs).isCompatible(Element.RGBA_8888(rs)) || Element.U8_4(rs).isCompatible(Element.U8_3(rs)) || Element.RGB_565(rs).getBytesSize() != 2
                || Element.F32_3(rs).getBytesSize() != 16 || Element.createVector(rs, Element.DataType.UNSIGNED_8, 2).getVectorSize() != 2) return "elements' sizes";
        return "";
    }

    private static String rest(Context c) {
        final RenderScript rs = RenderScript.create(c);
        // YUV: bytes of NV21 as cameras give them, and an allocation of a YUV type.
        final int w = 6, h = 4;
        final byte[] nv = new byte[w * h * 3 / 2];
        java.util.Arrays.fill(nv, 0, w * h, (byte) 81);
        for (int i = w * h; i < nv.length; i += 2) {
            nv[i] = (byte) 240;
            nv[i + 1] = 90;
        }
        nv[0] = (byte) 235;
        final Allocation out = Allocation.createTyped(rs, Type.createXY(rs, Element.RGBA_8888(rs), w, h));
        final ScriptIntrinsicYuvToRGB y = ScriptIntrinsicYuvToRGB.create(rs, Element.U8_4(rs));
        for (int k = 0; k < 2; k++) {
            final Allocation in = k == 0 ? Allocation.createSized(rs, Element.U8(rs), nv.length)
                    : Allocation.createTyped(rs, new Type.Builder(rs, Element.U8(rs)).setX(w).setY(h).setYuvFormat(ImageFormat.NV21).create());
            in.copyFrom(nv);
            out.copyFrom(new byte[w * h * 4]);
            y.setInput(in);
            y.forEach(out);
            final byte[] rgb = read(out);
            if ((rgb[4] & 255) < 252 || (rgb[5] & 255) > 3 || (rgb[6] & 255) > 3 || (rgb[7] & 255) != 255) return "red of YUV (" + k + "): " + (rgb[4] & 255) + " " + (rgb[5] & 255) + " " + (rgb[6] & 255);
            if ((rgb[rgb.length - 4] & 255) < 252 || (rgb[0] & 255) != 255 || (rgb[1] & 255) < 90) return "YUV's corners (" + k + "): " + (rgb[rgb.length - 4] & 255) + " " + (rgb[1] & 255);
        }
        // Another size: a slope stays one, its ends are its ends.
        final byte[] slope = new byte[8 * 8];
        for (int i = 0; i < 64; i++) slope[i] = (byte) (i % 8 * 30);
        final Allocation s = Allocation.createTyped(rs, Type.createXY(rs, Element.U8(rs), 8, 8)), d = Allocation.createTyped(rs, Type.createXY(rs, Element.U8(rs), 16, 24));
        s.copyFrom(slope);
        final ScriptIntrinsicResize z = ScriptIntrinsicResize.create(rs);
        z.setInput(s);
        z.forEach_bicubic(d);
        final byte[] big = read(d);
        for (int j = 0; j < 24; j++)
            for (int i = 4; i < 12; i++) {
                final double at = ((i + 0.5) / 2 - 0.5) * 30;
                if (Math.abs(at - (big[j * 16 + i] & 255)) > 1) return "a slope made larger, at " + i + "," + j + ": " + (big[j * 16 + i] & 255) + " in place of " + at;
            }
        // A cube of colours that changes nothing but takes the red away.
        final byte[] cube = new byte[2 * 2 * 2 * 4];
        for (int i = 0; i < 8; i++) {
            cube[4 * i + 1] = (byte) ((i & 2) != 0 ? 255 : 0);
            cube[4 * i + 2] = (byte) ((i & 4) != 0 ? 255 : 0);
        }
        final Allocation lut = Allocation.createTyped(rs, Type.createXYZ(rs, Element.U8_4(rs), 2, 2, 2));
        lut.copyFrom(cube);
        final byte[] v = new byte[5 * 3 * 4];
        new java.util.Random(9).nextBytes(v);
        final Allocation in = of(rs, v, 5, 3), o = Allocation.createTyped(rs, in.getType());
        final ScriptIntrinsic3DLUT l = ScriptIntrinsic3DLUT.create(rs, Element.U8_4(rs));
        l.setLUT(lut);
        l.forEach(in, o);
        final byte[] got = read(o);
        for (int i = 0; i < v.length; i += 4)
            if (got[i] != 0 || Math.abs((got[i + 1] & 255) - (v[i + 1] & 255)) > 1 || Math.abs((got[i + 2] & 255) - (v[i + 2] & 255)) > 1 || got[i + 3] != v[i + 3]) return "a cube of colours: cell " + i / 4;
        // Two scripts as one group.
        final Bitmap p = picture(20, 16, 7);
        final byte[] was = bytes(p);
        final ScriptIntrinsicBlur blur = ScriptIntrinsicBlur.create(rs, Element.U8_4(rs));
        final ScriptIntrinsicColorMatrix swap = ScriptIntrinsicColorMatrix.create(rs);
        swap.setColorMatrix(new Matrix3f(new float[] { 0, 0, 1, 0, 1, 0, 1, 0, 0 }));
        final Allocation pa = Allocation.createFromBitmap(rs, p), pb = Allocation.createTyped(rs, pa.getType());
        blur.setRadius(2);
        blur.setInput(pa);
        final ScriptGroup g = new ScriptGroup.Builder(rs).addKernel(blur.getKernelID()).addKernel(swap.getKernelID())
                .addConnection(pa.getType(), blur.getKernelID(), swap.getKernelID()).create();
        g.setOutput(swap.getKernelID(), pb);
        g.execute();
        pb.copyTo(p);
        final byte[] want = blurred(was, 20, 16, 4, 2);
        for (int i = 0; i < want.length; i += 4) {
            final byte t = want[i];
            want[i] = want[i + 2];
            want[i + 2] = t;
        }
        String e = near("a blur, then a matrix, as one group", want, bytes(p), 2);
        if (!e.isEmpty()) return e;
        // The small ones: matrices, vectors, a structure's bytes.
        final Matrix4f m = new Matrix4f();
        m.loadTranslate(3, 4, 5);
        m.scale(2, 4, 8);
        final Matrix4f back = new Matrix4f(m.getArray());
        if (!back.inverse()) return "a matrix that can be is not turned round";
        back.multiply(m);
        for (int i = 0; i < 16; i++) if (Math.abs(back.getArray()[i] - (i % 5 == 0 ? 1 : 0)) > 1e-5) return "a matrix by its inverse: " + java.util.Arrays.toString(back.getArray());
        if (m.get(3, 1) != 4 || m.get(1, 1) != 4 || m.get(2, 2) != 8) return "a matrix: " + java.util.Arrays.toString(m.getArray());
        final Float4 four = new Float4(1, 2, 3, 4);
        if (four.x != 1 || four.w != 4) return "four floats: " + four.x + " " + four.w;
        final FieldPacker fp = new FieldPacker(32);
        fp.addU8((short) 200);
        fp.addF32(1.5f);
        fp.addF32(new Float3(1, 2, 3));
        fp.addI64(-2);
        final ByteBuffer b = ByteBuffer.wrap(fp.getData()).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        if (b.get(0) != (byte) 200 || b.getFloat(4) != 1.5f || b.getFloat(16) != 3 || b.getLong(24) != -2) return "a structure's bytes: " + java.util.Arrays.toString(fp.getData());
        return "";
    }
}
