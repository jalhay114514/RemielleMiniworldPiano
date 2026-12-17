package com.mnw.piano;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 悬浮标定层：在游戏画面之上画出 21 个半透明圆圈（三排 × 七列）。
 *  - 拖空白处 = 整体平移
 *  - 拖「低1」圆 = 以右下为锚改起点
 *  - 拖「高7」圆 = 以低1为锚改行列间距
 *  - 轻点任意一个圆 = 在游戏里按一下那个键（试音）
 */
public class CalibOverlay {

    private final Context ctx;
    private final WindowManager wm;
    private final FrameLayout root;
    private final GridView gv;
    private final TextView tvVals;
    private WindowManager.LayoutParams lp;
    private boolean shown;

    private static final String[] ROW_TXT = {"低", "中", "高"};
    private static final int[] ROW_COLOR = {0xFF46C08A, 0xFFE3A94C, 0xFF57A2F0};

    public CalibOverlay(Context c) {
        this.ctx = c;
        this.wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
        this.root = new FrameLayout(c);
        this.gv = new GridView(c);

        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setClickable(true);
        bar.setPadding(dp(8), dp(6), dp(8), dp(6));
        bar.setBackgroundColor(0xCC15171C);

        LinearLayout btns = new LinearLayout(c);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setClickable(true);
        btns.addView(makeBtn("保存并退出", new View.OnClickListener() {
            public void onClick(View v) { saveAndClose(); }
        }));
        btns.addView(makeBtn("试音 21 键", new View.OnClickListener() {
            public void onClick(View v) { gv.runAllTest(); }
        }));
        btns.addView(makeBtn("恢复默认", new View.OnClickListener() {
            public void onClick(View v) {
                gv.resetDefault();
            }
        }));
        bar.addView(btns);

        tvVals = new TextView(c);
        tvVals.setTextSize(11);
        tvVals.setTextColor(0xFFD8A24A);
        tvVals.setPadding(dp(2), dp(4), 0, 0);
        bar.addView(tvVals);

        root.addView(gv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.TOP;
        root.addView(bar, blp);

        gv.onVals = new Runnable() {
            public void run() { refreshVals(); }
        };
    }

    private int dp(float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private TextView makeBtn(String text, View.OnClickListener l) {
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextSize(13);
        t.setTextColor(Color.WHITE);
        t.setBackgroundColor(0xFF2A3040);
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        t.setLayoutParams(lp);
        t.setClickable(true);
        t.setOnClickListener(l);
        return t;
    }

    private void refreshVals() {
        tvVals.setText(String.format(
                "x0=%.1f  y0=%.1f  dx=%.1f  dy=%.1f   （拖「低1」定起点，拖「高7」定间距）",
                gv.x0, gv.y0, gv.dx, gv.dy));
    }

    public void show() {
        if (shown) return;
        PianoService.Grid g = PianoService.loadGrid(ctx);
        gv.x0 = g.x0; gv.y0 = g.y0; gv.dx = g.dx; gv.dy = g.dy;
        refreshVals();

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        try {
            wm.addView(root, lp);
            shown = true;
        } catch (Exception e) {
            toast("悬浮窗添加失败：" + e.getMessage());
        }
    }

    public void hide() {
        gv.stopTestThread();
        if (shown) {
            try { wm.removeView(root); } catch (Exception ignored) { }
            shown = false;
        }
    }

    private void saveAndClose() {
        gv.savePrefs();
        toast("标定已保存");
        PianoService s = PianoService.inst;
        if (s != null) s.hideCalibration();
    }

    private void toast(String s) {
        try { Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show(); } catch (Exception ignored) { }
    }

    // ================= 圆圈网格视图 =================
    private class GridView extends View {

        float x0 = PianoService.DEF_X0, y0 = PianoService.DEF_Y0;
        float dx = PianoService.DEF_DX, dy = PianoService.DEF_DY;
        Runnable onVals;

        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringHot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint hint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float d;

        private static final int NONE = 0, MOVE = 1, ANCHOR = 2, SCALE = 3;
        private int mode = NONE;
        private float downX, downY, sx0, sy0, sdx, sdy;
        private boolean moved;
        private int tapK = -1;
        private boolean interactive = true;
        private boolean busy = false;
        private int testing = -1;
        private Thread testThread;

        GridView(Context c) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            ring.setStyle(Paint.Style.STROKE);
            ringHot.setStyle(Paint.Style.STROKE);
            ringHot.setColor(0xFFFFF2A8);
            ringHot.setStrokeWidth(2.2f * d);
            fill.setStyle(Paint.Style.FILL);
            txt.setColor(Color.WHITE);
            txt.setTypeface(Typeface.DEFAULT_BOLD);
            txt.setTextAlign(Paint.Align.LEFT);
            hint.setColor(0xFFE6E9F0);
            hint.setTextSize(11f * d);
            hint.setTextAlign(Paint.Align.LEFT);
            setBackgroundColor(0x00000000);
        }

        void savePrefs() {
            SharedPreferences sp = ctx.getSharedPreferences(PianoService.PREFS, Context.MODE_PRIVATE);
            sp.edit().putFloat("x0", x0).putFloat("y0", y0)
                    .putFloat("dx", dx).putFloat("dy", dy).apply();
        }

        void resetDefault() {
            x0 = PianoService.DEF_X0; y0 = PianoService.DEF_Y0;
            dx = PianoService.DEF_DX; dy = PianoService.DEF_DY;
            savePrefs();
            if (onVals != null) onVals.run();
            invalidate();
        }

        float[] pt(int k, int W, int H) {
            int row = k / 7, col = k % 7;
            return new float[]{(x0 + col * dx) / 100f * W, (y0 - row * dy) / 100f * H};
        }

        private float dist(float ax, float ay, float bx, float by) {
            float ddx = ax - bx, ddy = ay - by;
            return (float) Math.sqrt(ddx * ddx + ddy * ddy);
        }

        private int nearest(int x, int y, int W, int H, float maxDist) {
            int best = -1; float bd = maxDist;
            for (int k = 0; k < 21; k++) {
                float[] p = pt(k, W, H);
                float dd = dist(x, y, p[0], p[1]);
                if (dd < bd) { bd = dd; best = k; }
            }
            return best;
        }

        private void clamp() {
            if (x0 < -10f) x0 = -10f;
            if (x0 > 110f) x0 = 110f;
            if (y0 < 10f) y0 = 10f;
            if (y0 > 105f) y0 = 105f;
            if (dx < 3f) dx = 3f;
            if (dx > 30f) dx = 30f;
            if (dy < 5f) dy = 5f;
            if (dy > 48f) dy = 48f;
            // 最后一列 / 最上一排尽量别出屏幕
            if (x0 + 6f * dx > 99f && x0 < 95f) dx = Math.max(3f, (99f - x0) / 6f);
            if (y0 - 2f * dy < 1.5f) dy = Math.max(5f, (y0 - 1.5f) / 2f);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (!interactive) return false;
            int W = getWidth(), H = getHeight();
            if (W <= 0 || H <= 0) return true;
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = x; downY = y;
                    sx0 = x0; sy0 = y0; sdx = dx; sdy = dy;
                    moved = false;
                    float[] p0 = pt(0, W, H), p20 = pt(20, W, H);
                    if (dist(x, y, p0[0], p0[1]) <= 46f * d) mode = ANCHOR;
                    else if (dist(x, y, p20[0], p20[1]) <= 46f * d) mode = SCALE;
                    else mode = MOVE;
                    tapK = nearest((int) x, (int) y, W, H, 32f * d);
                    return true;

                case MotionEvent.ACTION_MOVE:
                    if (dist(x, y, downX, downY) > 8f * d) moved = true;
                    if (!moved) return true;
                    float pdx = (x - downX) / W * 100f;
                    float pdy = (y - downY) / H * 100f;
                    if (mode == MOVE) {
                        x0 = sx0 + pdx;
                        y0 = sy0 + pdy;
                    } else if (mode == ANCHOR) {
                        float trX = sx0 + 6f * sdx, trY = sy0 - 2f * sdy;
                        x0 = sx0 + pdx;
                        y0 = sy0 + pdy;
                        dx = (trX - x0) / 6f;
                        dy = (y0 - trY) / 2f;
                    } else if (mode == SCALE) {
                        dx = sdx + pdx / 6f;
                        dy = sdy - pdy / 2f;
                    }
                    clamp();
                    tapK = -1;
                    if (onVals != null) onVals.run();
                    invalidate();
                    return true;

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (moved) {
                        savePrefs();
                    } else if (e.getActionMasked() == MotionEvent.ACTION_UP && tapK >= 0) {
                        runSingleTest(tapK);
                    }
                    mode = NONE;
                    return true;
            }
            return super.onTouchEvent(e);
        }

        @Override
        protected void onDraw(Canvas c) {
            int W = getWidth(), H = getHeight();
            float r = 19f * d;
            for (int k = 0; k < 21; k++) {
                float[] p = pt(k, W, H);
                boolean hot = (k == testing);
                boolean handle = (k == 0 || k == 20);
                int col = ROW_COLOR[k / 7];
                ring.setColor(col);
                ring.setStrokeWidth((handle ? 3.4f : 2.2f) * d);
                fill.setColor(col);
                fill.setAlpha(hot ? 200 : 70);
                float rr = r * (hot ? 1.35f : (handle ? 1.15f : 1.0f));
                c.drawCircle(p[0], p[1], rr, fill);
                c.drawCircle(p[0], p[1], rr, ring);
                if (hot) c.drawCircle(p[0], p[1], rr + 5f * d, ringHot);
                String label = ROW_TXT[k / 7] + (k % 7 + 1);
                txt.setTextSize(10f * d);
                float tw = txt.measureText(label);
                Paint.FontMetrics fm = txt.getFontMetrics();
                c.drawText(label, p[0] - tw / 2f, p[1] - (fm.ascent + fm.descent) / 2f, txt);
            }
            String s1 = "拖空白处 = 整体平移 · 拖「低1」= 改起点 · 拖「高7」= 改行列间距";
            String s2 = "轻点任意一个圈 = 在游戏里按一下那个键（试音） · 顶部「保存并退出」";
            c.drawText(s1, (W - hint.measureText(s1)) / 2f, H - 62f * d, hint);
            c.drawText(s2, (W - hint.measureText(s2)) / 2f, H - 44f * d, hint);
        }

        void setTouchable(boolean t) {
            if (lp == null) return;
            if (t) {
                lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                lp.alpha = 1.0f;
            } else {
                lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                // Android 12+ 规定：透明度 > 0.8 的悬浮窗会把穿透的触摸拦下来，所以测试时压到 0.7
                lp.alpha = 0.7f;
            }
            if (shown) {
                try { wm.updateViewLayout(root, lp); } catch (Exception ignored) { }
            }
        }

        /** 轻点一个圈：让游戏收到这一下点击 */
        void runSingleTest(final int k) {
            if (busy) return;
            busy = true;
            interactive = false;
            setTouchable(false);
            final int W = getWidth(), H = getHeight();
            new Thread(new Runnable() {
                public void run() {
                    SystemClock.sleep(100);
                    final PianoService s = PianoService.inst;
                    if (s != null) {
                        float[] p = pt(k, W, H);
                        s.tapAt(p[0], p[1], 90);
                    }
                    SystemClock.sleep(150);
                    post(new Runnable() {
                        public void run() {
                            setTouchable(true);
                            interactive = true;
                            busy = false;
                        }
                    });
                }
            }).start();
        }

        /** 试音：依次点 21 个键，圈上高亮当前正在点的键 */
        void runAllTest() {
            if (busy) return;
            busy = true;
            interactive = false;
            setTouchable(false);
            final int W = getWidth(), H = getHeight();
            testThread = new Thread(new Runnable() {
                public void run() {
                    SystemClock.sleep(120);
                    PianoService s = PianoService.inst;
                    int okCnt = 0;
                    for (int k = 0; k < 21; k++) {
                        if (Thread.currentThread().isInterrupted()) break;
                        final int kk = k;
                        post(new Runnable() { public void run() { testing = kk; invalidate(); } });
                        if (s != null) {
                            float[] p = pt(k, W, H);
                            if (s.tapAt(p[0], p[1], 100)) okCnt++;
                        }
                        SystemClock.sleep(620);
                    }
                    final int ok = okCnt;
                    post(new Runnable() {
                        public void run() {
                            testing = -1;
                            invalidate();
                            setTouchable(true);
                            interactive = true;
                            busy = false;
                            toast("试音结束：21 个键点了 " + ok + " 个成功。没响的键，把对应的圈拖过去对准它");
                        }
                    });
                }
            });
            testThread.start();
        }

        void stopTestThread() {
            Thread t = testThread;
            testThread = null;
            if (t != null) {
                t.interrupt();
                try { t.join(200); } catch (InterruptedException ignored) { }
            }
            busy = false;
            interactive = true;
            testing = -1;
        }
    }
}