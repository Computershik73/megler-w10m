package megler.test.data;

import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Region;
import android.graphics.RegionIterator;
import android.os.Parcel;
import java.util.Random;

/** Areas of pixels (Region). */
final class Shapes {
    static String all() {
        StringBuilder bad = new StringBuilder();
        regions(bad);
        return bad.toString();
    }

    private static void same(StringBuilder bad, String what, Object want, Object is) {
        if (want == null ? is != null : !want.equals(is)) bad.append(what).append(": ").append(is).append(", not ").append(want).append("; ");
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
