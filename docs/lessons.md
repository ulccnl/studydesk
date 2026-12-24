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
  `ai.doubao.desk`（学习桌）、`com.aitutor.hippo`（豆包爱学）、`com.chinastudyfree.app`（聪聪学堂）。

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


## 10. 竖屏：给桌子做第二张脸

冲突：**豆包爱学 39 个 Activity 的 manifest 全部写死 `screenOrientation=1`（portrait）**，改不了它；
而学习桌原来是 `sensorLandscape`。于是从桌面进豆包 → 屏幕翻竖，回桌面 → 翻横，来回折腾。

可用的系统旋钮（`wm help` 里有）：
- `wm set-fix-to-user-rotation enabled` + `wm set-user-rotation lock 1` → 整机锁横屏。
  此时竖屏应用会被系统放进 **SizeCompatMode**：竖屏画面缩成 630px 宽的一条竖条居中，两边黑。能用，但憋屈（还弹过一次「点按即可重启此应用并进入全屏模式」的系统提示）。
- `wm set-user-rotation lock 0`（锁竖屏）→ 我们的 1440×900 桌面被等比缩到 600 宽 → 只有 375 高的一条，不能用。

所以解法是**给桌面加竖屏版式**（`@media (orientation: portrait)`），`screenOrientation` 改 `unspecified` 跟随系统：

- 舞台尺寸：横屏 `1440×900` → 竖屏 `900×1440`；`fit()` 里按 `h > w` 选基准尺寸，`scale = min(w/bw, h/bh)`（600×960 CSS 时正好 0.667，字号观感跟横屏一致）。
- 重排：`.hero` 改成 `top:100px; bottom:250px; height:auto`（气泡在上、小豆居中在下，`margin-left:-183px` 居中且不碰 JS tick 写的 `transform`）；
  `.bubble` 去掉朝左的小三角（`display:none`）；`.dock` / `.shelf` 左右收到 30px，`.shelf .item` 隐藏；`.doodle` 隐藏。
- 页面：`.grid` 7 列 → 4 列（`grid-auto-rows:164px`，占位补到 20 → 4×5）；`.listenwrap` 两列 → 一行；`.pgrid` 与 `.mewrap` 两列 → 单列。
- 内嵌页：livebook 是响应式的，竖屏 828×1314 下书架/封面正常；「光的另一端」是横屏设计的，竖屏能显示但会挤。
- `configChanges` 里已有 `orientation|screenSize`，转屏不重建 Activity，`resize` 事件里 `fit()` 重新算缩放就行。
- 测法：`settings put system accelerometer_rotation 0; settings put system user_rotation 0` 强制竖屏截图，`1` 强制横屏；测完记得把 `accelerometer_rotation` 设回 `1`。


### 豆包爱学要横屏：改它 manifest 重签（重活，但可行）

只改一件事：把 34 处 `android:screenOrientation="portrait"` 换成 `"sensor"`（另有 5 处是 `behind`，不动）。

```bash
apktool d hippo.apk -o dec -f -j 4          # apktool 3.x，没有 --use-aapt2 了
# 改 dec/AndroidManifest.xml
apktool b dec -o patched.apk -j 4
zipalign -f 4 patched.apk aligned.apk
apksigner sign --ks studydesk.keystore --ks-key-alias desk ... --out final.apk aligned.apk
adb uninstall com.aitutor.hippo && adb install final.apk
```

- 解码出来的 `res/layout/` 里有 8 个文件带**空的 xmlns**（`xmlns:fresco=""`），aapt2 会报 `must not undeclare prefix` 并整包失败 → 把这些空 xmlns 属性删掉才能 build。
- 代价：签名变了 → **必须卸载重装**（登录态、聊天记录、收藏全清，要重新登录）；以后应用商店更新会失败（每次更新都要重 patch）。
- 效果：登录页/主界面以 1920×1200 全屏横屏显示（`dumpsys window` 里 `Requested w=1920 h=1200`，不再是 SizeCompat 的 630 宽竖条）。
- 原包留着（`hippo-5.1.2-original.apk`），不想要了随时卸载回装。

## 11. 改包之后的两个坑：id 被改名、风控 22

**apktool 重打包会把控件 id 改名** → 无障碍按 id 找控件失灵。

- 原版：输入框 `1p`、填字后发送 `1t`、空输入时右下那个「切键盘/语音」`1v` …（短名）
- 重签版：输入框 `APKTOOL_RENAMED_0x7f0b047b`；空输入时右下是 `0x7f0b0481`（点它切到文字输入）；
  敲了字之后**同一个位置按钮 id 变成 `0x7f0b047f`**（发送）。
- 所以 `DeskA11yService` 里改成**候选 id 表**（`TOGGLE_IDS` / `SEND_IDS`，两套都认），别写死单个 id；
  输入框本来就有「找任意可编辑控件」兜底，不用 id。
- 测法：`adb shell uiautomator dump` → 解析 `resource-id` + `bounds`；先点 `0x7f0b0481` 切文字输入 →
  dump 里出现 `EditText`（记下 id）→ `input text "1+1"` → 再 dump：同位置 ImageView 换了 id（那个就是发送）。

**`errorCode=22 非法应用` 是风控，不是「重签就永久拒」**：

- 现象：`AccountServiceImpl: getMobileCode onError errorCode=22 errorMsg=非法应用`。
- 关键证据：**原版原签名**装回去之后照样报 22（同一时段）；过了 20–30 分钟再点就能收到验证码 → 登录成功。
- 操作建议：别连点「获取验证码」；报 22 后等 20–30 分钟再试一次（或换网络）。重签包同样能登进去。
- 另：`抖音一键登录` 需要装抖音 App（没装 → `OpenSettingsManager` NPE 直接回登录页）。

**灵光（com.antgroup.leopard.android，蚂蚁 2.3.0.8000）同一套改法**：308 处 `portrait` → `sensor`，
`apktool b` 直接过（无 xmlns 坑），zipalign + apksigner → 卸载 → 安装 → 启动即 1920×1200 横屏。
注意 `sensor` 方向跟物理传感器：系统旋转锁 / `wm set-user-rotation` 对它无效，要验只能转动平板本身。

**系统那个「全屏模式」救不了**：强制横屏时竖屏应用被 SizeCompat 缩成 630px 竖条，系统右下角出
「点按即可重启此应用并进入全屏模式」小图标 → 点了只是重启，重启后仍 `Requested w=1200 h=1920` 照样窄条。
所以要么改包，要么忍窄条。

## 12. 没做完的

- **在桌面主页里直接问答（不跳豆包爱学）**：技术可行（WebView 里 fetch 或 JS 桥 `HttpURLConnection` 调 chat completions），
  但需要一把长期可用的模型 API key；免费匿名网关（Kilo / OpenCode Zen）都挂了或需 token。
- **主页语音提问**：这台机器没有 ASR/TTS 引擎。要么塞离线模型（Vosk / sherpa-onnx 中文 ~40–50 MB），要么走云端 ASR API。
- **完整版 Companion-Space**：是 FastAPI + SQLite 本地服务，塞不进 WebView；只能电脑起服务、平板局域网访问。
- **灵光工坊**：APK 需要真人手机号/支付宝登录，没装。
