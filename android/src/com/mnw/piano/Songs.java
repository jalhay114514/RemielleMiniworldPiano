package com.mnw.piano;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** 曲谱：MIDI 解析 + 21 键音高映射 */
public class Songs {

    public static class Note {
        public double t;   // 毫秒
        public int k;      // 0-6 低音 / 7-13 中音 / 14-20 高音
        public Note(double t, int k) { this.t = t; this.k = k; }
    }

    public static class Song {
        public String name = "未命名";
        public List<Note> notes = new ArrayList<>();
    }

    // MIDI 半音 -> 七白键位置（去掉黑键，就近落到白键）
    private static final int[] REM2WHITE = {0, 0, 1, 1, 2, 3, 3, 4, 4, 5, 5, 6};

    public static int noteToKey(int note, int base) {
        int d = note - base;
        int oct = (int) Math.floor(d / 12.0);
        int rem = d - oct * 12;
        int idx = oct * 7 + REM2WHITE[rem];
        if (idx < 0 || idx > 20) return -1;
        return idx;
    }

    /** 自动挑基准音：先保证音符尽量都落进 21 键，再让旋律落在中音行 */
    public static int autoBase(int[] notes) {
        if (notes == null || notes.length == 0) return 48;
        int bestHit = -1;
        List<Integer> cands = new ArrayList<>();
        for (int base = 33; base <= 75; base++) {
            int hit = 0;
            for (int n : notes) if (noteToKey(n, base) >= 0) hit++;
            if (hit > bestHit) { bestHit = hit; cands.clear(); cands.add(base); }
            else if (hit == bestHit) cands.add(base);
        }
        int[] sorted = new int[notes.length];
        System.arraycopy(notes, 0, sorted, 0, notes.length);
        java.util.Arrays.sort(sorted);
        int med = sorted[sorted.length / 2];
        int bestBase = cands.get(0), bestScore = Integer.MAX_VALUE;
        for (int b : cands) {
            int score = Math.abs((med - b) - 17);
            if (score < bestScore) { bestScore = score; bestBase = b; }
        }
        return bestBase;
    }

    // ---------------- MIDI ----------------

    private static int readVlq(byte[] b, int[] pos) {
        int v = 0, i = pos[0];
        while (i < b.length) {
            int c = b[i++] & 0xFF;
            v = (v << 7) | (c & 0x7F);
            if ((c & 0x80) == 0) break;
        }
        pos[0] = i;
        return v;
    }

    public static Song fromMidi(InputStream in) throws Exception {
        byte[] b = readAll(in);
        if (b.length < 14 || b[0] != 'M' || b[1] != 'T' || b[2] != 'h' || b[3] != 'd')
            throw new Exception("不是标准 MIDI 文件");
        int hlen = be32(b, 4);
        int ntrks = be16(b, 10);
        int division = be16(b, 12);
        if (division == 0) throw new Exception("MIDI 头部非法");

        int pos = 8 + hlen;
        List<int[]> tempos = new ArrayList<>();   // {tick, usPerQuarter}
        List<int[]> ons = new ArrayList<>();      // {tick, note}

        for (int tr = 0; tr < ntrks; tr++) {
            if (pos + 8 > b.length) break;
            if (!(b[pos] == 'M' && b[pos + 1] == 'T' && b[pos + 2] == 'r' && b[pos + 3] == 'k')) break;
            int len = be32(b, pos + 4);
            int start = pos + 8, end = Math.min(start + len, b.length);
            pos = end;

            int tick = 0, status = 0, i = start;
            int[] p = new int[]{i};
            while (i < end) {
                p[0] = i;
                int d = readVlq(b, p);
                i = p[0];
                tick += d;
                if (i >= end) break;
                int b0 = b[i] & 0xFF;
                if ((b0 & 0x80) != 0) { status = b0; i++; }
                if (status == 0xFF) {
                    if (i >= end) break;
                    int mt = b[i++] & 0xFF;
                    p[0] = i; int l = readVlq(b, p); i = p[0];
                    if (mt == 0x51 && l >= 3 && i + 2 < end) {
                        int us = ((b[i] & 0xFF) << 16) | ((b[i + 1] & 0xFF) << 8) | (b[i + 2] & 0xFF);
                        if (us > 0) tempos.add(new int[]{tick, us});
                    }
                    i += l;
                } else if (status == 0xF0 || status == 0xF7) {
                    p[0] = i; int l = readVlq(b, p); i = p[0] + l;
                } else {
                    int hi = status & 0xF0;
                    if (hi == 0x80 || hi == 0x90) {
                        if (i + 1 >= end) break;
                        int note = b[i] & 0xFF, vel = b[i + 1] & 0xFF;
                        i += 2;
                        if (hi == 0x90 && vel > 0) ons.add(new int[]{tick, note});
                    } else if (hi == 0xA0 || hi == 0xB0 || hi == 0xE0) {
                        i += 2;
                    } else if (hi == 0xC0 || hi == 0xD0) {
                        i += 1;
                    }
                }
            }
        }

        if (tempos.isEmpty()) tempos.add(new int[]{0, 500000});
        Collections.sort(tempos, new Comparator<int[]>() {
            public int compare(int[] a, int[] c) { return Integer.compare(a[0], c[0]); }
        });
        Collections.sort(ons, new Comparator<int[]>() {
            public int compare(int[] a, int[] c) {
                if (a[0] == c[0]) return Integer.compare(a[1], c[1]);
                return Integer.compare(a[0], c[0]);
            }
        });

        final int div = division;
        final List<int[]> tp = tempos;
        Song s = new Song();
        int[] pitches = new int[ons.size()];
        for (int i = 0; i < ons.size(); i++) pitches[i] = ons.get(i)[1];
        int base = autoBase(pitches);

        int prevTick = 0, curUs = 500000, ti = 0;
        double msAcc = 0;
        int lastTick = -1, lastNote = -1;
        for (int[] on : ons) {
            int tick = on[0];
            while (ti < tp.size() && tp.get(ti)[0] < tick) {
                int tt = tp.get(ti)[0];
                msAcc += (tt - prevTick) * (double) curUs / div / 1000.0;
                prevTick = tt; curUs = tp.get(ti)[1]; ti++;
            }
            msAcc += (tick - prevTick) * (double) curUs / div / 1000.0;
            prevTick = tick;
            if (tick == lastTick && on[1] == lastNote) continue;
            lastTick = tick; lastNote = on[1];
            int k = noteToKey(on[1], base);
            if (k >= 0) s.notes.add(new Note(msAcc, k));
        }
        return s;
    }

    public static Song fromJson(InputStream in) throws Exception {
        String text = new String(readAll(in), "UTF-8");
        JSONObject o = new JSONObject(text);
        Song s = new Song();
        s.name = o.optString("name", "曲谱");
        JSONArray arr = o.getJSONArray("notes");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject n = arr.getJSONObject(i);
            double t = n.optDouble("t", 0);
            int k = n.optInt("k", -1);
            if (k >= 0 && k <= 20) s.notes.add(new Note(t, k));
        }
        return s;
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return bos.toByteArray();
    }

    private static int be16(byte[] b, int o) { return ((b[o] & 0xFF) << 8) | (b[o + 1] & 0xFF); }

    private static int be32(byte[] b, int o) {
        return ((b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }
}
