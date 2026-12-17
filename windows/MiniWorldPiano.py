# -*- coding: utf-8 -*-
"""
蕾米埃尔の迷你世界自动弹奏工具（电脑端 3.0）
=========================================================
方法沿用「星布谷地弹琴助手」的逆向结论：
  * SendInput + KEYEVENTF_SCANCODE 注入硬件扫描码（不是虚拟键码）
  * timeBeginPeriod(1) 拉高计时精度
  * 每次按键至少按住 45ms，防游戏丢帧
  * 同一时刻（和弦）的音一次性同时按下

迷你世界钢琴是 3 排 × 7 列 = 21 键：
  低音 Z X C V B N M
  中音 A S D F G H J
  高音 Q W E R T Y U

3.0 改动：
  * 粉色二次元背景图 + 半透明按钮 + 不透明纯黑文字（与手机端 APK 同风格）
  * 名字、图标与 APK 一致
  * 去掉 F8 跟弹，只保留全自动演奏
  * 开始演奏后不再触碰/重开迷你世界窗口，本工具自己最小化到后台
"""

import os
import sys
import json
import time
import queue
import ctypes
import threading
import tkinter as tk
from tkinter import filedialog, messagebox
from ctypes import wintypes

APP = "蕾米埃尔の迷你世界自动弹奏工具"

# 21 键：0-6 低音 / 7-13 中音 / 14-20 高音（与游戏界面自下而上一致）
SCAN21 = [
    0x2C, 0x2D, 0x2E, 0x2F, 0x30, 0x31, 0x32,   # Z X C V B N M
    0x1E, 0x1F, 0x20, 0x21, 0x22, 0x23, 0x24,   # A S D F G H J
    0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x16,   # Q W E R T Y U
]
LBL21 = [c for c in "ZXCVBNM"] + [c for c in "ASDFGHJ"] + [c for c in "QWERTYU"]
GAME_HINT = "迷你世界"
ROW_NAME = ("低音", "中音", "高音")

WIN_W, WIN_H = 1120, 760


def resource_path(name):
    if getattr(sys, "frozen", False):
        base = getattr(sys, "_MEIPASS", os.path.dirname(sys.executable))
    else:
        base = os.path.dirname(os.path.abspath(__file__))
    return os.path.join(base, name)


def key_name(k):
    """k: 0-6 低音 / 7-13 中音 / 14-20 高音"""
    return "%s %d  (%s)" % (ROW_NAME[k // 7], k % 7 + 1, LBL21[k])


def parse_text_score(text, step_ms=300):
    """简谱/字母谱：1-7=中音排，+1~+7=高音排，-1~-7=低音排，字母 A-U 直接对应键位，0 当休止"""
    notes, idx, i, n = [], 0, 0, len(text)
    while i < n:
        c = text[i]
        if c in "+-":
            j = i + 1
            while j < n and text[j] in " \t":
                j += 1
            if j < n and text[j] in "1234567":
                d = int(text[j])
                row = 2 if c == "+" else 0
                notes.append((idx * step_ms, row * 7 + d - 1))
                idx += 1
                i = j + 1
                continue
            i += 1
            continue
        if c in "1234567":
            notes.append((idx * step_ms, 7 + int(c) - 1))
            idx += 1
            i += 1
            continue
        ch = c.upper()
        if ch in LBL21:
            notes.append((idx * step_ms, LBL21.index(ch)))
            idx += 1
        i += 1
    return notes


# ======================= Win32 =======================
if sys.platform != "win32":
    raise SystemExit("只能在 Windows 上运行（需要 SendInput）")

user32 = ctypes.WinDLL("user32", use_last_error=True)
kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
winmm = ctypes.WinDLL("winmm")

kernel32.OpenProcess.restype = wintypes.HANDLE
kernel32.OpenProcess.argtypes = (wintypes.DWORD, wintypes.BOOL, wintypes.DWORD)
kernel32.QueryFullProcessImageNameW.restype = wintypes.BOOL
kernel32.CloseHandle.restype = wintypes.BOOL

ULONG_PTR = ctypes.c_void_p
KEYEVENTF_KEYUP = 0x0002
KEYEVENTF_SCANCODE = 0x0008


class MOUSEINPUT(ctypes.Structure):
    _fields_ = [("dx", wintypes.LONG), ("dy", wintypes.LONG),
                ("mouseData", wintypes.DWORD), ("dwFlags", wintypes.DWORD),
                ("time", wintypes.DWORD), ("dwExtraInfo", ULONG_PTR)]


class KEYBDINPUT(ctypes.Structure):
    _fields_ = [("wVk", wintypes.WORD), ("wScan", wintypes.WORD),
                ("dwFlags", wintypes.DWORD), ("time", wintypes.DWORD),
                ("dwExtraInfo", ULONG_PTR)]


class HARDWAREINPUT(ctypes.Structure):
    _fields_ = [("uMsg", wintypes.DWORD), ("wParamL", wintypes.WORD),
                ("wParamH", wintypes.WORD)]


class _INPUTunion(ctypes.Union):
    _fields_ = [("mi", MOUSEINPUT), ("ki", KEYBDINPUT), ("hi", HARDWAREINPUT)]


class INPUT(ctypes.Structure):
    _fields_ = [("type", wintypes.DWORD), ("u", _INPUTunion)]


def _dpi_aware():
    try:
        ctypes.windll.user32.SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))
        return
    except Exception:
        pass
    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(2)
        return
    except Exception:
        pass
    try:
        ctypes.windll.user32.SetProcessDPIAware()
    except Exception:
        pass


