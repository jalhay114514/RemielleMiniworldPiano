package com.mnw.piano;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 无障碍服务：用 dispatchGesture 点屏幕上的 21 个音符键。
 * 3.0：同一个时间点的多个音合成「多指手势」同时按下（和弦）；串行派发等待回调。
 */
public class PianoService extends AccessibilityService {

    public static final String PREFS = "mnw";
    // 默认网格（百分比）：低音行 y0，列起点 x0，列间距 dx，行间距 dy
    public static final float DEF_X0 = 19.3f, DEF_Y0 = 68.4f, DEF_DX = 10.3f, DEF_DY = 21.2f;

    public static final int ST_PLAYING = 1, ST_STOPPED = 2, ST_FINISHED = 3;

    /** 播放进度回调（在后台线程调用，UI 需自己 post 到主线程） */
    public interface PlayCb {
        void onProgress(int done, int total);
        void onState(int state);
    }

    // 同一时间点（误差 22ms 内）的音归为一个和弦
    private static final double CHORD_TOL_MS = 22.0;
    private static final int MAX_STROKES = 10;

    public static volatile PianoService inst;
    private volatile boolean running;
    private volatile int gen = 0;
    private Thread worker;
    private final Handler main = new Handler(Looper.getMainLooper());
    private CalibOverlay overlay;
    private ControlBar bar;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        inst = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) { }

    @Override
    public void onInterrupt() { stop(); }

    @Override
    public void onDestroy() {
        stop();
        hideCalibration();
        hideControlBar();
        inst = null;
        super.onDestroy();
    }

    public boolean isRunning() { return running; }

    public static boolean ready() { return inst != null; }

    // ---------------- 坐标 ----------------
    public static class Grid {
        public float x0 = DEF_X0, y0 = DEF_Y0, dx = DEF_DX, dy = DEF_DY;
    }

    public static Grid loadGrid(Context c) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Grid g = new Grid();
        g.x0 = sp.getFloat("x0", DEF_X0);
        g.y0 = sp.getFloat("y0", DEF_Y0);
        g.dx = sp.getFloat("dx", DEF_DX);
        g.dy = sp.getFloat("dy", DEF_DY);
        return g;
    }

    /** 屏幕物理像素尺寸（横竖屏自动跟着当前方向走） */
    @SuppressWarnings("deprecation")
    public int[] screenSize() {
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        DisplayMetrics dm = new DisplayMetrics();
        Display d = wm.getDefaultDisplay();
        d.getRealMetrics(dm);
        return new int[]{dm.widthPixels, dm.heightPixels};
    }

    /** k: 0-6 低音(最下) / 7-13 中音 / 14-20 高音(最上) */
    public float[] pointOf(int k, Grid g, int w, int h) {
        int row = k / 7;
        int col = k % 7;
        float x = (g.x0 + col * g.dx) / 100f * w;
        float y = (g.y0 - row * g.dy) / 100f * h;
        return new float[]{x, y};
    }

    public float[] pointOf(int k, Grid g) {
        int[] wh = screenSize();
        return pointOf(k, g, wh[0], wh[1]);
    }

    /** 把一条手势发出去并等它真正结束（成功返回 true；被取消/超时返回 false） */
    private boolean dispatchSync(final GestureDescription gd, int durMs) {
        final Object lock = new Object();
        final boolean[] done = {false};
        final boolean[] ok = {false};
        boolean sent = dispatchGesture(gd, new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription g) {
                synchronized (lock) { done[0] = true; ok[0] = true; lock.notifyAll(); }
            }
            @Override
            public void onCancelled(GestureDescription g) {
                synchronized (lock) { done[0] = true; ok[0] = false; lock.notifyAll(); }
            }
        }, null);
        if (!sent) return false;
        synchronized (lock) {
            long deadline = SystemClock.uptimeMillis() + Math.max(350, durMs + 700);
            while (!done[0]) {
                long wait = deadline - SystemClock.uptimeMillis();
                if (wait <= 0) break;
                try { lock.wait(wait); } catch (InterruptedException e) { break; }
            }
            return ok[0];
        }
    }

    /** 单点一下 */
    public synchronized boolean tapAt(final float x, final float y, int durMs) {
        Path p = new Path();
        p.moveTo(x, y);
        GestureDescription.StrokeDescription sd =
                new GestureDescription.StrokeDescription(p, 0, Math.max(45, durMs));
        return dispatchSync(new GestureDescription.Builder().addStroke(sd).build(), durMs);
    }

    public boolean tapKey(int k, Grid g, int durMs) {
        float[] pt = pointOf(k, g);
        return tapAt(pt[0], pt[1], durMs);
    }

    /** 多个键同时按下（一个 GestureDescription 里放多条笔画 = 多指同时触摸） */
    public synchronized boolean tapKeys(int[] ks, Grid g, int[] wh, int durMs) {
        GestureDescription.Builder b = new GestureDescription.Builder();
        int n = 0;
        int hold = Math.max(45, durMs);
        for (int k : ks) {
            float[] p = pointOf(k, g, wh[0], wh[1]);
            Path path = new Path();
            path.moveTo(p[0], p[1]);
            b.addStroke(new GestureDescription.StrokeDescription(path, 0, hold));
            if (++n >= MAX_STROKES) break;
        }
        if (n == 0) return false;
        return dispatchSync(b.build(), durMs);
    }

    private void toast(final String s) {
        main.post(new Runnable() {
            public void run() {
                try { Toast.makeText(PianoService.this, s, Toast.LENGTH_SHORT).show(); } catch (Exception ignored) { }
            }
        });
    }

    // ---------------- 悬浮标定 ----------------

    public boolean isCalibrating() { return overlay != null; }

    public void showCalibration() {
        if (overlay != null) return;
        overlay = new CalibOverlay(this);
        overlay.show();
    }

    public void hideCalibration() {
        CalibOverlay o = overlay;
        overlay = null;
        if (o != null) o.hide();
    }

    // ---------------- 悬浮控制条 ----------------

    public void showControlBar(Songs.Song song, int bpm, int gatePct, int leadSec, Grid g) {
        hideControlBar();
        bar = new ControlBar(this, song, bpm, gatePct, leadSec, g, new Runnable() {
            public void run() { hideControlBar(); }
        });
        bar.show();
    }

    public void hideControlBar() {
        ControlBar b = bar;
        bar = null;
        if (b != null) b.hide();
    }

    public boolean hasControlBar() { return bar != null; }

    // ---------------- 试音 ----------------
    public void testAll(final Grid g) {
        stop();
        final int my = ++gen;
        running = true;
        worker = new Thread(new Runnable() {
            public void run() {
                int okCnt = 0;
                for (int k = 0; k < 21 && my == gen; k++) {
                    if (tapKey(k, g, 90)) okCnt++;
                    SystemClock.sleep(650);
                }
                if (my != gen) return;
                boolean all = (okCnt == 21);
                running = false;
                toast(all ? "试音完成：21 键全部点击成功（若还有没响的，请用「悬浮窗标定」把圈对准琴键）"
                        : ("试音完成：21 键里只有 " + okCnt + " 键点击成功，其余被系统取消，请再试一次"));
            }
        });
        worker.start();
    }

    // ---------------- 演奏 ----------------
    public void play(final Songs.Song song, final int bpm, final int gatePct,
                     final int leadSec, final Grid g, final PlayCb cb) {
        stop();
        if (song == null || song.notes.isEmpty()) return;
        final int my = ++gen;
        running = true;
        worker = new Thread(new Runnable() {
            public void run() {
                List<Songs.Note> notes = new ArrayList<Songs.Note>(song.notes);
                Collections.sort(notes, new Comparator<Songs.Note>() {
                    public int compare(Songs.Note a, Songs.Note b) {
                        return Double.compare(a.t, b.t);
                    }
                });
                int total = notes.size();
                int beat = (int) Math.round(60000.0 / Math.max(30, bpm));
                int baseHold = Math.max(45, beat * gatePct / 100);
                final int[] wh = screenSize();
                if (leadSec > 0) {
                    long end = SystemClock.uptimeMillis() + leadSec * 1000L;
                    while (my == gen && SystemClock.uptimeMillis() < end) SystemClock.sleep(20);
                }
                if (my != gen) return;
                if (cb != null) cb.onState(ST_PLAYING);
                long t0 = SystemClock.uptimeMillis();
                int done = 0;
                int i = 0;
                while (i < total && my == gen) {
                    double tGroup = notes.get(i).t;
                    // 同一个时间点附近的音 = 和弦：合成一次多点手势同时按
                    List<Integer> keys = new ArrayList<Integer>();
                    int j = i;
                    while (j < total && (notes.get(j).t - tGroup) <= CHORD_TOL_MS) {
                        int k = notes.get(j).k;
                        if (!keys.contains(k)) keys.add(k);
                        j++;
                    }
                    long target = t0 + (long) tGroup;
                    while (my == gen) {
                        long now = SystemClock.uptimeMillis();
                        if (now >= target) break;
                        long d = target - now;
                        SystemClock.sleep(d > 6 ? Math.min(d - 2, 40) : 1);
                    }
                    if (my != gen) break;
                    int hold = baseHold;
                    if (j < total) {
                        double gap = notes.get(j).t - tGroup;
                        hold = (int) Math.min(hold, Math.max(45, gap * 0.9));
                    }
                    int[] ks = new int[keys.size()];
                    for (int q = 0; q < ks.length; q++) ks[q] = keys.get(q);
                    tapKeys(ks, g, wh, hold);
                    done += (j - i);
                    if (my != gen) break;
                    if (cb != null) cb.onProgress(done, total);
                    i = j;
                }
                if (my != gen) return;
                running = false;
                if (cb != null) cb.onState(ST_FINISHED);
                toast("演奏结束");
            }
        });
        worker.start();
    }

    public void stop() {
        gen++;
        boolean was = running;
        running = false;
        Thread t = worker;
        worker = null;
        if (t != null && t != Thread.currentThread()) {
            try { t.join(400); } catch (InterruptedException ignored) { }
        }
    }
}