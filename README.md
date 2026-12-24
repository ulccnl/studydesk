# 学习桌 · StudyDesk

把一台闲置的 Android 学习平板，改造成**只装着豆包的学习机**：
一个 WebView 壳 + 一张 HTML 桌面，装成系统 HOME 之后开机直接进这张桌，孩子所有的事都在这一页发生。

> 实机：H100MAX（Android 11 / 6 GB / 1200×1920 / **WebView 83**），包名 `ai.doubao.desk`，最终版 `3.4.7 (54)`。

![学习桌首页](docs/screenshots/desk-home.png)

## 是什么

- **唯一的 HOME**：全屏、粘性沉浸、吞掉返回键、关掉锁屏，重启直接进这张桌
- **横竖都行**：同一个桌面有两套版式 —— 横屏 1440×900 / 竖屏 900×1440（`@media (orientation: portrait)`），方向跟随系统（`screenOrientation=unspecified`）
- **小豆（AI 搭子）**：会眨眼 / 东张西望 / 点头的豆子吉祥物（**6 fps 的 JS 动效**，因为这台机器上 CSS 动画会烧掉一个核）
- **提问框**：把问题交给「豆包爱学」的 **问答** 页 —— deep link 直达 tab + 无障碍服务自动填字、点发送（不用家长手动切 App）
- **我的应用**：16 格白名单（活页课本 / 光的另一端 / 聪聪学堂 / 豆包爱学 / 听一听 / 相机 / 相册 / 录音机 / 计算器 / 时钟 / 画板 / 词典 / 备忘录 / 浏览器 / 设置 / 高拍仪）
- **活页课本**：内嵌 [livebook](https://github.com/derekfuture/livebook)（3D 活页 + 长卷），虚拟域名 `https://livebook.local/`，**关页即暂停渲染**
- **光的另一端**：内嵌 Companion-Space 的教学短片页，虚拟域名 `https://companion.local/`，**关页即暂停视频**
- **听一听**：故事 / 轻音乐，每天 15 分钟额度
- **灵光工坊**：每天 2 小时的「探究时段」→ 点开灵光（`com.antgroup.leopard.android`，改包横屏版；家长支付宝登录）
- **家长中心**：右上角一粒小圆点 → 家长 PIN（壳里 `ParentGate`：加盐 SHA-256、错 5 次锁 30 秒）→ 用量 / 时间配额 / 白名单开关
- **个人中心**：三个孩子档案 / 好奇第 N 天 / 这一周柱状 / 好奇心手账

## 为什么是这些奇奇怪怪的决定

这台机器的 WebView 是 **Chrome 83**、CPU 是 MT6771、没有任何语音识别 / TTS 引擎。
所以这份代码里有很多「看着奇怪但踩过坑才知道」的写法 —— 全部整理在 **[docs/lessons.md](docs/lessons.md)**，包括：

- 为什么小土豆的动画是 `setInterval(170)` 而不是 CSS `animation`（CSS 动画 = 烧一个核）
- 为什么关掉 iframe 页面时还要 `postMessage({lbPause:true})`（`display:none` 不会让 `visibilityState` 变 hidden）
- 为什么 `pdfjs-dist` 钉在 `4.10.38`（6.5 在 Chrome 83 上遇到带字体的 PDF 会卡死）
- 为什么麦克风按钮是「跳去豆包爱学按住说话」而不是 Web Speech API（它会把这台机器的 WebView 卡成白屏）
- 无障碍桥为什么点 `1t` 不点 `1v`（1v 是「语音通话」，一点就全屏打电话）
- 为什么豆包爱学 / 灵光 要自己改包重签（manifest 308 处 `portrait` → `sensor`，见 lessons §10.3）——代价是清登录态、`errorCode=22 非法应用` 只是短时风控（§11.2）
- 为什么无障碍要认两套 id（改包后 apktool 把 `1p/1t/1v` 改名成 `APKTOOL_RENAMED_0x…`，§11.1）
- 为什么「高拍仪 → 豆包」要走实时通话 + 共享屏幕、未成年人模式一开这条路就废、拓展坞为什么白搭（§13）

## 目录

```
android/                      Android 壳（纯 Java，无 Gradle）
  AndroidManifest.xml
  studydesk.keystore          示例签名（口令 desk1234，正式发布请自签）
  app/src/main/java/ai/doubao/desk/
    DeskActivity.java          WebView 壳：虚拟域名 / 文件选择 / 权限 / JS 桥
    CardRouter.java            能力卡路由（openPackage / openSystemHome / …）
    ParentGate.java            家长 PIN（本地加盐 SHA-256，5 次锁 30s）
    UsageReport.java           今日用量（UsageStats）
    DeskA11yService.java       无障碍服务：把问题填进豆包爱学「问答」并点发送
  app/src/main/res/xml/a11y_config.xml
desk/desk.html                孩子看到的整张桌面（单文件 HTML/CSS/JS）
build.sh                      手工打包：aapt2 → javac → d8 → zipalign → apksigner
tools/cdp_eval.mjs            真机 WebView 远程求值（adb forward 9222 后使用）
tools/ocr.swift               截图取字（macOS Vision，输出像素框+中心点，可喂 adb input tap）
docs/lessons.md               踩坑与经验（必读）
docs/screenshots/
NOTICE.md                     第三方项目与素材的许可说明
LICENSE                       MIT（仅覆盖本仓库自有代码）
```

## 构建

```bash
# 需要：Android SDK（platforms;android-33、build-tools;34.0.0）+ JDK 17+
export ANDROID_SDK_ROOT=$HOME/android-sdk
export JAVA_HOME=$(/usr/libexec/java_home -v 21)   # 或任何 JDK 17+
bash build.sh                                       # → build/studydesk.apk
adb install -r build/studydesk.apk
```

打包完的 APK 里自带 `desk.html` 和 Java 壳；下面这些**大块素材不在本仓库**（许可/版权原因，见 [NOTICE.md](NOTICE.md)）：

| 放进 `android/app/src/main/assets/` | 来源 |
|---|---|
| `livebook/`（`npm run build` 产物） | [derekfuture/livebook](https://github.com/derekfuture/livebook)（CC BY-NC-SA 4.0） |
| `companion/film/`（`docs/film` 整包） | [Johnson-Durui/Companion-Space](https://github.com/Johnson-Durui/Companion-Space) |
| `listen/*.m4a`、`img/*.png`、`bg-galaxy.jpg` | 自备 |

没有这些素材时，桌面和「我的应用」照常能跑，只是活页课本 / 短片页 / 听一听 会 404。

## 装到设备上（成机步骤）

```bash
adb install -r build/studydesk.apk
adb shell am start -n ai.doubao.desk/.DeskActivity

# 1) 设为默认桌面（也可在系统设置里手动选；本壳同时声明了 HOME intent）
adb shell cmd package set-home-activity ai.doubao.desk/.DeskActivity

# 2) 关锁屏：开机直接进学习桌
adb shell locksettings set-disabled true

# 3) 打开「无障碍」服务（提问框自动填字要用）
adb shell settings put secure enabled_accessibility_services ai.doubao.desk/ai.doubao.desk.DeskA11yService
adb shell settings put secure accessibility_enabled 1

# 4) （可选）给录音权限 —— 目前桌面不自己录音，留给将来
adb shell pm grant ai.doubao.desk android.permission.RECORD_AUDIO
```

> **覆盖安装 APK 之后**，系统会把已启用的无障碍服务清掉 —— 第 3 步要再跑一次（重启不会掉）。


## 安全说明 · 已知边界

这是个给孩子用的本地 kiosk 壳，不是安全产品 —— 下面几条是审查后写明的边界：

- **无 INTERNET 权限**：APK 不申请网络，WebView 只加载 `assets/` 里的页面（`file://android_asset` 与两个虚拟域名 `https://livebook.local` / `https://companion.local`）。
- **家长 PIN**：真机走 `ParentGate.java`（`SharedPreferences("parent_gate")` 里的 salt + `sha256(salt + ':' + pin)`，错 5 次锁 30 秒）；`desk/desk.html` 里的 `var pin` 只是**浏览器预览的演示值**，别设成真 PIN。首次启动 / 老版本升级由 `DeskActivity` 的 `pin_ver` 标记一次性写入 `DEFAULT_PIN`（模板里是占位 `0000`）。
- **导出的 Activity 会接受 `page` extra**：只允许 `assets` 根下的 `xxx.html`（正则白名单，拒绝 `../`、绝对路径）；虚拟域名的 `path` 含 `..` 一律 404。
- **`DeskApi` JS 桥**不做权限校验（页面里能跑 JS 就能调 `openPackage` / `askDoubao` / `checkPin`）—— 所以**只往这个 WebView 里放你信得过的 HTML**。
- `setAllowUniversalAccessFromFileURLs(true)` 是为内嵌 web 项目开的；如果你要往桌面里嵌不受信的远程页面，务必先把这两个开关关掉。
- `WebView.setWebContentsDebuggingEnabled(true)` 是留给调试的（`adb forward` + CDP）；**生产构建建议删掉**（不过能连 adb 的人本来就能做任何事）。
- `android/studydesk.keystore` + `build.sh` 里的口令 `desk1234` 是**示例签名**，正式发布请自签。
- 无障碍服务 `DeskA11yService` 的 `packageNames` 只看了 `com.aitutor.hippo`，且只在 `pendingQuery` 非空（30 秒内有效）时才动手。

## 许可

本仓库自有代码：**MIT**（见 LICENSE）。
不包含任何教材书页 / PDF，也不包含上面表格里的第三方素材。
