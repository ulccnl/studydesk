# 踩坑与经验 · Lessons

这份文档是把这个项目做出来时真正踩过的东西 —— 设备怪、WebView 老、没有 Gradle、没有语音引擎。
如果你也在做「旧安卓平板 → 儿童学习机」，大概率会用得上。

设备：**H100MAX**（2021 前后的小厂学习机）· Android 11 · MT6771 · 6 GB RAM · 1200×1920@320dpi
运行时：**WebView 83.0.4103.120**，没有 Google 服务，没有语音识别服务，没有 TTS 引擎。

---

## 1. 目标与边界

- **不刷机、不 root、不动系统分区**。所有改动都可回滚：`pm uninstall --user 0` ↔ `pm install-existing --user 0`。
- 不做 Device Owner（`dpm set-device-owner` 需要恢复出厂：0 账号 0 用户 0 device admin）——这里只要「软 kiosk」：
  自己的程序当 HOME + 全屏 + 吞返回键 + 关锁屏。
- 「只装豆包」：把厂商学习套件、应用商店、测试包、电话栈全部 `pm uninstall --user 0`，第三方只剩
  `ai.doubao.desk`（学习桌）、`com.aitutor.hippo`（豆包爱学）、`com.chinastudyfree.app`（聪聪学堂）；
  后来又装了 `com.antgroup.leopard.android`（灵光，改包横屏版，见 §10.3）。

## 2. 无 Gradle 手工打包

只有 1 个 Activity + assets，用 SDK 自带工具链就够：

```
aapt2 compile --dir res -o res.zip
aapt2 link -o base.apk --manifest AndroidManifest.xml -A assets -I android.jar res.zip
javac --release 11 -parameters -classpath android.jar -d classes $(find src -name '*.java')
d8 --lib android.jar --min-api 24 --output dex $(find classes -name '*.class')
zip -j unsigned.apk classes.dex → zipalign -f 4 → apksigner sign --ks …
```

坑：

- **`d8` 报 `NullPointerException: Cannot invoke "String.length()" because <parameter1> is null`**
  → javac 给内部类的合成参数（`this$0`）写出的 `MethodParameters` 没有名字。**javac 加 `-parameters`** 就好。
- 签名 keystore 放工程里复用，否则签名变了不能覆盖安装（`adb install -r` 失败）。
- 用 Python 改 build.sh 时**先把文件读进变量再写**：
  `open(p,'w').write(open(p).read().replace(...))` 会先把文件截断 → 读到空串 → 写回 0 字节，
  然后 build「静默成功、没有产物」。（这个坑我踩了两次。）
- `aapt2 link -A assets` 要求 assets 目录存在；没有 res 时不用管 R.java，但一旦有 `res/xml/*.xml`（无障碍配置）
  就必须先 `aapt2 compile`。

## 3. WebView 83 / Chrome 83 兼容

内核是 2020 年 4 月的 Chrome 83。写现代前端会一点一点炸，逐类补：

| 特性 | 后果 | 修法 |
|---|---|---|
| CSS `inset:0`（Chrome 87+） | 容器塌成 0×0，整页空白 | 全量换 `top/right/bottom/left` |
| flex `gap`（Chrome 84+） | 间距消失 | `.x > * + * { margin-left: … }` |
| `:is() / :has() / aspect-ratio` | 被忽略 | 不用 |
| `Array/String.prototype.at` `Object.hasOwn` `String.prototype.replaceAll` `findLast` `structuredClone` `WeakRef` `Element.replaceChildren` `getAnimations` | 首屏白 / 某功能点不动 | 写 polyfill；**Worker 里不会加载主线程的 polyfill**，要单独 import（我们放在 `pdfCompatibility.js`） |
| `??=` `||=` `&&=`（Chrome 85+） | 语法错误 → 整段 IIFE 不执行（页面画出来了但点不动） | esbuild `target:'chrome83'` 后处理 |

- **Canvas `roundRect` 没有**（Chrome 99+）→ 自己画。
- 旧 WebView 里 **`window.innerWidth` 有时返回物理像素（1920）而不是 CSS 像素（960）** → 布局尺寸一律读
  `document.documentElement.clientWidth`。