def _send(scan, up):
    flags = KEYEVENTF_SCANCODE | (KEYEVENTF_KEYUP if up else 0)
    d = INPUT(type=1, u=_INPUTunion(ki=KEYBDINPUT(0, scan, flags, 0, None)))
    return user32.SendInput(1, ctypes.byref(d), ctypes.sizeof(INPUT))


def key_down(scan):
    return _send(scan, False) == 1


def key_up(scan):
    return _send(scan, True) == 1


def is_down(vk):
    return (user32.GetAsyncKeyState(vk) & 0x8000) != 0


def fg_window():
    hwnd = user32.GetForegroundWindow()
    if not hwnd:
        return 0, "", 0
    buf = ctypes.create_unicode_buffer(512)
    user32.GetWindowTextW(hwnd, buf, 512)
    pid = wintypes.DWORD(0)
    user32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
    return hwnd, buf.value, pid.value


def is_admin():
    try:
        return bool(ctypes.windll.shell32.IsUserAnAdmin())
    except Exception:
        return False


BAD_WORDS = ("自动弹奏", "自动弹琴", "豆包", "Doubao", "AI 生成", "可行性", "对话摘要")


def _exe_name(pid):
    try:
        h = kernel32.OpenProcess(0x1000, False, pid)
        if not h:
            return ""
        buf = ctypes.create_unicode_buffer(1024)
        n = wintypes.DWORD(1024)
        ok = kernel32.QueryFullProcessImageNameW(h, 0, buf, ctypes.byref(n))
        kernel32.CloseHandle(h)
        return os.path.basename(buf.value).lower() if ok else ""
    except Exception:
        return ""


def find_game_hwnd(hint=GAME_HINT):
    """找标题里含关键字、可见、不属于本进程的顶层窗口；优先游戏目录进程"""
    found = []
    me = os.getpid()
    EnumProc = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)

    def cb(hwnd, _l):
        try:
            if not user32.IsWindowVisible(hwnd):
                return True
            buf = ctypes.create_unicode_buffer(512)
            user32.GetWindowTextW(hwnd, buf, 512)
            t = buf.value or ""
            if hint in t and not any(w in t for w in BAD_WORDS):
                pid = wintypes.DWORD(0)
                user32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
                if pid.value and pid.value != me:
                    exe = _exe_name(pid.value)
                    score = 0
                    if any(s in exe for s in ("mini", "world", "mnw")):
                        score = 10
                    if "迷你世界" in t:
                        score += 1
                    found.append((score, hwnd))
        except Exception:
            pass
        return True

    try:
        user32.EnumWindows(EnumProc(cb), 0)
    except Exception:
        pass
    found.sort(key=lambda x: -x[0])
    return found[0][1] if found else 0


def focus_window(hwnd, restore=True):
    """把指定窗口拉到前台（带前台锁绕过）。restore=False 时绝不还原最小化窗口"""
    if not hwnd:
        return False
    try:
        if restore:
            user32.ShowWindow(hwnd, 9)      # SW_RESTORE
        if user32.IsIconic(hwnd):
            return False
        user32.keybd_event(0x12, 0, 0, 0)   # 假按一下 Alt，解除前台锁
        user32.keybd_event(0x12, 0, 2, 0)
        if user32.SetForegroundWindow(hwnd) and user32.GetForegroundWindow() == hwnd:
            return True
        ft = user32.GetForegroundWindow()
        tid1 = user32.GetWindowThreadProcessId(ft, None)
        tid2 = kernel32.GetCurrentThreadId()
        user32.AttachThreadInput(tid2, tid1, True)
        user32.SetForegroundWindow(hwnd)
        user32.AttachThreadInput(tid2, tid1, False)
        if user32.GetForegroundWindow() == hwnd:
            return True
        try:
            user32.SwitchToThisWindow(hwnd, True)   # 最后兜底
        except Exception:
            pass
        return user32.GetForegroundWindow() == hwnd
    except Exception:
        return False


def relaunch_as_admin():
    if getattr(sys, "frozen", False):
        exe, params = sys.executable, ""
    else:
        exe, params = sys.executable, '"%s"' % os.path.abspath(__file__)
    try:
        return ctypes.windll.shell32.ShellExecuteW(None, "runas", exe, params, None, 1) > 32
    except Exception:
        return False


def wait_until(t):
    while True:
        d = t - time.perf_counter()
        if d <= 0:
            return
        if d > 0.002:
            time.sleep(d - 0.002)


