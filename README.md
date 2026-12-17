# 蕾米埃尔の迷你世界自动弹奏工具

一个跨平台的《迷你世界》21 键乐器（钢琴/音块）自动弹奏工具的技术演示项目：

- **Windows 电脑端**（Python + Tkinter）：读取 `.mid` / `.json` 曲谱或手打简谱，用 `SendInput` 注入硬件扫描码自动演奏；21 键 = 低音 `Z X C V B N M` / 中音 `A S D F G H J` / 高音 `Q W E R T Y U`。
- **Android 手机端**（Java，无障碍服务）：无需 root / adb，用无障碍手势 `dispatchGesture` 点击屏幕上的 21 个琴键；支持悬浮窗标定琴键网格、悬浮控制条、和弦多点同时按。

> ⚠️ **免责声明 / 仅供学习交流**
>
> - 本项目仅用于自动化输入、无障碍手势、曲谱解析等技术的编程学习与演示，**请勿用于违反游戏用户协议、破坏游戏公平或其他违规场景**；使用本项目产生的一切后果由使用者自行承担。
> - 程序界面/图标中使用的游戏角色美术资源，**版权归原作方（miHoYo / 绝区零）所有**，仅作粉丝向学习演示；若权利人提出要求，请自行删除替换相关图片资源后再使用。
> - 仓库代码以 MIT 协议开源；第三方美术素材不在 MIT 授权范围内。

---

## 功能特性

### 电脑端（`windows/`）
- 打开 `.mid` 自动映射到 21 键；也可粘贴简谱 / 字母谱
- 同一时刻的多个音（和弦）一次性同时按下
- 速度 BPM / 每音占比 / 开头倒计时 / 音域微调 可调
- 试音 21 键、导出手机曲谱 JSON、权限诊断
- 启动时自动请求管理员权限（游戏只接受管理员进程的按键注入）
- 点「开始演奏」后自动激活已在运行的迷你世界窗口（保证游戏有声音），并把自己最小化到后台
- Esc 全局停止

### 手机端（`android/`）
- 无障碍服务 `PianoService`：`dispatchGesture` 注入点击，多指手势实现和弦同时按下
- 悬浮窗标定 `CalibOverlay`：在游戏画面上叠加 21 个圈，拖动对齐琴键后保存
- 悬浮控制条 `ControlBar`：开始演奏后主界面退到后台，悬浮条上 ▶ 播放 / ■ 停止 / ✕ 返回，显示进度
- 曲谱支持 `.mid` / `.json`；速度、每音占比、倒计时、网格参数可在界面微调

---

## 目录结构

```
.
├── windows/                     # 电脑端源码（Python 3.10+）
│   ├── MiniWorldPiano.py
│   ├── bg_pc.jpg                # 窗口背景素材
│   ├── icon_256.png / pc_icon.ico
│   └── requirements.txt
├── android/                     # 手机端源码（纯 Java，无 Android Studio 工程，脚本化构建）
│   ├── AndroidManifest.xml
│   ├── src/com/mnw/piano/*.java
│   ├── res/                     # 图标/背景/字符串/无障碍配置
│   └── build.ps1                # Windows 下命令行构建脚本（需自备 keystore）
├── samples/                     # 示例曲谱
├── docs/使用说明.md
├── LICENSE
└── .gitignore
```

---

## 下载与使用

- **成品下载**：见仓库右侧 **Releases** 页面（`.exe` 与 `.apk` 作为 Release Assets 提供，不提交进 git 源码）。
- 使用步骤详见 [`docs/使用说明.md`](docs/使用说明.md)。

### 电脑端从源码运行 / 打包
```powershell
python -m pip install -r windows/requirements.txt
python windows/MiniWorldPiano.py

# 打包单文件 exe
pyinstaller --noconfirm --onefile --windowed `
  --name "蕾米埃尔の迷你世界自动弹奏工具" `
  --icon windows/pc_icon.ico `
  --add-data "windows/bg_pc.jpg;." --add-data "windows/icon_256.png;." `
  windows/MiniWorldPiano.py
```
> 需要 Windows 10/11 + Python 3.10+（依赖 Pillow、PyInstaller）。运行 exe 时系统会弹出 UAC 提权确认。

### 手机端从源码打包 APK
`android/build.ps1` 使用 Android SDK build-tools（aapt2 / d8 / zipalign / apksigner，建议 36.0.0）与 JDK 17+ 命令行构建。**签名密钥请自己生成并用环境变量传入，不要提交到仓库：**

```powershell
keytool -genkeypair -keystore my.keystore -alias mykey -keyalg RSA -keysize 2048 -validity 10000
$env:KEYSTORE_PATH = "my.keystore"; $env:KEYSTORE_PASS = "你的口令"; $env:KEY_ALIAS = "mykey"
powershell -ExecutionPolicy Bypass -File android/build.ps1
```
安装后需在系统设置中开启：**无障碍服务** 与 **显示在其他应用上层（悬浮窗）** 权限。

---

## 许可证

- 代码：[MIT License](LICENSE)
- 美术素材：版权归原作者 / 原作方所有，不在 MIT 许可范围内。