- **tap 只派发 pointerdown/pointerup 不派发 click**（偶发）→ 写一个「pointerup 后 16px 内、300ms 内没有 click 就手动 dispatch」的 polyfill。
- **`Page.addScriptToEvaluateOnNewDocument` 只作用于顶层 frame**，iframe 不执行 → 要改的东西必须进源码重打包。
- 本地 http 伺服走 `adb reverse` + iframe 会被 targetSdk 30 的明文策略拦 → 只能「build → install → reboot → CDP 验」。

## 4. 性能：CPU，不是内存

用户报「整个程序好慢」，第一反应是内存。**不是**：6 GB 里 `MemAvailable` 常 3.5–4 GB。

真的凶手：

### 4.1 任何一条无限 CSS 动画 ≈ 烧掉一个核
这台机的 WebView 是软件光栅，**一个元素在动 = 整页 60 fps 重绘**。
实测：mascot 的 `bob/sway/breathe/blink` + 5 个 `doodle float` → desk 124 % + WebView 94 % + surfaceflinger 56 %。
`will-change:transform` **没用**；`filter:blur()` 很贵（换 `radial-gradient`）；5 个装饰小 `doodle` 自己就占 ~25 %。

解决：**删掉所有 `animation:`，改成 6 fps 的 JS tick** —— `setInterval(tick, 170)` 里用 `Math.sin` 算
`translateY / rotate / scale`，随机眨眼；页被 `.page.on` 盖住时直接 return。空闲 CPU 从 ~124 % 掉到 ~25 %。

> 测法：`adb shell "top -b -n 2 -d 2 -m 3"` —— **一定要看第二个样本**，`-n 1` 的 `%CPU` 是进程启动以来的均值，会骗人。

### 4.2 iframe 被 `display:none` 盖住后 rAF 照跑
WebView 里 `display:none` 不会让 iframe 的 `document.visibilityState` 变 `hidden`：
- 关掉「活页课本」后，three.js 的渲染循环还在 60 fps 跑（90–150 % CPU）。
  修法：桌面 `closePages()` `postMessage({lbPause:true})` → livebook 的 `Stage` 加 `pause()/resume()`（`if (this._paused) return;`，resume 里重新 `requestAnimationFrame`）。
  **监听要挂在两个地方**：`src/main.js`（书里）和 `src/home/Home.js`（书架首页）—— 重启后你先看到的是书架，只挂前者没用。
- `<video>` 同理：关掉短片页后声音还在放。给短片页加 `message` 监听 `filmPause` → `document.querySelectorAll('video,audio').forEach(x=>x.pause())`。

### 4.3 其它
- WebView 的 `setLayerType(LAYER_TYPE_SOFTWARE)`：调试时加的，忘了删 → 每帧软件渲染烧 CPU。
- 后台进程：应用宝、原厂学习套件（147 %）…… `pm uninstall --user 0` 清掉。

## 5. 内嵌 web 项目：虚拟域名

WebView 的 `file://` 下 SPA 的 pushState 路由会乱（深层路径 404）。做法：

```java
// shouldInterceptRequest
if ("livebook.local".equals(host))  return assetResponse("livebook",  path);
if ("companion.local".equals(host)) return assetResponse("companion", path);
```

- 没有扩展名的路径 → 回落 `index.html`（要显式给 `text/html`，不然 SPA 不认）。
- `https://<name>.local/` 的这些 host 不走网络、不弹证书警告（WebResourceResponse 直接接管）。
- livebook 的离线「单文件构建」因为缺版权素材跑不起来 → 走普通 vite build，整份 dist 塞 assets。
- **别裁 dist 里 app 内部还能点到的目录**（我们把 `scroll/` 裁了 → 「山河人间」整页 404 黑屏，最后全量恢复）。
- vite 的 `build.target` 管不到 prebuilt 的 classic script（three.js / reader-*.js）→ 另挂 esbuild `target:'chrome83'` 后处理 + 注入 polyfill。

## 6. 「导入 PDF」：pdfjs-dist 要钉 4.x

- 点「导入 PDF」没反应 → **WebView 不会自己弹文件选择器**：`WebChromeClient.onShowFileChooser` 不重写就静默吞掉。接上 `ACTION_GET_CONTENT` + `onActivityResult`。
- 导入后卡在「正在翻开书本…」→ `pdfjs-dist@6.5` 在 Chrome 83 上，**同一个 document 的第二次 `page.render` 会卡在 `OPS.dependency`（等字体对象永远不 resolve）**。
  修法：`npm i pdfjs-dist@4.10.38 --save-exact`（legacy 路径不变）；`page.render({ canvasContext, canvas, viewport, background:'#fff' })`（v4 只认 `canvasContext`）；
  `tools/copy_pdfjs.mjs` 里 `wasm/iccs` 目录 v4 没有 → 改成「存在才拷」。