# ======================= MIDI / 音高映射 =======================
BASE = os.path.dirname(os.path.abspath(sys.executable if getattr(sys, "frozen", False) else __file__))
REM2WHITE = [0, 0, 1, 1, 2, 3, 3, 4, 4, 5, 5, 6]


def note_to_key(note, base):
    d = note - base
    oct_ = int(d // 12)
    rem = d - oct_ * 12
    idx = oct_ * 7 + REM2WHITE[rem]
    return idx if 0 <= idx <= 20 else -1


def auto_base(pitches):
    if not pitches:
        return 48
    best_hit, cands = -1, []
    for base in range(33, 76):
        hit = sum(1 for n in pitches if note_to_key(n, base) >= 0)
        if hit > best_hit:
            best_hit, cands = hit, [base]
        elif hit == best_hit:
            cands.append(base)
    med = sorted(pitches)[len(pitches) // 2]
    return min(cands, key=lambda b: abs((med - b) - 17))


def _vlq(b, i):
    v = 0
    while i < len(b):
        c = b[i]
        i += 1
        v = (v << 7) | (c & 0x7F)
        if not c & 0x80:
            break
    return v, i


def parse_midi(path):
    """返回 [(毫秒, MIDI音高)]"""
    data = open(path, "rb").read()
    if len(data) < 14 or data[0:4] != b"MThd":
        raise ValueError("不是标准 MIDI 文件")
    hlen = int.from_bytes(data[4:8], "big")
    ntrks = int.from_bytes(data[10:12], "big")
    division = int.from_bytes(data[12:14], "big")
    if division == 0:
        raise ValueError("MIDI division 非法")

    pos = 8 + hlen
    tempos, ons = [], []
    for _ in range(ntrks):
        if pos + 8 > len(data) or data[pos:pos + 4] != b"MTrk":
            break
        ln = int.from_bytes(data[pos + 4:pos + 8], "big")
        start, end = pos + 8, min(pos + 8 + ln, len(data))
        pos = end
        tick, status, i = 0, 0, start
        while i < end:
            d, i = _vlq(data, i)
            tick += d
            if i >= end:
                break
            b0 = data[i]
            if b0 & 0x80:
                status = b0
                i += 1
            if status == 0xFF:
                mt = data[i]
                i += 1
                l, i = _vlq(data, i)
                if mt == 0x51 and l >= 3 and i + 2 < end:
                    us = (data[i] << 16) | (data[i + 1] << 8) | data[i + 2]
                    if us > 0:
                        tempos.append((tick, us))
                i += l
            elif status in (0xF0, 0xF7):
                l, i = _vlq(data, i)
                i += l
            else:
                hi = status & 0xF0
                if hi in (0x80, 0x90):
                    if i + 1 >= end:
                        break
                    note, vel = data[i], data[i + 1]
                    i += 2
                    if hi == 0x90 and vel > 0:
                        ons.append((tick, note))
                elif hi in (0xA0, 0xB0, 0xE0):
                    i += 2
                elif hi in (0xC0, 0xD0):
                    i += 1

    if not tempos:
        tempos = [(0, 500000)]
    tempos.sort()

    def tick_to_ms(tick):
        acc, prev, cur = 0.0, 0, 500000
        for tt, us in tempos:
            if tt >= tick:
                break
            acc += (tt - prev) * cur / division / 1000.0
            prev, cur = tt, us
        return acc + (tick - prev) * cur / division / 1000.0

    ons.sort()
    out, last = [], None
    for tick, note in ons:
        if last == (tick, note):
            continue
        last = (tick, note)
        out.append((tick_to_ms(tick), note))
    return out


def load_song(path, shift=0):
    low = path.lower()
    if low.endswith(".json"):
        d = json.load(open(path, "r", encoding="utf-8"))
        notes = [(float(n.get("t", 0)), int(n.get("k", 0))) for n in d.get("notes", [])]
        return d.get("name", os.path.basename(path)), notes, 0, None
    raw = parse_midi(path)
    if not raw:
        raise ValueError("MIDI 里没有音符")
    base = auto_base([n for _, n in raw]) + shift
    mapped, dropped = [], 0
    for t, note in raw:
        k = note_to_key(note, base)
        if k < 0:
            dropped += 1
            continue
        mapped.append((t, k))
    return os.path.splitext(os.path.basename(path))[0], mapped, dropped, base


# ======================= 引擎 =======================
class Player:
    def __init__(self, log, progress, state):
        self.log, self.on_progress, self.on_state = log, progress, state
        self.thread = None
        self.stop_evt = threading.Event()
        self.held = set()
        self.lock = threading.Lock()

    @property
    def playing(self):
        return self.thread is not None and self.thread.is_alive()

    def stop(self):
        self.stop_evt.set()

    def release_all(self):
        with self.lock:
            for s in list(self.held):
                try:
                    key_up(s)
                except Exception:
                    pass
            self.held.clear()

    def start(self, name, notes, bpm, gate, lead):
        if self.playing:
            return
        self.stop_evt = threading.Event()
        self.thread = threading.Thread(target=self._run,
                                       args=(name, notes, bpm, gate, lead), daemon=True)
        self.thread.start()

    def _run(self, name, notes, bpm, gate, lead):
        self.on_state("playing")
        try:
            winmm.timeBeginPeriod(1)
        except Exception:
            pass
        try:
            bpm = max(float(bpm), 30.0)
            gate = float(gate)
            # 120 = 按曲谱原速；BPM 越大整体越快
            scale = 120.0 / bpm
            beat = 60.0 / bpm
            base_hold = max(0.045, beat * gate / 100.0)

            # 同一时刻（和弦/叠音）的音合并成一组，一起按下
            groups = []
            for t_ms, k in notes:
                if groups and abs(t_ms - groups[-1][0]) < 3.0:
                    groups[-1][1].append(k)
                else:
                    groups.append([t_ms, [k]])

            total = len(notes)
            self.log("开始《%s》：%d 个音 / %d 组，BPM %.0f，每音按住 %.0fms"
                     % (name, total, len(groups), bpm, base_hold * 1000))
            for i in range(int(lead), 0, -1):
                if self.stop_evt.is_set():
                    return
                self.log("%d 秒后开始（可在游戏里直接等，Esc 可停止）…" % i)
                time.sleep(1)

            t0 = time.perf_counter()
            done = 0
            for gi, (t_ms, ks) in enumerate(groups):
                if self.stop_evt.is_set():
                    break
                target = t0 + (t_ms / 1000.0) * scale
                wait_until(target)
                if self.stop_evt.is_set():
                    break

                # 按住时长：绝不能超过到下一组的间隔，否则会拖慢整首曲子
                if gi + 1 < len(groups):
                    gap = (groups[gi + 1][0] - t_ms) / 1000.0 * scale
                else:
                    gap = beat
                hold = min(base_hold, max(0.030, gap * 0.9))

                scans = [SCAN21[k] for k in ks]
                for s in scans:
                    key_down(s)
                with self.lock:
                    self.held.update(scans)
                wait_until(target + hold)
                for s in scans:
                    key_up(s)
                with self.lock:
                    for s in scans:
                        self.held.discard(s)
                done += len(ks)
                self.log("第 %d/%d 音 → %s" % (done, total, key_name(ks[-1])))
                self.on_progress(min(done, total), total, ks[-1])

            self.log("弹完，共 %d 个音" % total)
        except Exception as e:
            self.log("出错：%r" % (e,))
        finally:
            self.release_all()
            try:
                winmm.timeEndPeriod(1)
            except Exception:
                pass
            self.on_state("idle")


# ======================= 界面（Canvas 换肤） =======================
PINK = "#E86A93"
PINK_BTN = "#FF9EBC"


def round_rect(c, x1, y1, x2, y2, r, **kw):
    pts = [x1 + r, y1, x2 - r, y1, x2, y1, x2, y1 + r,
           x2, y2 - r, x2, y2, x2 - r, y2, x1 + r, y2,
           x1, y2, x1, y2 - r, x1, y1 + r, x1, y1]
    return c.create_polygon(pts, smooth=True, **kw)


class CButton:
    def __init__(self, app, x1, y1, x2, y2, text, cmd,
                 pink=False, font=None, radius=12):
        self.app, self.cmd = app, cmd
        c = app.cv
        self.tag = "btn%d" % id(self)
        fill = PINK_BTN if pink else "white"
        round_rect(c, x1, y1, x2, y2, radius, fill=fill, stipple="gray50",
                   outline="#8C8C8C", width=1, tags=self.tag)
        self.txt = c.create_text((x1 + x2) / 2.0, (y1 + y2) / 2.0, text=text,
                                 font=font or app.f_btn2, fill="#000000",
                                 tags=self.tag)
        c.tag_bind(self.tag, "<Button-1>", self._click)
        c.tag_bind(self.tag, "<Enter>", lambda e: c.config(cursor="hand2"))
        c.tag_bind(self.tag, "<Leave>", lambda e: c.config(cursor=""))

    def _click(self, _e):
        try:
            self.cmd()
        except Exception as ex:
            self.app.log("按钮出错：%r" % (ex,))

    def set_text(self, t):
        self.app.cv.itemconfig(self.txt, text=t)


class Slider:
    def __init__(self, app, x1, x2, y, text, lo, hi, val):
        self.app, self.lo, self.hi, self.val = app, lo, hi, val
        self.x1, self.x2, self.ty = x1, x2, y + 18
        c = app.cv
        c.create_text(x1, y, text=text, anchor="w", font=app.f_small, fill="#000000")
        self.lbl = c.create_text(x2, y, text=str(val), anchor="e",
                                 font=app.f_val, fill="#000000")
        c.create_line(x1 + 6, self.ty, x2 - 6, self.ty, fill="#9A9A9A",
                      width=4, capstyle="round")
        x = self._x(val)
        self.fill = c.create_line(x1 + 6, self.ty, x, self.ty, fill=PINK,
                                  width=4, capstyle="round")
        self.knob = c.create_oval(x - 7, self.ty - 7, x + 7, self.ty + 7,
                                  fill="white", outline=PINK, width=2)
        self.tag = "sld%d" % id(self)
        c.itemconfig(self.knob, tags=self.tag)
        c.tag_bind(self.tag, "<Button-1>", self._drag)
        c.tag_bind(self.tag, "<B1-Motion>", self._drag)
        c.tag_bind(self.tag, "<Enter>", lambda e: c.config(cursor="hand2"))
        c.tag_bind(self.tag, "<Leave>", lambda e: c.config(cursor=""))

    def _x(self, v):
        return self.x1 + 6 + (self.x2 - self.x1 - 12) * (v - self.lo) / float(self.hi - self.lo)

    def _drag(self, e):
        xx = min(max(e.x, self.x1 + 6), self.x2 - 6)
        v = int(round(self.lo + (xx - (self.x1 + 6)) / float(self.x2 - self.x1 - 12)
                      * (self.hi - self.lo)))
        if v != self.val:
            self.set(v)

    def set(self, v):
        v = max(self.lo, min(self.hi, int(v)))
        self.val = v
        c = self.app.cv
        x = self._x(v)
        c.itemconfig(self.lbl, text=str(v))
        c.coords(self.knob, x - 7, self.ty - 7, x + 7, self.ty + 7)
        c.coords(self.fill, self.x1 + 6, self.ty, x, self.ty)

    def get(self):
        return self.val


class App:
    def __init__(self):
        _dpi_aware()
        self.song = None
        self.song_name = "未载入"
        self.q = queue.Queue()
        self.log_lines = []
        self.player = Player(self._log, self._prog, self._state)
        self.build()
        self.poll()
        self.hotkeys()

    def build(self):
        root = self.root = tk.Tk()
        root.title(APP)
        try:
            root.tk.call("tk", "scaling", 96.0 / 72.0)
        except Exception:
            pass
        sw, sh = root.winfo_screenwidth(), root.winfo_screenheight()
        w, h = WIN_W, WIN_H
        root.geometry("%dx%d+%d+%d" % (w, h, max(10, sw - w - 40), max(20, (sh - h) // 3)))
        root.resizable(False, False)

        cv = self.cv = tk.Canvas(root, width=w, height=h, highlightthickness=0, bg="#BFE3FA")
        cv.pack(fill="both", expand=True)

        # 字体
        self.f_title = ("微软雅黑", 15, "bold")
        self.f_btn = ("微软雅黑", 12, "bold")
        self.f_btn2 = ("微软雅黑", 10)
        self.f_small = ("微软雅黑", 9)
        self.f_val = ("Consolas", 10, "bold")
        self.f_big = ("Consolas", 46, "bold")
        self.f_key = ("Consolas", 11, "bold")
        self.f_log = ("Consolas", 9)

        # 背景图 + 窗口图标
        self._bgimg = None
        try:
            from PIL import Image, ImageTk
            self._bgimg = ImageTk.PhotoImage(Image.open(resource_path("bg_pc.jpg")))
            cv.create_image(0, 0, anchor="nw", image=self._bgimg)
            try:
                self._icon = ImageTk.PhotoImage(Image.open(resource_path("icon_256.png")))
                root.iconphoto(True, self._icon)
            except Exception:
                pass
        except Exception:
            pass

        # ---------- 顶栏 ----------
        cv.create_text(24, 28, text=APP, anchor="w", font=self.f_title, fill="#000000")
        self.env = cv.create_text(330, 29, text="", anchor="w", font=self.f_small, fill="#000000")
        x = 1096
        tops = [(160, "诊断（排查没反应）", self.diagnose),
                (140, "拉游戏到前台", self.focus_game)]
        if not is_admin():
            tops.append((110, "以管理员重启", self.elevate))
        for bw, bt, bf in tops:
            x -= bw
            CButton(self, x, 14, x + bw, 44, bt, bf, font=self.f_small)
            x -= 8
        cv.itemconfig(self.env, text="管理员：%s" % ("是" if is_admin() else "否"))

        # ---------- 左栏卡片 ----------
        round_rect(cv, 20, 66, 300, 660, 18, fill="white", stipple="gray50",
                   outline="#A6A6A6", width=1)
        CButton(self, 30, 80, 290, 124, "打开曲谱 (.mid)", self.pick,
                pink=True, font=("微软雅黑", 11, "bold"))
        self.song_lbl = cv.create_text(30, 138, text="未载入曲谱", anchor="nw",
                                       width=250, font=self.f_small, fill="#000000")
        cv.create_text(30, 192, text="键位对照", anchor="w",
                       font=("微软雅黑", 9, "bold"), fill="#000000")
        rows = [("高音", LBL21[14:21]), ("中音", LBL21[7:14]), ("低音", LBL21[0:7])]
        y0 = 216
        for r, (nm, keys) in enumerate(rows):
            yy = y0 + r * 36
            cv.create_text(30, yy + 14, text=nm, anchor="w", font=self.f_small, fill="#000000")
            for c_, k in enumerate(keys):
                kx = 76 + c_ * 30
                round_rect(cv, kx, yy, kx + 28, yy + 28, 5, fill="white",
                           stipple="gray75", outline="#8C8C8C", width=1)
                cv.create_text(kx + 14, yy + 14, text=k, font=self.f_key, fill="#000000")
        cv.create_text(30, 350, text="快捷键：Esc = 停止演奏", anchor="w",
                       font=self.f_small, fill="#000000")

        # ---------- 右栏卡片 ----------
        round_rect(cv, 312, 66, 1100, 660, 18, fill="white", stipple="gray50",
                   outline="#A6A6A6", width=1)
        self.name_lbl = cv.create_text(326, 80, text="未载入", anchor="nw",
                                       font=("微软雅黑", 13, "bold"), fill="#000000")
        self.meta = cv.create_text(326, 108, text="点左上角打开一个 .mid 文件", anchor="nw",
                                   font=self.f_small, fill="#000000")
        self.note_lbl = cv.create_text(706, 148, text="·", font=self.f_big, fill="#000000")
        round_rect(cv, 326, 186, 1086, 196, 5, fill="white", stipple="gray50",
                   outline="#A6A6A6", width=1)
        self.bar_fill = round_rect(cv, 326, 186, 326, 196, 5, fill=PINK, outline="")
        self.next_lbl = cv.create_text(326, 206, text="进度 0 / 0　　下一个：—", anchor="nw",
                                       font=self.f_small, fill="#000000")

        self.bpm = Slider(self, 326, 1086, 240, "速度 BPM", 40, 260, 120)
        self.gate = Slider(self, 326, 1086, 286, "每音占比 %", 20, 100, 55)
        self.lead = Slider(self, 326, 1086, 332, "开始前倒计时 秒", 0, 10, 3)
        self.shift = Slider(self, 326, 1086, 378, "音域微调 半音（重新载入曲谱生效）", -12, 12, 0)

        self.btn_start = CButton(self, 326, 420, 740, 474, "▶  开始演奏（全自动）",
                                 self.toggle, pink=True, font=self.f_btn)
        CButton(self, 752, 420, 880, 474, "■  停止", self.stop, font=("微软雅黑", 11, "bold"))
        CButton(self, 892, 420, 1086, 474, "试音 21 键", self.test_keys, font=self.f_btn2)

        for bx, bt, bf in ((326, "粘贴简谱 / 字母谱", self.paste_score),
                           (583, "导出手机曲谱", self.export),
                           (840, "权限诊断", self.diagnose)):
            CButton(self, bx, 488, bx + 245, 524, bt, bf, font=self.f_btn2)

        self.status_lbl = cv.create_text(326, 540, text="状态：就绪", anchor="nw",
                                         font=self.f_small, fill="#000000")
        cv.create_text(326, 562, anchor="nw", width=760, font=self.f_small, fill="#000000",
                       text="提示：启动时会自动请求管理员权限（弹窗点「是」）。点「开始演奏」后会先自动激活已经在运行的"
                            "迷你世界窗口（保证游戏有声音），再把本窗口最小化到后台；不会重开或还原被最小化的游戏窗口。"
                            "演奏中在游戏里按 Esc 可随时停止。")

        # ---------- 底部日志 ----------
        round_rect(cv, 20, 672, 1100, 744, 14, fill="white", stipple="gray50",
                   outline="#A6A6A6", width=1)
        self.log_txt = cv.create_text(30, 679, text="", anchor="nw", width=1056,
                                      font=self.f_log, fill="#000000")

        root.protocol("WM_DELETE_WINDOW", self.close)

    # -------- 数据 -------------
    def pick(self):
        p = filedialog.askopenfilename(title="选一个 MIDI 或曲谱 JSON",
                                       filetypes=[("MIDI", "*.mid *.MID"), ("JSON", "*.json"), ("全部", "*.*")])
        if not p:
            return
        self.load(p)

    def load(self, path):
        try:
            name, notes, dropped, base = load_song(path, self.shift.get())
            if not notes:
                self.log("这个文件里没有能落进 21 键的音符")
                return
            self.song, self.song_name = notes, name
            self.path = path
            self.cv.itemconfig(self.name_lbl, text=name)
            txt = "%d 个音" % len(notes)
            if dropped:
                txt += "，%d 个超出音域已跳过（可调「音域微调」）" % dropped
            if base:
                txt += "，基准音 %d" % base
            self.cv.itemconfig(self.meta, text=txt)
            self.cv.itemconfig(self.song_lbl, text=os.path.basename(path))
            self.cv.itemconfig(self.next_lbl, text="进度 0 / %d　　下一个：%s"
                               % (len(notes), key_name(notes[0][1])))
            self.log("已载入 %s：%d 个音" % (name, len(notes)))
        except Exception as e:
            self.log("载入失败：%r" % (e,))

    def paste_score(self):
        win = tk.Toplevel(self.root)
        win.title("粘贴简谱 / 字母谱")
        win.geometry("640x360")
        win.configure(bg="#CDEBFF")
        tk.Label(win, text="写数字或字母都行：" 
                 "1-7 = 中音排   +1~+7 = 高音排   -1~-7 = 低音排   0 = 休止   "
                 "也可以直接写 Q W E R T Y U / A S D F G H J / Z X C V B N M",
                 font=("微软雅黑", 9), bg="#CDEBFF", fg="#000000", wraplength=600,
                 justify="left").pack(anchor="w", padx=10, pady=(10, 4))
        txt = tk.Text(win, height=9, font=("Consolas", 12), bg="white", fg="#000000",
                      relief="flat", insertbackground="#000000")
        txt.pack(fill="both", expand=True, padx=10)
        txt.insert("1.0", "3 3 5 5 6 6 5 | 4 4 3 3 2 2 1")

        def ok():
            notes = parse_text_score(txt.get("1.0", "end"))
            if not notes:
                self.log("没解析出音符：至少要写一个 1-7 或字母")
                return
            self.song, self.song_name = notes, "手打谱"
            self.cv.itemconfig(self.name_lbl, text="手打谱")
            self.cv.itemconfig(self.meta, text="%d 个音（简谱/字母谱）" % len(notes))
            self.cv.itemconfig(self.song_lbl, text="手打谱")
            self.log("已载入手打谱：%d 个音" % len(notes))
            win.destroy()

        bar = tk.Frame(win, bg="#CDEBFF")
        bar.pack(fill="x", pady=8, padx=10)
        tk.Button(bar, text="载入这段谱", command=ok, font=("微软雅黑", 10, "bold"),
                  bg=PINK_BTN, fg="#000000", relief="flat", cursor="hand2").pack(side="left", ipady=4, padx=(0, 8))
        tk.Button(bar, text="关闭", command=win.destroy, font=("微软雅黑", 10),
                  bg="#E6F5FF", fg="#000000", relief="flat", cursor="hand2").pack(side="left", ipady=4)

    # -------- 播放 -------------
    def focus_game(self):
        hw = find_game_hwnd()
        if not hw:
            self.log("没找到标题含「%s」的窗口，请手动 Alt+Tab 切到游戏" % GAME_HINT)
            return False
        ok = focus_window(hw, restore=True)
        self.log("✔ 已把游戏窗口拉到前台" if ok
                 else "✘ 拉前台失败（可能是独占全屏），请手动 Alt+Tab 切到游戏")
        return ok

    def auto_focus_game(self):
        """开始弹奏后自动激活「已经在运行、没最小化」的迷你世界窗口，让游戏恢复声音。
        绝不还原最小化窗口、绝不重新启动游戏。"""
        hw = find_game_hwnd()
        if not hw:
            self.log("⚠ 没找到迷你世界窗口：请自己点一下游戏窗口，否则游戏会没声音")
            return False
        if user32.IsIconic(hw):
            self.log("⚠ 迷你世界窗口现在是最小化的：本工具不会替你还原/重开，请点任务栏恢复后再听")
            return False
        ok = focus_window(hw, restore=False)
        self.log("✔ 已自动激活迷你世界窗口（声音会正常出来）" if ok else
                 "⚠ 自动激活迷你世界没成功：请手动点一下游戏窗口，否则游戏可能没声音")
        return ok

    def toggle(self):
        if self.player.playing:
            self.stop()
            return
        if not self.song:
            self.log("先打开一个 .mid 文件")
            return
        # 3.1：开始后先激活已在运行的迷你世界窗口（补声音），再把自己的窗口最小化到后台；
        # 不重开、不还原被最小化的游戏窗口
        self.player.start(self.song_name, self.song, float(self.bpm.get()),
                          self.gate.get(), int(self.lead.get()))
        self.log("已开始演奏：即将自动激活迷你世界窗口并最小化本窗口")
        self.root.after(60, self.auto_focus_game)
        self.root.after(360, self.go_background)

    def go_background(self):
        try:
            self.root.iconify()
        except Exception:
            pass

    def stop(self):
        self.player.stop()
        self.log("已停止")

    def test_keys(self):
        def run():
            winmm.timeBeginPeriod(1)
            for k, scan in enumerate(SCAN21):
                self.q.put(("note", LBL21[k]))
                key_down(scan)
                time.sleep(0.06)
                key_up(scan)
                time.sleep(0.55)
            winmm.timeEndPeriod(1)
            self.q.put(("log", "试音完成：21 键按顺序弹过一次（先切到游戏钢琴界面再点试音）"))
        threading.Thread(target=run, daemon=True).start()

    def export(self):
        if not self.song:
            self.log("先载入曲谱")
            return
        bpm = float(self.bpm.get())
        scale = 120.0 / max(bpm, 30.0)
        data = {"name": self.song_name, "bpm": bpm,
                "notes": [{"t": int(round(t * scale)), "k": int(k)} for t, k in self.song]}
        p = os.path.join(BASE, "手机曲谱_%s.json" % self.song_name.replace("/", "_"))
        with open(p, "w", encoding="utf-8") as f:
            json.dump(data, f, ensure_ascii=False)
        self.log("已导出：%s（传手机后用 App 载入）" % p)

    # -------- 回调 --------
    def log(self, m):
        self._log(m)

    def _log(self, m): self.q.put(("log", m))
    def _prog(self, i, t, k): self.q.put(("prog", (i, t, k)))
    def _state(self, s): self.q.put(("state", s))

    def poll(self):
        try:
            while True:
                kind, val = self.q.get_nowait()
                if kind == "log":
                    self.write(val)
                if kind == "prog":
                    i, t, k = val
                    self.cv.itemconfig(self.note_lbl, text=LBL21[k])
                    full = 1086 - 326
                    x2 = 326 + max(10, int(full * i / max(t, 1)))
                    self.cv.coords(self.bar_fill, *self._rr_pts(326, 186, x2, 196, 5))
                    if self.song and i < len(self.song):
                        nxt = key_name(self.song[i][1])
                    else:
                        nxt = "（最后一个音）"
                    self.cv.itemconfig(self.next_lbl,
                                       text="进度 %d / %d　　下一个：%s" % (i, t, nxt))
                elif kind == "note":
                    self.cv.itemconfig(self.note_lbl, text=val)
                elif kind == "cmd":
                    if val == "esc":
                        if self.player.playing:
                            self.stop()
                elif kind == "state":
                    if val == "playing":
                        self.btn_start.set_text("■  自动弹奏中…（Esc 停止）")
                        self.cv.itemconfig(self.status_lbl,
                                           text="状态：自动弹奏中…（窗口已退到后台；游戏里按 Esc 停止）")
                    else:
                        self.btn_start.set_text("▶  开始演奏（全自动）")
                        self.cv.itemconfig(self.status_lbl, text="状态：就绪")
        except queue.Empty:
            pass
        self.root.after(60, self.poll)

    @staticmethod
    def _rr_pts(x1, y1, x2, y2, r):
        return [x1 + r, y1, x2 - r, y1, x2, y1, x2, y1 + r,
                x2, y2 - r, x2, y2, x2 - r, y2, x1 + r, y2,
                x1, y2, x1, y2 - r, x1, y1 + r, x1, y1]

    def write(self, m):
        line = time.strftime("[%H:%M:%S] ") + str(m)
        if len(line) > 128:
            line = line[:126] + "…"
        self.log_lines.append(line)
        self.log_lines = self.log_lines[-4:]
        try:
            self.cv.itemconfig(self.log_txt, text="\n".join(self.log_lines))
        except Exception:
            pass

    def hotkeys(self):
        def loop():
            prev = False
            while True:
                d = is_down(0x1B)   # Esc
                if d and not prev:
                    self.q.put(("cmd", "esc"))
                prev = d
                time.sleep(0.005)
        threading.Thread(target=loop, daemon=True).start()

    def diagnose(self):
        self.write("========== 诊断 ==========")
        self.write("管理员权限：%s" % ("是" if is_admin() else "否"))
        hwnd, title, pid = fg_window()
        self.write("前台窗口：%s（PID %d）" % (title or "(无)", pid))
        if pid == os.getpid():
            self.write("⚠ 前台是本程序 → 请点回游戏")
        elif GAME_HINT in (title or ""):
            self.write("✔ 前台是游戏")
        else:
            self.write("⚠ 前台不是游戏（标题里没有「%s」）" % GAME_HINT)
        self.write("INPUT 结构大小：%d（x64 应为 40）" % ctypes.sizeof(INPUT))
        self.write("曲谱：%s，%d 个音" % (self.song_name, len(self.song or [])))
        self.write("========================")

    def elevate(self):
        if relaunch_as_admin():
            self.root.destroy()
        else:
            messagebox.showinfo("提示", "提权被拒绝")

    def close(self):
        self.player.stop()
        self.player.release_all()
        self.root.destroy()


if __name__ == "__main__":
    # 3.1：迷你世界只有管理员权限的程序才能把按键注进去 → 启动时自动请求管理员（UAC 弹窗点「是」）
    if not is_admin() and not os.environ.get("MWP_NO_ELEVATE"):
        try:
            if relaunch_as_admin():
                sys.exit(0)
        except Exception:
            pass
    try:
        app = App()
        app.root.mainloop()
    except Exception:
        import traceback
        err = os.path.join(BASE, "错误日志.log")
        try:
            with open(err, "a", encoding="utf-8") as f:
                f.write(time.strftime("\n[%Y-%m-%d %H:%M:%S]\n"))
                traceback.print_exc(file=f)
        except Exception:
            pass
        try:
            ctypes.windll.user32.MessageBoxW(0, "程序启动失败，详情见：\n" + err, APP, 0x10)
        except Exception:
            pass