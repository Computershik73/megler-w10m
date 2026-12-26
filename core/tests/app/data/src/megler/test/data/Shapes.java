package megler.test.data;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ComposePathEffect;
import android.graphics.CornerPathEffect;
import android.graphics.DashPathEffect;
import android.graphics.DiscretePathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathDashPathEffect;
import android.graphics.PathEffect;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Region;
import android.graphics.RegionIterator;
import android.graphics.SumPathEffect;
import android.os.Parcel;
import java.util.Random;

/** What a path effect makes of what is drawn, what a stroke covers (Paint.getFillPath), text along a path, and areas of pixels (Region). */
final class Shapes {
    static String all() {
        StringBuilder bad = new StringBuilder();
        effects(bad);
        strokes(bad);
        texts(bad);
        regions(bad);
        return bad.toString();
    }

    private static void same(StringBuilder bad, String what, Object want, Object is) {
        if (want == null ? is != null : !want.equals(is)) bad.append(what).append(": ").append(is).append(", not ").append(want).append("; ");
    }

    /* Which of the pixels, x y after x y, have something drawn on them: "1101". */
    private static String drawn(Bitmap b, int... at) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < at.length; i += 2) s.append(b.getPixel(at[i], at[i + 1]) >>> 24 > 127 ? '1' : '0');
        return s.toString();
    }

    private static Bitmap line(PathEffect e, Paint.Cap cap, float width) {
        Bitmap b = Bitmap.createBitmap(100, 20, Bitmap.Config.ARGB_8888);
        Paint p = new Paint();
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(width);
        p.setStrokeCap(cap);
        p.setPathEffect(e);
        new Canvas(b).drawLine(0, 10, 100, 10, p);
        return b;
    }

    private static void effects(StringBuilder bad) {
        int[] along = { 5, 10, 12, 10, 20, 10, 27, 10, 95, 10 };
        same(bad, "a whole line", "11111", drawn(line(null, Paint.Cap.BUTT, 4), along));
        same(bad, "a dashed line", "10101", drawn(line(new DashPathEffect(new float[] { 10, 5 }, 0), Paint.Cap.BUTT, 4), along));
        same(bad, "a dashed line, its phase 10", "01101", drawn(line(new DashPathEffect(new float[] { 10, 5 }, 10), Paint.Cap.BUTT, 4), 2, 10, 7, 10, 22, 10, 17, 10, 98, 10));
        same(bad, "a dotted line", "010101", drawn(line(new DashPathEffect(new float[] { 0, 10 }, 0), Paint.Cap.ROUND, 6), 5, 10, 10, 10, 15, 10, 20, 10, 25, 10, 30, 10));
        PathDashPathEffect.Style[] styles = { PathDashPathEffect.Style.TRANSLATE, PathDashPathEffect.Style.ROTATE, PathDashPathEffect.Style.MORPH };
        Path stamp = new Path();
        stamp.addRect(0, -3, 6, 3, Path.Direction.CW);
        for (PathDashPathEffect.Style s : styles)
            same(bad, "stamps along a line, " + s, "1010", drawn(line(new PathDashPathEffect(stamp, 20, 0, s), Paint.Cap.BUTT, 1), 3, 10, 10, 10, 23, 10, 32, 10));
        same(bad, "two effects at once", "1111", drawn(line(new SumPathEffect(new DashPathEffect(new float[] { 10, 10 }, 0), new DashPathEffect(new float[] { 10, 10 }, 10)), Paint.Cap.BUTT, 4),
            5, 10, 15, 10, 25, 10, 35, 10));

        Bitmap b = Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888);
        Paint p = new Paint();
        p.setPathEffect(new CornerPathEffect(12));
        new Canvas(b).drawRect(10, 10, 50, 50, p);
        same(bad, "a rectangle with round corners", "00001111", drawn(b, 11, 11, 48, 11, 11, 48, 48, 48, 30, 11, 11, 30, 48, 30, 30, 30));
        b.eraseColor(0);
        p.setPathEffect(new DashPathEffect(new float[] { 5, 5 }, 0));
        new Canvas(b).drawRect(10, 10, 50, 50, p);
        same(bad, "a filled rectangle, for which dashes are nothing", "111", drawn(b, 12, 12, 17, 12, 30, 30));
        b.eraseColor(0);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(4);
        new Canvas(b).drawRect(10, 10, 50, 50, p);
        same(bad, "a dashed rectangle", "101001", drawn(b, 12, 10, 17, 10, 22, 10, 30, 30, 27, 10, 50, 12));
        b.eraseColor(0);
        p.setPathEffect(new ComposePathEffect(new DashPathEffect(new float[] { 5, 5 }, 0), new CornerPathEffect(12)));
        new Canvas(b).drawRect(10, 10, 50, 50, p);
        int on = 0, off = 0;
        for (int x = 24; x < 38; x++) if (b.getPixel(x, 10) >>> 24 > 127) on++; else off++;
        same(bad, "round corners dashed", "true true 0", (on > 2) + " " + (off > 2) + " " + drawn(b, 10, 10));

        Path wavy = new Path(), of = new Path();
        of.moveTo(0, 50);
        of.lineTo(200, 50);
        p.setPathEffect(new DiscretePathEffect(10, 8));
        p.setStrokeWidth(2);
        same(bad, "getFillPath with an effect", true, p.getFillPath(of, wavy));
        RectF r = new RectF();
        wavy.computeBounds(r, true);
        if (!(r.height() > 4 && r.height() < 22 && r.width() > 190)) bad.append("a line made uneven: ").append(r).append("; ");
    }

    private static Region stroke(Path of, float width, Paint.Cap cap, Paint.Join join, RectF bounds) {
        Paint p = new Paint();
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(width);
        p.setStrokeCap(cap);
        p.setStrokeJoin(join);
        Path out = new Path();
        p.getFillPath(of, out);
        out.computeBounds(bounds, true);
        Region r = new Region();
        r.setPath(out, new Region(-100, -100, 300, 300));
        return r;
    }

    private static String near(RectF r) { return Math.round(r.left) + " " + Math.round(r.top) + " " + Math.round(r.right) + " " + Math.round(r.bottom); }

    private static void strokes(StringBuilder bad) {
        Path line = new Path(), corner = new Path(), ring = new Path(), arc = new Path();
        line.moveTo(10, 10);
        line.lineTo(50, 10);
        RectF b = new RectF();
        same(bad, "a line's stroke", 400, area(stroke(line, 10, Paint.Cap.BUTT, Paint.Join.MITER, b)));
        same(bad, "where it is", "10 5 50 15", near(b));
        same(bad, "with square ends", 500, area(stroke(line, 10, Paint.Cap.SQUARE, Paint.Join.MITER, b)));
        same(bad, "where it is then", "5 5 55 15", near(b));
        int round = area(stroke(line, 10, Paint.Cap.ROUND, Paint.Join.MITER, b));
        if (round < 470 || round > 488) bad.append("a stroke with round ends has ").append(round).append(" pixels, not some 479; ");
        corner.moveTo(10, 60);
        corner.lineTo(10, 10);
        corner.lineTo(60, 10);
        same(bad, "a corner's stroke, mitred", true, stroke(corner, 10, Paint.Cap.BUTT, Paint.Join.MITER, b).contains(5, 5));
        same(bad, "all of it", 1000, area(stroke(corner, 10, Paint.Cap.BUTT, Paint.Join.MITER, b)));
        same(bad, "a corner's stroke, cut off", false, stroke(corner, 10, Paint.Cap.BUTT, Paint.Join.BEVEL, b).contains(6, 6));
        Region rounded = stroke(corner, 10, Paint.Cap.BUTT, Paint.Join.ROUND, b);
        same(bad, "a corner's stroke, round", "false true", rounded.contains(5, 5) + " " + rounded.contains(7, 7));
        ring.addCircle(50, 50, 30, Path.Direction.CW);
        Region r = stroke(ring, 10, Paint.Cap.BUTT, Paint.Join.MITER, b);
        same(bad, "a circle's stroke", "true true false false", r.contains(50, 20) + " " + r.contains(71, 71) + " " + r.contains(50, 50) + " " + r.contains(50, 27));
        int all = area(r);
        if (Math.abs(all - 2 * Math.PI * 30 * 10) > 25) bad.append("a circle's stroke has ").append(all).append(" pixels; ");
        arc.moveTo(0, 0);
        arc.cubicTo(0, 60, 100, 60, 100, 0);
        r = stroke(arc, 6, Paint.Cap.BUTT, Paint.Join.MITER, b);
        same(bad, "a curve's stroke", "true true false", r.contains(50, 45) + " " + r.contains(1, 5) + " " + r.contains(50, 20));
    }

    private static Bitmap along(String s, Path path, float h, float v, Paint p) {
        Bitmap b = Bitmap.createBitmap(140, 140, Bitmap.Config.ARGB_8888);
        new Canvas(b).drawTextOnPath(s, path, h, v, p);
        return b;
    }
    /* (A glyph of the tests' drawing host is a box half the text's size wide and 0.7 of it high, on the baseline, and goes 0.6 of it on.) */
    private static void texts(StringBuilder bad) {
        Paint p = new Paint();
        p.setTextSize(20);
        Path down = new Path();
        down.moveTo(50, 10);
        down.lineTo(50, 110);
        int[] at = { 57, 15, 57, 21, 57, 27, 45, 15, 57, 40 };
        same(bad, "text down a line", "10100", drawn(along("AB", down, 0, 0, p), at));
        same(bad, "of joined letters", "10100", drawn(along("\u0627\u0628", down, 0, 0, p), at));
        same(bad, "below the line", "00010", drawn(along("AB", down, 0, 10, p), at));
        same(bad, "further along it", "01010", drawn(along("AB", down, 5, 0, p), 57, 12, 57, 17, 57, 26, 57, 30, 57, 40));
        same(bad, "chars of a longer text", "10000", drawn(chars("xAy", 1, 1, down, p), at));
        p.setTextAlign(Paint.Align.CENTER);
        same(bad, "in the middle of the line", "0110", drawn(along("AB", down, 0, 0, p), 57, 45, 57, 50, 57, 65, 57, 74));
        Path over = new Path();
        over.addArc(20, 20, 120, 120, 180, 180);
        same(bad, "over an arc", "1001", drawn(along("A", over, 0, 0, p), 69, 12, 69, 24, 60, 12, 72, 17));
        p.setTextAlign(Paint.Align.RIGHT);
        same(bad, "at the line's end", "0110", drawn(along("AB", down, 0, 0, p), 57, 80, 57, 90, 57, 102, 57, 109));
        p.setTextAlign(Paint.Align.LEFT);
        same(bad, "with a path of nothing", "10", drawn(along("A", new Path(), 0, 30, p), 5, 25, 5, 35));
        p.setStyle(Paint.Style.STROKE);
        p.setPathEffect(new DashPathEffect(new float[] { 1, 1000 }, 0));
        same(bad, "outlined, with a path effect", "00", drawn(along("AB", down, 0, 0, p), 57, 15, 57, 27));
    }
    private static Bitmap chars(String s, int index, int count, Path path, Paint p) {
        Bitmap b = Bitmap.createBitmap(140, 140, Bitmap.Config.ARGB_8888);
        new Canvas(b).drawTextOnPath(s.toCharArray(), index, count, path, 0, 0, p);
        return b;
    }

    private static int area(Region region) {
        int all = 0;
        Rect r = new Rect();
        for (RegionIterator i = new RegionIterator(region); i.next(r); ) all += r.width() * r.height();
        return all;
    }

    private static void regions(StringBuilder bad) {
        Region r = new Region();
        same(bad, "an empty region", "true false false", r.isEmpty() + " " + r.isRect() + " " + r.isComplex());
        same(bad, "a rectangle", "true false true false", r.set(0, 0, 100, 100) + " " + r.isEmpty() + " " + r.isRect() + " " + r.isComplex());
        same(bad, "less its middle", true, r.op(new Rect(40, 40, 60, 60), Region.Op.DIFFERENCE));
        same(bad, "what it is then", "true false true 9600 true", r.isComplex() + " " + r.contains(50, 50) + " " + r.contains(39, 50) + " " + area(r) + " " + r.getBounds().equals(new Rect(0, 0, 100, 100)));
        same(bad, "its rectangles", "SkRegion((0,0,100,40)(0,40,40,60)(60,40,100,60)(0,60,100,100))", r.toString());
        same(bad, "two quick answers", "false false true", r.quickContains(0, 0, 5, 5) + " " + r.quickReject(45, 45, 50, 50) + " " + r.quickReject(100, 0, 120, 50));
        Parcel p = Parcel.obtain();
        r.writeToParcel(p, 0);
        p.setDataPosition(0);
        same(bad, "through a parcel", r, Region.CREATOR.createFromParcel(p));
        p.recycle();
        Region moved = new Region();
        r.translate(7, -3, moved);
        same(bad, "moved", "(7,-3,107,97) false true", "(" + moved.getBounds().flattenToString().replace(' ', ',') + ") " + moved.contains(57, 47) + " " + r.contains(39, 50));
        same(bad, "nothing in common", false, new Region(0, 0, 10, 10).op(new Rect(10, 0, 20, 10), Region.Op.INTERSECT));

        Path circle = new Path();
        circle.addCircle(50, 50, 40, Path.Direction.CW);
        same(bad, "a circle", true, r.setPath(circle, new Region(0, 0, 100, 100)));
        same(bad, "where it is", "true false false (10,10,90,90)", r.contains(50, 50) + " " + r.contains(15, 15) + " " + r.contains(50, 91) + " (" + r.getBounds().flattenToString().replace(' ', ',') + ")");
        if (Math.abs(area(r) - Math.PI * 1600) > 30) bad.append("a circle has ").append(area(r)).append(" pixels; ");
        circle.toggleInverseFillType();
        r.setPath(circle, new Region(0, 0, 100, 100));
        same(bad, "all but a circle", "false true true", r.contains(50, 50) + " " + r.contains(15, 15) + " " + r.contains(50, 91));

        /* Any rectangles in any way, against a board of 24 by 24 fields; and the outline of what came out, filled, is the same again. */
        Random random = new Random(5);
        Region.Op[] ops = { Region.Op.UNION, Region.Op.DIFFERENCE, Region.Op.XOR, Region.Op.INTERSECT, Region.Op.REVERSE_DIFFERENCE, Region.Op.UNION, Region.Op.XOR, Region.Op.UNION };
        Region any = new Region(), again = new Region(), board = new Region(0, 0, 24, 24);
        boolean[][] fields = new boolean[24][24];
        for (int turn = 0; turn < 400; turn++) {
            int x = random.nextInt(24), y = random.nextInt(24), w = random.nextInt(25 - x), h = random.nextInt(25 - y);
            Region.Op op = ops[random.nextInt(turn % 7 == 0 ? ops.length : 3)];
            Rect with = new Rect(x, y, x + w, y + h);
            boolean left = any.op(with, op), some = false, right = true;
            for (int fy = 0; fy < 24; fy++) for (int fx = 0; fx < 24; fx++) {
                boolean a = fields[fy][fx], b = with.contains(fx, fy);
                boolean now = op == Region.Op.UNION ? a || b : op == Region.Op.DIFFERENCE ? a && !b : op == Region.Op.XOR ? a != b : op == Region.Op.INTERSECT ? a && b : b && !a;
                fields[fy][fx] = now;
                some |= now;
                right &= any.contains(fx, fy) == now;
            }
            again.setPath(any.getBoundaryPath(), board);
            if (right && left == some && again.equals(any)) continue;
            bad.append("turn ").append(turn).append(", ").append(op).append(' ').append(with).append(": ").append(any).append(right ? "" : " is wrong").append(", its outline's ").append(again).append("; ");
            break;
        }
    }
}