- 诊断手法：CDP 里给 `page.render` 计时 + 看 `RenderTask.operatorListIdx` 是否永远停在 1；`commonobjs.has('g_d12_f1')` 永远 false → 就是它。
- 验收判据：`#loader.className === 'done'`、页面上能看到 PDF 文字、`#btn-next` 能翻页。

## 7. 把问题「送进」豆包爱学：deep link + 无障碍

豆包爱学（`com.aitutor.hippo`）**没有任何对外接口**：没有 ACTION_SEND / PROCESS_TEXT，没有带参数的 deep link，没有 exported service。
但有两样东西能用（从 dex strings 里挖 + 真机试出来的）：

1. **deep link 直达「问答」tab**：`snssdk520947://home/main?home_index=2`
2. **无障碍服务**可以填字 + 点发送。

流程（`DeskA11yService`，**实测通过**）：

- `DeskApi.askDoubao(text)` 把文本放进 `static volatile pendingQuery` 并 `startActivity(deeplink)`。
- `onAccessibilityEvent`：`getRootInActiveWindow()` → 找不到 EditText 就点 `com.aitutor.hippo:id/1v`（底部「按住说话」→ 文字模式切换按钮）→ 出现 `…:id/1p`（EditText）→ `performAction(ACTION_SET_TEXT, bundle)` → 600 ms 后找 **`…:id/1t`**（填了字才出现的发送按钮）点一下 → 清空 `pendingQuery`。
- **别点 1v**：字填进去之后 1v 会变成「语音通话」按钮 —— 一点就全屏 `…im.business.call.CallActivity`「正在听…」。
- **改包之后这些 id 会改名**（`1p/1t/1v` → `APKTOOL_RENAMED_0x…`）—— 代码里用候选 id 表，详见 §11.1。
- Manifest：`<service android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE">` + `<meta-data android:name="android.accessibilityservice" android:resource="@xml/a11y_config"/>`（`packageNames=com.aitutor.hippo`，`flagReportViewIds|flagIncludeNotImportantViews`）。
- 开服务：`settings put secure enabled_accessibility_services ai.doubao.desk/ai.doubao.desk.DeskA11yService` + `accessibility_enabled 1`。
  **覆盖安装 APK 后会被系统清空（要再 put 一次），重启不掉**；`dumpsys accessibility | sed -n '/Bound services/,/Enabled/p'` 看有没有绑上。

### WebView 自己的语音识别：别碰
- Chrome 83 WebView 里 `typeof webkitSpeechRecognition === 'function'`，但 `start()` → `err:not-allowed`。
- 加了 `RECORD_AUDIO` 权限 + `onPermissionRequest` 里 `request.grant(...)` 之后 → **整个 WebView 白屏卡死**（title 空、CDP 无响应，只能 force-stop）。
- 这台机也没有系统的 `RecognitionService` / `TextToSpeechService`（`pm query-services` 全空）。
- 所以麦克风按钮 = 「打开豆包爱学的问答页，用它的按住说话」。

## 8. 清系统包：`pm uninstall --user 0`

无 root 也能卸系统 App（返回 `Success`，包从 `pm list packages` 消失；`pm install-existing --user 0 <pkg>` 一条命令复原）。
H100MAX 实测 217 → 115 包：厂商学习套件（`com.qi.*` / `com.wyt.*` / `air.wyt.*`）、应用商店（卸了装不了游戏）、测试/工厂包、无 SIM 的整套电话栈、AOSP 小件。

**卸完必须重启 + `logcat -d -t 1000 | grep -c FATAL`**：有两个「看似无用实则被依赖」的 provider 会让别的 App 崩循环 ——
- 卸 `com.android.providers.contacts` → 蓝牙 pbap 服务崩溃循环
- 卸 `com.android.providers.userdictionary` → 输入法启动即崩

把那 6 个装回去就好：`providers.{contacts,userdictionary,telephony,blockednumber,calendar}` + `com.android.contacts`。
保留：webview / documentsui（导入 PDF 用）/ 输入法 / settings / media provider / launcher3 / externalstorage。

