package com.mnw.piano;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 悬浮控制条（3.0）：点主界面「开始演奏」后主窗口退到后台，屏幕上保留这条小悬浮条。
 * 在游戏里直接点 ▶ 播放 / ■ 停止 / ✕ 返回，条子可拖动。
 */
public class ControlBar implements PianoService.PlayCb {

    private final Context ctx;
    private final WindowManager wm;
    private final LinearLayout root;
    private final TextView tvSong, tvStatus;
    private final Songs.Song song;
    private final int bpm, gate, lead;
    private final PianoService.Grid grid;
    private final Runnable onClose;
    private final Handler main = new Handler(Looper.getMainLooper());
    private WindowManager.LayoutParams lp;
    private boolean shown, playing;
    private float density;

    public ControlBar(Context ctx, Songs.Song song, int bpm, int gate, int lead,
                      PianoService.Grid grid, Runnable onClose) {
        this.ctx = ctx;
        this.song = song;
        this.bpm = bpm;
        this.gate = gate;
        this.lead = lead;
        this.grid = grid;
        this.onClose = onClose;
        this.density = ctx.getResources().getDisplayMetrics().density;
        this.wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);

        root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(10);
        root.setPadding(pad, dp(8), pad, dp(8));
        root.setBackground(roundBg(0xD9FFFFFF, 0x33FFFFFF, 16, 0));

        tvSong = new TextView(ctx);
        tvSong.setTextColor(Color.BLACK);
        tvSong.setTextSize(14);
        tvSong.setSingleLine(true);
        tvSong.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tvSong.setMaxWidth(dp(230));
        String name = (song.name == null || song.name.isEmpty()) ? "曲谱" : song.name;
        tvSong.setText("♪ " + name + " · " + song.notes.size() + " 音");
        root.addView(tvSong);

        tvStatus = new TextView(ctx);
        tvStatus.setTextColor(Color.BLACK);
        tvStatus.setTextSize(12);
        tvStatus.setSingleLine(true);
        tvStatus.setText("拖动可移动 · 对准钢琴后点 ▶");
        root.addView(tvStatus);

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(4), 0, 0);
        root.addView(row);

        row.addView(mkBtn("▶ 播放", new View.OnClickListener() {
            public void onClick(View v) { startPlay(); }
        }));
        row.addView(mkBtn("■ 停止", new View.OnClickListener() {
            public void onClick(View v) { stopPlay(); }
        }));
        row.addView(mkBtn("✕ 返回", new View.OnClickListener() {
            public void onClick(View v) { close(); }
        }));

        // 拖动
        root.setOnTouchListener(new View.OnTouchListener() {
            private float downX, downY;
            private int startX, startY;
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX(); downY = e.getRawY();
                        startX = lp.x; startY = lp.y;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        lp.x = startX + (int) (e.getRawX() - downX);
                        lp.y = startY + (int) (e.getRawY() - downY);
                        if (lp.y < 0) lp.y = 0;
                        try { wm.updateViewLayout(root, lp); } catch (Exception ignored) { }
                        return true;
                }
                return false;
            }
        });
    }

    private int dp(int v) { return (int) (v * density + 0.5f); }

    private GradientDrawable roundBg(int fill, int stroke, int radiusDp, int strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) g.setStroke(Math.max(1, dp(strokeDp)), stroke);
        return g;
    }

    private TextView mkBtn(String text, View.OnClickListener l) {
        TextView b = new TextView(ctx);
        b.setText(text);
        b.setTextColor(Color.BLACK);
        b.setTextSize(14);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(10), dp(6), dp(10), dp(6));
        // 半透明粉白按钮
        b.setBackground(roundBg(0x66F7A8C4, 0x40000000, 10, 1));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.rightMargin = dp(6);
        b.setLayoutParams(p);
        return b;
    }

    public void show() {
        if (shown) return;
        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        int sw = ctx.getResources().getDisplayMetrics().widthPixels;
        lp.x = Math.max(0, (sw - dp(250)) / 2);
        lp.y = dp(96);
        try {
            wm.addView(root, lp);
            shown = true;
        } catch (Exception e) {
            try { Toast.makeText(ctx, "悬浮条添加失败，请确认已授予悬浮窗权限", Toast.LENGTH_LONG).show(); } catch (Exception ignored) { }
        }
    }

    public void hide() {
        if (!shown) return;
        shown = false;
        try { wm.removeView(root); } catch (Exception ignored) { }
    }

    private void startPlay() {
        PianoService s = PianoService.inst;
        if (s == null) {
            tvStatus.setText("无障碍服务未开启");
            return;
        }
        if (playing) { s.stop(); }
        playing = true;
        if (lead > 0) tvStatus.setText("倒计时 " + lead + " 秒后开始…");
        else tvStatus.setText("开始演奏…");
        s.play(song, bpm, gate, lead, grid, this);
    }

    private void stopPlay() {
        PianoService s = PianoService.inst;
        if (s != null) s.stop();
        playing = false;
        tvStatus.setText("已停止");
    }

    private void close() {
        PianoService s = PianoService.inst;
        if (s != null) s.stop();
        onClose.run();
        try {
            Intent it = new Intent(ctx, MainActivity.class);
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            ctx.startActivity(it);
        } catch (Exception ignored) { }
    }

    // ---- PlayCb（后台线程回调，post 回主线程）----
    public void onProgress(final int done, final int total) {
        main.post(new Runnable() {
            public void run() {
                if (shown) tvStatus.setText("演奏中  " + done + " / " + total);
            }
        });
    }

    public void onState(final int state) {
        main.post(new Runnable() {
            public void run() {
                if (!shown) return;
                if (state == PianoService.ST_PLAYING) {
                    playing = true;
                    tvStatus.setText("演奏中…");
                } else if (state == PianoService.ST_FINISHED) {
                    playing = false;
                    tvStatus.setText("✔ 演奏完成（可点 ▶ 重播）");
                } else if (state == PianoService.ST_STOPPED) {
                    playing = false;
                    tvStatus.setText("已停止");
                }
            }
        });
    }
}