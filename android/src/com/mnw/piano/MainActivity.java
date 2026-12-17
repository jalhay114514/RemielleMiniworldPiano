package com.mnw.piano;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;

/** 蕾米埃尔の迷你世界自动弹奏工具 · 手机端 3.0（换肤 + 悬浮控制条） */
public class MainActivity extends Activity {

    private static final int REQ_PICK = 1001;
    private static final int REQ_OVERLAY = 1002;

    private Songs.Song song;
    private TextView tvStatus, tvSong, tvTip;
    private Button btnStart, btnStop;

    private int pBpm = 120, pGate = 55, pLead = 3;
    private float pX0, pY0, pDx, pDy;
    private TextView lBpm, lGate, lLead, lX0, lY0, lDx, lDy;
    private SeekBar bX0, bY0, bDx, bDy;

    private SharedPreferences sp;

    private static final int X0_LO = 0, X0_HI = 1000;     // 0.0 ~ 100.0 %
    private static final int Y0_LO = 100, Y0_HI = 1000;   // 10.0 ~ 100.0 %
    private static final int DX_LO = 30, DX_HI = 300;     // 3.0 ~ 30.0 %
    private static final int DY_LO = 50, DY_HI = 480;     // 5.0 ~ 48.0 %

    private static final int BTN_FILL = 0xA6FFFFFF;      // 半透明白（约 65%）
    private static final int BTN_STROKE = 0x26000000;
    private static final int BTN_PINK = 0xCCFF9EBC;      // 半透明粉（开始按钮）
    private static final int PINK = 0xFFE86A93;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences(PianoService.PREFS, MODE_PRIVATE);

        pBpm = sp.getInt("bpm", 120);
        pGate = sp.getInt("gate", 55);
        pLead = sp.getInt("lead", 3);
        loadGrid();

        // ---------- 背景图 + 滚动内容 ----------
        FrameLayout frame = new FrameLayout(this);
        ImageView bg = new ImageView(this);
        bg.setImageResource(R.drawable.bg_main);
        bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(bg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.TRANSPARENT);
        sv.setVerticalScrollBarEnabled(true);
        frame.addView(sv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(48), dp(18), dp(28));
        root.setBackgroundColor(Color.TRANSPARENT);
        sv.addView(root);

        TextView title = new TextView(this);
        title.setText("蕾米埃尔の迷你世界自动弹奏工具");
        title.setTextSize(20);
        title.setTextColor(Color.BLACK);
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        title.setShadowLayer(1f, 0f, 0f, 0x66FFFFFF);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("手机端 3.1 · 无障碍点击，不需要 root / adb · 和弦同时按");
        sub.setTextSize(11);
        sub.setTextColor(Color.BLACK);
        sub.setGravity(Gravity.CENTER_HORIZONTAL);
        sub.setPadding(0, dp(2), 0, dp(10));
        root.addView(sub);

        tvStatus = addText(root, "", 11);
        addDivider(root);