其他：`locksettings set-disabled true`（免锁屏，重启验证过）；`settings put global animator_duration_scale 0.5`。

## 9. 调试手法

- **真机 WebView CDP**：`WebView.setWebContentsDebuggingEnabled(true)` → `adb shell cat /proc/net/unix | grep webview_devtools_remote`
  → 取 `@` 后面的名字 → `adb forward tcp:9222 localabstract:<名字>` → `curl 127.0.0.1:9222/json`。
  每次重启 pid 变 socket 名变；**forward 时别带 @**。
- **跨源 iframe**（livebook / companion）：顶层 `Runtime.evaluate` 看不到 iframe；要 `Runtime.enable` 收 `Runtime.executionContextCreated`，
  按 `origin` 找 contextId 再求值；reload 后 contextId 会变。
- **装完 APK 要 `adb reboot`**，否则 `sandboxed_process0` 起不来，WebView 白屏（`am force-stop` 多了也会）。
- **`uiautomator dump`** 读界面（比视觉模型靠谱）：`adb shell uiautomator dump /sdcard/ui.xml` → `xmllint`/Python 解析 text+bounds → `input tap`。
- **`input text` 不支持中文** → 测中文用 CDP / 无障碍。
- `adb logcat -d -t 200 | grep Desk` 看壳里打的 log；`adb logcat -c` 在这台机报权限错，别用。


## 10. 方向：学习桌竖屏 + 豆包爱学 / 灵光 横屏

「学习桌原来只能横屏、豆包爱学 / 灵光 只能竖屏，屏幕老在翻」。结论：**自己的桌面加竖屏版式；别人的 App 改 manifest 重签。**

### 10.1 先试系统旋钮（最后证明是死路，但要知道）

`wm help` 里有的旋钮：

- `wm set-fix-to-user-rotation enabled` + `wm set-user-rotation lock 1` → 整机锁横屏。
  竖屏应用会被系统放进 **SizeCompatMode**：画面缩成 ~630px 宽的一条竖条居中、两侧黑。
  - 系统右下角会出 96×96 的 `SizeCompatModeActivityController` 圆图标，弹「点按即可重启此应用并进入全屏模式」。
    **点了只是重启 Activity**（window id 变了），重启后 `dumpsys window` 里 `Requested w=1200 h=1920` 照旧、仍是窄条；点弹窗文字也不动作 → 别在这上面耗。
  - 看这类系统浮窗：`uiautomator dump` 看不到 → `dumpsys window windows | grep -A15 'PopupWindow\|SizeCompat' | grep -E 'mFrame=|Requested'` 拿 `mFrame=[x0,y0][x1,y1]` 再 `input tap`。
- `wm set-user-rotation lock 0` → 1440×900 的桌面被等比缩到 600 宽、只有 375 高的一条 → 不能用。
- ⚠️ 试完**务必复原**：`wm set-fix-to-user-rotation disabled; wm set-user-rotation free; settings put system accelerometer_rotation 1`。
  留着等于**整机方向锁死、转平板屏幕不转** —— 用户会报「不能转」，先查这三项再说别的。

### 10.2 学习桌：加一套竖屏版式

`@media (orientation: portrait)`：

- `#stage{width:900px;height:1440px}`；`fit()` 按 `h > w` 选基准尺寸（横 1440×900 / 竖 900×1440），`scale = min(w/bw, h/bh)`（600×960 CSS 时正好 0.667，字号观感一致）。尺寸读 `document.documentElement.clientWidth/clientHeight`。
- 重排：`.hero{left:0;right:0;top:100px;bottom:250px;height:auto}`、`.mascot{left:50%;margin-left:-183px;bottom:0}`（**别用 transform 居中**，JS tick 每帧写 `style.transform` 会覆盖）、`.bubble{left:44px;right:44px;width:auto;min-height:0}` + `.bubble::before{display:none}`、`.dock`/`.shelf` 的 left/right 收到 30px、`.shelf .item{display:none}`、`.doodle{display:none}`。
- 各页：`.grid` 7 列→4 列（`grid-auto-rows:164px`，占位补到 20 → 4×5）；`.listenwrap` 两列→一行；`.pgrid`、`.mewrap` 两列→单列。
- Manifest：`DeskActivity` 用 `screenOrientation="unspecified"`（跟随系统旋转锁；**别用 `sensor`**，它无视用户旋转锁、也没法用 setting 测）；`configChanges` 已有 `orientation|screenSize` → 转屏不重建 Activity，`resize` 里 `fit()` 重算就行。
- 内嵌 iframe 也过一遍：livebook 响应式（竖屏 828×1314 正常）；「光的另一端」按横屏设计，竖屏会挤。
- 测法：`settings put system accelerometer_rotation 0; settings put system user_rotation 0|1` 强制竖/横屏截图；**测完把 accelerometer_rotation 设回 1**。

