package megler.test.layers;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;

/** Eight bubbles that move, each in a layer or not: how many frames a second there are of them (AndroidManifest.xml). */
public class Main extends Activity {
    private static final String[] HOW = { "plain", "layers", "holes", "large" };
    private static final int EACH = 3000;

    static final class Chat extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), hole = new Paint(Paint.ANTI_ALIAS_FLAG), fade = new Paint();
        private final RectF box = new RectF();
        private long began;
        private int step, frames;

        Chat(Context c) {
            super(c);
            fill.setTextSize(30);
            hole.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
            fade.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
            fade.setShader(new LinearGradient(0, 0, 80, 0, 0xFF000000, 0, Shader.TileMode.CLAMP));
        }

        @Override protected void onDraw(Canvas c) {
            final long now = SystemClock.uptimeMillis();
            final int w = getWidth(), h = getHeight(), high = h / 8;
            if (began == 0) began = now;
            if (now - began >= EACH) {
                Log.i("LayersTest", HOW[step] + " " + frames * 1000 / (now - began) + " frames a second");
                if (++step == HOW.length) {
                    Log.i("LayersTest", "done");
                    ((Activity) getContext()).finish();
                    return;
                }
                began = now;
                frames = 0;
            }
            frames++;
            c.drawColor(0xFF17212B);
            for (int i = 0; i < 8; i++) {
                final float at = (now / 4 + i * 90) % (w / 2), top = i * high;
                if (step == 3) c.saveLayer(0, 0, w, h, null);
                else if (step > 0) c.saveLayer(0, top, w, top + high, null);
                fill.setColor(0xFF2B5278 + i * 0x050810);
                box.set(at, top + 8, at + w / 2, top + high - 8);
                c.drawRoundRect(box, 24, 24, fill);
                fill.setColor(0xFFFFFFFF);
                c.drawText("Message " + i, at + 30, top + high / 2, fill);
                c.drawCircle(at + w / 2 - 50, top + high / 2, 24, fill);
                if (step >= 2) {
                    c.drawRoundRect(at + 200, top + 40, at + 260, top + 80, 12, 12, hole);
                    c.drawRect(0, top, 80, top + high, fade);
                }
                if (step > 0) c.restore();
            }
            postInvalidateOnAnimation();
        }
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(new Chat(this));
    }
}
