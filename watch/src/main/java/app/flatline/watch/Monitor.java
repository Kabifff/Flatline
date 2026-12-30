package app.flatline.watch;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import java.util.Locale;

/** A read-only display. The authorized desktop ADB shell relays a few numeric fields. */
public final class Monitor extends Activity {
    private Dial dial;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            int level = intent.getIntExtra("level", -1);
            int tenths = intent.getIntExtra("temp", -1000);
            int loop = intent.getIntExtra("loop", 0);
            if (level < 0 || level > 100 || tenths < -300 || tenths > 1000 || loop < 1) return;
            dial.level = level;
            dial.temperature = tenths / 10f;
            dial.loop = loop;
            dial.index = intent.getIntExtra("index", -1);
            dial.invalidate();
            dial.removeCallbacks(dial.expire);
            dial.postDelayed(dial.expire, 16000);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        dial = new Dial(this);
        setContentView(dial);
    }

    @Override protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter("app.flatline.watch.READING");
        // Only privileged senders such as the paired ADB shell may write to the dial.
        if (Build.VERSION.SDK_INT >= 33)
            registerReceiver(receiver, filter, "android.permission.DUMP", null, Context.RECEIVER_EXPORTED);
        else registerReceiver(receiver, filter, "android.permission.DUMP", null);
    }

    @Override protected void onStop() {
        unregisterReceiver(receiver);
        dial.removeCallbacks(dial.expire);
        dial.expire.run();
        super.onStop();
    }

    private static final class Dial extends View {
        int level = -1, loop, index;
        float temperature;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Runnable expire = () -> { level = -1; invalidate(); };
        Dial(Context c) {
            super(c);
            paint.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            paint.setTextAlign(Paint.Align.CENTER);
        }
        void label(Canvas c, String text, float y, float size, int color) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            paint.setTextSize(size);
            c.drawText(text, 0, y, paint);
        }
        @Override protected void onDraw(Canvas c) {
            c.drawColor(0xff080c1d);
            float scale = Math.min(getWidth(), getHeight()) / 200f;
            c.translate(getWidth()/2f, getHeight()/2f);
            c.scale(scale, scale);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(5);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(0xff2c3151);
            c.drawArc(-87,-87,87,87,135,270,false,paint);
            if (level >= 0) {
                paint.setColor(0xff56f4e8);
                c.drawArc(-87,-87,87,87,135,2.7f*level,false,paint);
            }
            label(c,"F L  /  LAB",-44,10,0xff56f4e8);
            if (level < 0) {
                label(c,"NO SIGNAL",0,16,0xfffafaff);
                label(c,"Start desktop relay",24,10,0xffb8bce2);
                return;
            }
            label(c,String.format(Locale.ROOT,"%.1f°C",temperature),-8,28,
                    temperature >= 40 ? 0xffff6088 : 0xffffffff);
            label(c,level+"%  /  LOOP "+loop,16,12,0xffb8bce2);
            label(c,index < 0 ? "MEASURING" : "INDEX "+index,43,12,0xffffb272);
        }
    }
}