### 10.3 让别人的 App 横屏：改 manifest 重签

豆包爱学 39 个 Activity 写死 portrait（34 处 `portrait` + 5 处 `behind`）；灵光 324 个 screenOrientation 里 **308 处 `portrait`**。
运行时改不了 → **apktool 解包 → `portrait` 改 `sensor` → 重建 → zipalign → 自己签名 → 卸载重装**。

```bash
apktool d app.apk -o dec -f -j 4        # apktool 3.x（没有 --use-aapt2）
# 改 dec/AndroidManifest.xml：portrait → sensor
apktool b dec -o patched.apk -j 4
zipalign -f 4 patched.apk aligned.apk
apksigner sign --ks studydesk.keystore --ks-key-alias desk --out final.apk aligned.apk
adb uninstall <pkg> && adb install final.apk
```

| App | 版本 | 改动 | 备注 |
|---|---|---|---|
| 豆包爱学 `com.aitutor.hippo` | 5.1.2 | 34 处 portrait → sensor | 要先删 8 个 layout 里空的 `xmlns:fresco=""`，否则 aapt2 报 `must not undeclare prefix` 整包失败 |
| 灵光 `com.antgroup.leopard.android` | 2.3.0.8000（267 MB） | 308 处 portrait → sensor（4 behind / 6 landscape / 4 sensorLandscape / 2 unspecified 不动） | `apktool b` 直接过；装后即 1920×1200 |

- 效果：登录页/首页全屏 1920×1200（`dumpsys window` 里 `Requested w=1920 h=1200`，不是 SizeCompat 的 630 窄条）。
- 代价：**签名变了 → 必须卸载重装**：登录态、聊天记录、收藏全清。以后应用商店的更新会失败（一更新就回原厂签名 → 横屏丢失，得重 patch）。
- **原包留着**（`hippo-5.1.2-original.apk` / `lingguang.apk`）：不满意随时卸载回装（回装 = 竖屏）。
- `sensor` 的副作用：**显示方向跟物理传感器**，系统旋转锁 / `wm set-user-rotation` 对它无效 → 想验只能真转平板本身。
- 「是不是最新版」：`aapt2 dump badging app.apk | head -3` 拿 versionName，对照小米应用商店页 `app.xiaomi.com/details?id=<pkg>` 的「版本号 / 更新时间」（灵光页：2.3.0.8000，2026-12-21，267.10M）。

## 11. 改包之后的三个坑

### 11.1 apktool 重建把控件 id 改了名 → 无障碍按 id 找控件失灵

- 原版（豆包爱学 5.1.2）：输入框 `1p`、填字后 `1t`（发送）、空输入时右下 `1v`（切键盘 / 语音通话）。
- 重签版：输入框 `APKTOOL_RENAMED_0x7f0b047b`；空输入时右下 `0x7f0b0481`（点它切文字输入）；
  敲了字之后**同一个位置按钮的 id 变成 `0x7f0b047f`**（发送）。
- 修法：`DeskA11yService` 改为**候选 id 表**（`TOGGLE_IDS` / `SEND_IDS` + `findAnyById()`，原版 / 重签版两套都认）；输入框本来有「找任意可编辑控件」（`findEditableRec`）兜底，不靠 id。
- 测法：`uiautomator dump` → 解析 `resource-id` + `bounds` → 点 `0x7f0b0481` 切文字 → dump 里出现 `EditText`（记 id）→ `input text "1+1"` → 再 dump：同位置 ImageView 换了 id（那个就是发送）。
- 复验全链路：CDP `window.desk.askDoubao('7+8等于几')` → `logcat -s DeskA11y` 见 `setText ok=true` / `clicked send` → 豆包答「7+8=15」。

### 11.2 errorCode=22 非法应用 —— 是短时风控，不是「重签就永久拒」