        addButton(root, "① 打开无障碍设置", BTN_FILL, new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "打不开系统设置", Toast.LENGTH_SHORT).show();
                }
            }
        });

        addButton(root, "② 载入曲谱（.mid / .json）", BTN_FILL, new View.OnClickListener() {
            public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.setType("*/*");
                i.addCategory(Intent.CATEGORY_OPENABLE);
                try {
                    startActivityForResult(i, REQ_PICK);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "没有文件选择器", Toast.LENGTH_SHORT).show();
                }
            }
        });

        tvSong = addText(root, "曲谱：未载入（可先跑「悬浮窗标定」把 21 个圈对准琴键）", 11);

        addButton(root, "③ 悬浮窗标定 21 键（拖圈对齐琴键，必做）", BTN_FILL, new View.OnClickListener() {
            public void onClick(View v) {
                openCalibration();
            }
        });

        addButton(root, "④ 试音：21 键逐个点（听哪几个没响）", BTN_FILL, new View.OnClickListener() {
            public void onClick(View v) {
                PianoService s = PianoService.inst;
                if (s == null) { toastNoService(); return; }
                s.testAll(currentGrid());
                Toast.makeText(MainActivity.this, "开始试音，请切到游戏里的钢琴界面（约 15 秒）", Toast.LENGTH_SHORT).show();
            }
        });

        addDivider(root);
        addSection(root, "演奏参数");
        addSeek(root, "速度 BPM", 60, 200, pBpm, 1, new SeekCb() {
            public void on(int v) { pBpm = v; sp.edit().putInt("bpm", v).apply(); }
        });
        addSeek(root, "每音占比 %", 20, 100, pGate, 1, new SeekCb() {
            public void on(int v) { pGate = v; sp.edit().putInt("gate", v).apply(); }
        });
        addSeek(root, "开始前倒计时 秒", 0, 10, pLead, 1, new SeekCb() {
            public void on(int v) { pLead = v; sp.edit().putInt("lead", v).apply(); }
        });

        addDivider(root);
        addSection(root, "键位网格（可在这里微调；和悬浮标定是同一组数）");
        bX0 = addSeek(root, "起点 X %（低音1 的横坐标）", X0_LO, X0_HI, Math.round(pX0 * 10), 10, new SeekCb() {
            public void on(int v) { pX0 = v / 10f; lX0.setText(String.format("%.1f", pX0)); sp.edit().putFloat("x0", pX0).apply(); }
        });
        lX0 = lastValueView;
        bY0 = addSeek(root, "底行 Y %（低音排的纵坐标）", Y0_LO, Y0_HI, Math.round(pY0 * 10), 10, new SeekCb() {
            public void on(int v) { pY0 = v / 10f; lY0.setText(String.format("%.1f", pY0)); sp.edit().putFloat("y0", pY0).apply(); }
        });
        lY0 = lastValueView;
        bDx = addSeek(root, "列间距 %", DX_LO, DX_HI, Math.round(pDx * 10), 10, new SeekCb() {
            public void on(int v) { pDx = v / 10f; lDx.setText(String.format("%.1f", pDx)); sp.edit().putFloat("dx", pDx).apply(); }
        });
        lDx = lastValueView;
        bDy = addSeek(root, "行间距 %", DY_LO, DY_HI, Math.round(pDy * 10), 10, new SeekCb() {
            public void on(int v) { pDy = v / 10f; lDy.setText(String.format("%.1f", pDy)); sp.edit().putFloat("dy", pDy).apply(); }
        });
        lDy = lastValueView;

        addDivider(root);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, dp(8), 0, dp(8));
        root.addView(btnRow);

        btnStart = new Button(this);
        btnStart.setAllCaps(false);
        btnStart.setText("▶ 开始演奏（切到悬浮条）");
        btnStart.setTextSize(14);
        btnStart.setTextColor(Color.BLACK);
        btnStart.setBackground(roundBg(BTN_PINK, BTN_STROKE, 14, 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f);
        btnRow.addView(btnStart, lp);

        btnStop = new Button(this);
        btnStop.setAllCaps(false);
        btnStop.setText("■ 停止");
        btnStop.setTextSize(14);
        btnStop.setTextColor(Color.BLACK);
        btnStop.setBackground(roundBg(BTN_FILL, BTN_STROKE, 14, 1));
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0.6f);
        lp2.leftMargin = dp(8);
        btnRow.addView(btnStop, lp2);

        btnStart.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { startPlay(); }
        });
        btnStop.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                PianoService s = PianoService.inst;
                if (s != null) s.stop();
                Toast.makeText(MainActivity.this, "已停止", Toast.LENGTH_SHORT).show();
            }
        });

        addDivider(root);
        tvTip = addText(root,
                "用法：开好无障碍 → 给「显示在其他应用上层」权限 → 点③把 21 个圈拖到游戏琴键上「保存并退出」→ 载入曲谱 → 点「▶ 开始演奏」：主界面会自动退到后台，屏幕上留下一条小悬浮条。\n" +
                "切到游戏打开钢琴界面，把悬浮条拖到不挡琴键的位置，点悬浮条上的「▶ 播放」就自动弹（同一时间的多个音会同时按下）；「■ 停止」随时喊停，「✕ 返回」回到本界面。\n" +
                "21 键 = 三排 × 七列（上排高音 QWERTYU / 中排中音 ASDFGHJ / 下排低音 ZXCVBNM）；低音1 在最左下，高音7 在最右上。",
                10);
        tvTip.setLineSpacing(dp(2), 1f);

        setContentView(frame);
        refreshStatus();
    }

    private void loadGrid() {
        pX0 = sp.getFloat("x0", PianoService.DEF_X0);
        pY0 = sp.getFloat("y0", PianoService.DEF_Y0);
        pDx = sp.getFloat("dx", PianoService.DEF_DX);
        pDy = sp.getFloat("dy", PianoService.DEF_DY);
    }

    private PianoService.Grid currentGrid() {
        PianoService.Grid g = new PianoService.Grid();
        g.x0 = pX0; g.y0 = pY0; g.dx = pDx; g.dy = pDy;
        return g;
    }

    // ---------------- UI 小工具 ----------------

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private GradientDrawable roundBg(int fill, int stroke, int radiusDp, int strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) g.setStroke(Math.max(1, dp(strokeDp)), stroke);
        return g;
    }

    private TextView addText(LinearLayout p, String t, int size) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextSize(size);
        tv.setTextColor(Color.BLACK);
        tv.setPadding(0, dp(6), 0, dp(6));
        p.addView(tv);
        return tv;
    }

    private void addSection(LinearLayout p, String t) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextSize(13);
        tv.setTextColor(Color.BLACK);
        tv.getPaint().setFakeBoldText(true);
        tv.setPadding(0, dp(6), 0, dp(2));
        p.addView(tv);
    }

    private void addDivider(LinearLayout p) {
        View v = new View(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        lp.topMargin = dp(8); lp.bottomMargin = dp(6);
        p.addView(v, lp);
        v.setBackgroundColor(0x26000000);
    }

    private Button addButton(LinearLayout p, String t, int fill, View.OnClickListener l) {
        Button btn = new Button(this);
        btn.setText(t);
        btn.setAllCaps(false);
        btn.setTextSize(13);
        btn.setTextColor(Color.BLACK);
        btn.setBackground(roundBg(fill, BTN_STROKE, 12, 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        p.addView(btn, lp);
        btn.setOnClickListener(l);
        return btn;
    }

    interface SeekCb { void on(int v); }

    /** 上一次 addSeek 生成的那个「数值」TextView，方便外面保存引用 */
    private TextView lastValueView;

    private SeekBar addSeek(LinearLayout p, final String label, final int lo, final int hi,
                            int val, final int scale, final SeekCb cb) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(6), 0, dp(2));
        p.addView(row);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(head);

        TextView name = new TextView(this);
        name.setText(label);
        name.setTextSize(11);
        name.setTextColor(Color.BLACK);
        head.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView value = new TextView(this);
        value.setText(scale == 1 ? String.valueOf(val) : String.format("%.1f", val / 10f));
        value.setTextSize(11);
        value.setTextColor(Color.BLACK);
        value.getPaint().setFakeBoldText(true);
        value.setGravity(Gravity.END);
        head.addView(value);
        lastValueView = value;

        SeekBar bar = new SeekBar(this);
        bar.setMax(hi - lo);
        if (val < lo) val = lo;
        if (val > hi) val = hi;
        bar.setProgress(val - lo);
        try {
            bar.setProgressTintList(ColorStateList.valueOf(PINK));
            bar.setThumbTintList(ColorStateList.valueOf(PINK));
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(0x4D000000));
        } catch (Exception ignored) { }
        row.addView(bar);

        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                int v = lo + progress;
                value.setText(scale == 1 ? String.valueOf(v) : String.format("%.1f", v / 10f));
                cb.on(v);
            }
            public void onStartTrackingTouch(SeekBar sb) { }
            public void onStopTrackingTouch(SeekBar sb) { }
        });
        return bar;
    }

    // ---------------- 业务 ----------------

    private void toastNoService() {
        Toast.makeText(this, "无障碍服务没开：先点「① 打开无障碍设置」，找到「蕾米埃尔の迷你世界自动弹奏工具」并打开", Toast.LENGTH_LONG).show();
    }

    private void refreshStatus() {
        boolean ok = PianoService.ready();
        tvStatus.setText(ok ? "无障碍服务：已连接 ✔" : "无障碍服务：未连接 ✘（点下面的①）");
        tvStatus.setTextColor(Color.BLACK);
    }

    private void askOverlayPerm(String why) {
        Toast.makeText(this, why, Toast.LENGTH_LONG).show();
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivityForResult(i, REQ_OVERLAY);
        } catch (Exception e) {
            Toast.makeText(this, "打不开悬浮窗权限页，请到系统设置里手动授权", Toast.LENGTH_LONG).show();
        }
    }

    private boolean hasOverlay() {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
    }

    private void openCalibration() {
        if (!hasOverlay()) {
            askOverlayPerm("请打开「显示在其他应用上层」开关，然后回来再点一次③");
            return;
        }
        PianoService s = PianoService.inst;
        if (s == null) { toastNoService(); return; }
        s.showCalibration();
        Toast.makeText(this, "已出现 21 个圈：切到游戏打开钢琴界面，拖圈对齐后点顶部「保存并退出」", Toast.LENGTH_LONG).show();
        moveTaskToBack(true);
    }

    private void startPlay() {
        PianoService s = PianoService.inst;
        if (s == null) { toastNoService(); return; }
        if (song == null) {
            Toast.makeText(this, "先载入曲谱（.mid / .json）", Toast.LENGTH_LONG).show();
            return;
        }
        if (!hasOverlay()) {
            askOverlayPerm("需要「显示在其他应用上层」权限才能显示悬浮控制条，请打开后再点开始");
            return;
        }
        s.showControlBar(song, pBpm, pGate, pLead, currentGrid());
        if (!s.hasControlBar()) {
            Toast.makeText(this, "悬浮条没出来：请确认已允许「显示在其他应用上层」", Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, "已切到悬浮条：在游戏里点悬浮条上的「▶ 播放」", Toast.LENGTH_LONG).show();
        moveTaskToBack(true);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_OVERLAY) {
            if (hasOverlay()) {
                Toast.makeText(this, "悬浮窗权限已开，再点一次刚才的按钮", Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (req != REQ_PICK || res != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        String name = String.valueOf(uri);
        try {
            InputStream in = getContentResolver().openInputStream(uri);
            Songs.Song s;
            if (name.toLowerCase().endsWith(".json")) s = Songs.fromJson(in);
            else s = Songs.fromMidi(in);
            if (s.notes.isEmpty()) {
                Toast.makeText(this, "曲谱里没有可用音符", Toast.LENGTH_LONG).show();
                return;
            }
            song = s;
            tvSong.setText("曲谱：" + song.name + "   " + song.notes.size() + " 个音");
            tvSong.getPaint().setFakeBoldText(true);
        } catch (Exception e) {
            Toast.makeText(this, "载入失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
        // 悬浮标定可能改过网格，回来时重新读一遍
        loadGrid();
        if (bX0 != null) {
            bX0.setProgress(Math.round(pX0 * 10) - X0_LO);
            bY0.setProgress(Math.round(pY0 * 10) - Y0_LO);
            bDx.setProgress(Math.round(pDx * 10) - DX_LO);
            bDy.setProgress(Math.round(pDy * 10) - DY_LO);
        }
    }
}