- 现象：点「获取验证码」→ `AccountServiceImpl: getMobileCode onError errorCode=22 errorMsg=非法应用`。
- 关键对照：**原厂签名的原包装回去、同一时段照样 22** → 与签名无关；**过 20–30 分钟再点就收到码、登录成功**（重签包同样登进去了）。
- 建议：报 22 别连点，等 20–30 分钟（或换网络）再试一次。
- `抖音一键登录` 要有抖音 App：没装 → `OpenSettingsManager` 空指针，直接弹回登录页 → 只能手机号登录。

### 11.3 改完要过的验收（改包 / 学习桌共用）

1. `dumpsys window | grep mCurrentFocus` —— 在哪个 Activity；
2. `dumpsys window windows | grep -A14 'Activity' | grep Requested` —— 是 `w=1920 h=1200` 而不是 `1200×1920`；
3. `uiautomator dump` —— 控件 id 有没有被改名（a11y 用）；
4. 全链路：桌面提问 → 豆包爱学答出来（§11.1 的 CDP 验法）；
5. 覆盖安装 / 改包重装后重设无障碍：`settings put secure enabled_accessibility_services ai.doubao.desk/ai.doubao.desk.DeskA11yService`（覆盖安装会被清掉，重启不掉）。

## 12. 没做完的

- **在桌面主页里直接问答（不跳豆包爱学）**：技术可行（WebView 里 fetch 或 JS 桥 `HttpURLConnection` 调 chat completions），
  但需要一把长期可用的模型 API key；免费匿名网关（Kilo / OpenCode Zen）都挂了或需 token。
- **主页语音提问**：这台机器没有 ASR/TTS 引擎。要么塞离线模型（Vosk / sherpa-onnx 中文 ~40–50 MB），要么走云端 ASR API。
- **完整版 Companion-Space**：是 FastAPI + SQLite 本地服务，塞不进 WebView；只能电脑起服务、平板局域网访问。
- **灵光**：已装改包横屏版（2.3.0.8000），**还差家长支付宝 / 手机号登录**（首次要过「欢迎使用 灵光」协议）；登录后横屏主界面的实际版式还没验。

## 13. 高拍仪 → 豆包：走「实时通话 + 共享屏幕」（2026-12）

豆包爱学（`com.aitutor.hippo`）的通话只有语音、**没有屏幕共享**；要让纸上的题「给豆包看」，走豆包主 App（`com.larus.nova` 16.3.0）的 `RealtimeCallActivity`：

1. 豆包聊天页右上角 📞（1200×1920 下 x≈1050, y≈95）→ `com.larus.nova/com.larus.voicecall.impl.ui.RealtimeCallActivity`
2. 底部 4 个圆钮（y≈1674）：麦克风 x=302 · **共享屏幕 x=500** · 摄像头 x=698 · 挂断 x=896
3. 共享屏幕 → `com.android.systemui/.media.MediaProjectionPermissionActivity` →「立即开始」(≈1043,1091)
4. `dumpsys media_projection` 出现 `(com.larus.nova, uid=10181): TYPE_SCREEN_CAPTURE` = 在共享
5. HOME → `am start -n com.czur.czurcam/.MainActivity` → CZUR Cam+ 预览；共享不断
6. 对着平板说话（本机用 `say -v Tingting`）→ 豆包看着共享画面答（实测读出纸上第一列最上面的「主席」）
7. 回豆包：**只能用 `monkey -p com.larus.nova -c android.intent.category.LAUNCHER 1`**（= 点桌面「豆包」格子）；`am start -n com.larus.nova/com.larus.home.impl.MainActivity` 会挂断通话、共享变 null

坑：

- **别点错电话**：豆包爱学里的电话进 `com.aitutor.hippo/...call.CallActivity`（口语陪练 / 成语接龙 / 心情树洞 / 夸夸我），不是豆包的通话。认准 `dumpsys activity activities | grep mResumedActivity`。
- 共享 **~3 分钟会被系统回收**：logcat `VirtualDisplayAdapter: Virtual display device released because media projection stopped`，随后 `RealtimeCallActivity` 消失 → 重来一遍（打电话 → 共享屏幕）即可。
- 共享断了 `dumpsys media_projection` 变 `null`。

### 13.1 未成年人模式 = 这条路线直接作废（豆包 16.3.0）

- 未成年人模式**开着**时 `RealtimeCallActivity` 只剩 **麦克风 + 挂断(X)**：共享屏幕 / 摄像头 两个钮没了，顶部「选择情景」也没了。
- 用家长密码退出后 4 个钮 + 「选择情景」都回来 → 16.3.0 里**未成年人模式 与 高拍仪+共享屏幕 互斥**。未成年人模式页只有 3 个开关（回答展示相关视频 / 浏览第三方网页 / AI 创作），没有能放开屏幕共享的项。
- 开未成年人模式要一次走完：设置 → 未成年人模式 → 总开关 → 勾选同意《未成年人使用须知》→ 输 4 位密码 → 再输一遍确认 → **「添加紧急联系人」姓名+手机号必填** → 确认添加。**中途点 × 会把已设的密码一起作废**（回到未开启）。
- 状态怎么看：设置列表里那行右侧显示 `已开启＞` 才是开着（关着只有箭头）。
- 关：点总开关 → 输家长密码 → 一次退出。

### 13.2 拓展坞（USB-C hub）：一条总线只有一个 host

- 坞的上行插 **Mac**：Mac 的 `ioreg -p IOUSB` / `system_profiler SPUSBHostDataType` 里会同时看到 `CZUR Fancy`（0x1e4f:0xf18a）和 `H100MAX` 在同一个 Hub 下 → Mac 是 host，平板 `data_role=device`、`host_connected=false`。高拍仪灯亮也只是被电脑供电 + 枚举，平板看不到它。
- 坞上行插 **平板**：`data_role=host, current_mode=dfp, power_role=source, host_connected=true` —— 当上 host 了；但 `num_connects=0`、`/sys/bus/usb/devices` 只有 `usb1/usb2`（没有 `1-1`）→ **一个设备也没枚举**。再往坞的 PD 口插充电器 → 口变 `current_mode=none, power_role=no-power, data_role=no-data`（掉线）。
- **OTG 转接头直插才稳**：`data_role=host` + `num_connects=1` + `host_manager.devices` 出现 `vendor_id=7759, product_id=61834, manufacturer_name=CZUR Fancy`，`/sys/bus/usb/devices` 见 `1-1.3`。
- 看设备树：`dumpsys usb | sed -n '/host_manager/,/port_manager/p'`；看角色：`dumpsys usb | grep -E 'data_role|host_connected|current_mode'`。
- 平板当 host 后 USB adb 没了、只剩 Wi-Fi adb；**`adb tcpip 5555` 重启就掉**（`service.adb.tcp.port` 变空）→ 用 USB adb 连上再 `adb tcpip 5555`。

### 13.3 家长 PIN 迁移 + 重装副作用（3.6.1 / 59）

- 原生 PIN 在 `SharedPreferences("parent_gate")`：`salt` + `hash = sha256(salt + ':' + pin)`。**老版本把旧 PIN 写进过 hash** → 只改页面里的 `var pin` 没用（`NATIVE.checkPin()` 走原生）。
- 迁法：`DeskActivity.onCreate` 用 `pin_ver` 标记一次性 `gate.set(DEFAULT_PIN)`（`pin_ver<2` 才跑）。验收（CDP 求值，`tools/cdp_eval.mjs`）：`desk.pinIsSet()==true`、`desk.checkPin('<新PIN>')==true`、`desk.checkPin('<旧PIN>')==false`。
- 页面上那行「原型演示密码：…」删掉；`var pin` 演示值别等于真 PIN（模板里用 `0000`）。
- 覆盖安装（`adb install -r`）之后：① 无障碍服务被系统清掉 → 重跑 README「装到设备上」第 3 步；② 首次拉起 WebView 可能**整屏白** → `am force-stop ai.doubao.desk` 再 `am start -n ai.doubao.desk/.DeskActivity`；还是白屏就别再反复 force-stop，直接 `adb reboot`（重启后一次就好）。

## 14. 豆包 16.3.0 横屏适配 + 学习桌「旋转后变 2 倍大」（2026-12）

### 14.1 豆包为什么不能跟随屏幕旋转

- 豆包 16.3.0（`com.larus.nova`，16030040）的 manifest：**581 处 `screenOrientation="behind"` + 116 处 `portrait`**（另有 locked 56 / landscape 12 / reverseLandscape 5 等）。
- 它还带一套「Pad 识别」：`hv8.d.a()` = `enablePadAdapter`（服务端 PadConfig）&& 非插件 && `hv8.l.a()`（`isPadDevice` 服务端值，或 `Build.MODEL` 在 `hv8.k` 的白名单里）。**本机 H100MAX 不在白名单 → isPad=false** → 在 76 个 Activity 的 `onConfigurationChanged` 里走「手机重置页面」分支：`setRequestedOrientation(1)` **强制锁回竖屏**。横屏时系统只能把它 letterbox 成 375dp 宽的竖条（`CurrentConfiguration w375dp h528dp port`，bounds `585–1335`）。
- 用 `cmd window set-fix-to-user-rotation enabled` + `user_rotation 1` 能转屏，但豆包仍是居中的竖条 card（因为 app 侧还在请求 portrait）。

**改包（apktool，同 豆包爱学/灵光 的路子）**：

1. `apktool d doubao.apk -o dec -f -j 4`（422 MB 包，解码 ~1 分钟）
2. `AndroidManifest.xml` 里把 `android:screenOrientation="behind"`、`="portrait"` 全换成 `"sensor"`（697 处）
3. `smali_classes24/hv8/d.smali` 的 `a()Z`（`.prologue` 之后）插 `const/4 v0, 0x1` + `return v0` → 恒 true，跳过所有「锁竖屏」分支
4. `apktool b dec -o out.apk -j 4`（~4 分钟）→ `zipalign -f 4` → `apksigner sign --ks studydesk.keystore …`
5. **卸载原版 → 装改版**（签名变，登录态/数据清空，要真人重新登录）。版本号仍是 16.3.0 / 16030040。
6. 验：横屏 `CurrentConfiguration` 变 `w960dp h528dp lrg land`、bounds `(0,0)-(1920,1200)`（不再 letterbox）；`settings put system user_rotation 0/1` 来回切截图 1200×1920 ↔ 1920×1200。收尾 `settings put system accelerometer_rotation 1`、`cmd window set-fix-to-user-rotation disabled`。
7. 副作用：应用商店一更新就回原厂 → 横屏又没，要重打。

### 14.2 学习桌「主页不对称」= WebView 旋转后 2× zoom（不是布局坏了）

- 现象：横竖切换后主页只见左上 1/4、右边大片空白。**先量 `visualViewport.scale`**：`vvScale=2, vvw=480`（屏 960 css），而 `#stage`/`.bubble` 的 `getBoundingClientRect` 都是满屏、`transform` 也对 → CSS 无罪。
- 来源：WebView 83 旋转（或 `location.reload()`）之后页面缩放停在 2×；`window.innerWidth` 还会从 960 跳到 1920（Chrome 61+ 里 innerWidth 不随 zoom 变，要看 `visualViewport`）。壳的 `setSupportZoom` 默认 true → 双击/双指也能放大。
- **修法（真机验过）**：
  1. viewport meta 加 `maximum-scale=1,minimum-scale=1,user-scalable=no` —— 关键，直接把旋转后的 2× zoom 夹掉；
  2. 壳里 `s.setSupportZoom(false); s.setBuiltInZoomControls(false); s.setDisplayZoomControls(false)`；
  3. `fit()` 兜底：`if (vv.scale≠1) { w=vv.width; h=vv.height; }`，并监听 `visualViewport.resize`。
- 验：`user_rotation` 来回切 → `vvScale` 恒 1、`vvwidth==innerWidth==clientWidth`（600 竖 / 960 横），横竖截图都满屏；双击（连点两次同点）后 `vvScale` 仍 1。
- 覆盖安装后 WebView 的 `sandboxed_process0` 可能起不来 → 白屏、CDP 超时 → `adb reboot` 恢复；`adb reboot` 会清 `service.adb.tcp.port`（Wi-Fi adb 掉）→ 平板要插 USB 一次再 `adb tcpip 5555`。
- 读屏上中文与坐标：这台 Mac 没有 tesseract → 用 macOS 自带 Vision：`tools/ocr.swift`（`swift tools/ocr.swift shot.png`），每行输出 `x0,y0-x1,y1 center=cx,cy | 文字`，中心点直接喂 `input tap`（设备 dpr=2：CSS 坐标 ×2 = 像素）。比问多模态模型准（它会把豆包页面认成微信 / 通义）。
