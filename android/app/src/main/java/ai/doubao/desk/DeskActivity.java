package ai.doubao.desk;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.MimeTypeMap;
import android.webkit.PermissionRequest;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * 学习桌 V2 的壳：3 件原生的事（HOME / 家长门 / 用量），
 * 界面交给 assets/desk.html，点卡回 JS 桥走 CardRouter。
 */
public class DeskActivity extends Activity {

    private WebView web;
    private CardRouter router;
    private ParentGate gate;
    private UsageReport usage;
    /** 初始家长 PIN（首次启动 / 老版本升级时写进 ParentGate；发布前改成你自己的） */
    private static final String DEFAULT_PIN = "0000";
    /** <input type=file> 的文件选择回调（WebView 不自己弹选择器，要在 onShowFileChooser 里接） */
    private static final int REQ_FILE_CHOOSER = 1001;
    private ValueCallback<Uri[]> fileCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        gate = new ParentGate(this);
        SharedPreferences pg = getSharedPreferences("parent_gate", MODE_PRIVATE);
        if (!gate.isSet() || pg.getInt("pin_ver", 0) < 2) {
            gate.set(DEFAULT_PIN);
            pg.edit().putInt("pin_ver", 2).apply();
        }
        usage = new UsageReport(this);
        router = new CardRouter(this);

        hideSystemBars();

        // WebView 里的 webkitSpeechRecognition 要先有录音权限（不然 start() 直接 err:not-allowed）
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{ android.Manifest.permission.RECORD_AUDIO }, 2002);
        }

        WebView.setWebContentsDebuggingEnabled(true);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String url) { Log.i("Desk", "onPageFinished " + url); }
            @Override public void onReceivedError(WebView v, WebResourceRequest req, WebResourceError err) {
                Log.e("Desk", "onReceivedError " + req.getUrl() + " " + err.getDescription());
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (u != null && "livebook.local".equals(u.getHost())) return assetResponse("livebook", u.getPath());
                if (u != null && "companion.local".equals(u.getHost())) return assetResponse("companion", u.getPath());
                return null;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            /** 网页要用麦克风（语音输入）时把 WebView 的权限请求接住 + 批准 */
            @Override public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> request.grant(request.getResources()));
            }
            @Override public boolean onConsoleMessage(ConsoleMessage cm) {
                Log.e("Desk", "console " + cm.message() + " @" + cm.lineNumber());
                return true;
            }
            /** 活页课本的「导入 PDF」用 <input type=file>；不接这个回调，点按钮就毫无反应。 */
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                java.util.ArrayList<String> mimes = new java.util.ArrayList<>();
                if (params != null && params.getAcceptTypes() != null) {
                    for (String a : params.getAcceptTypes()) {
                        if (a != null && a.indexOf('/') > 0) mimes.add(a);
                    }
                }
                if (mimes.isEmpty()) i.setType("*/*");
                else if (mimes.size() == 1) i.setType(mimes.get(0));
                else { i.setType("*/*"); i.putExtra(Intent.EXTRA_MIME_TYPES, mimes.toArray(new String[0])); }
                try {
                    startActivityForResult(i, REQ_FILE_CHOOSER);
                } catch (Exception e) {
                    Log.e("Desk", "fileChooser " + e);
                    fileCallback = null;
                    return false;
                }
                return true;
            }
        });
        web.addJavascriptInterface(new DeskApi(), "desk");
        setContentView(web);
        String page = getIntent() != null ? getIntent().getStringExtra("page") : null;
        if (!isSafePage(page)) page = "desk.html";
        Log.i("Desk", "loading " + page);
        web.loadUrl("file:///android_asset/" + page);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String page = intent != null ? intent.getStringExtra("page") : null;
        if (isSafePage(page) && web != null) {
            Log.i("Desk", "reload " + page);
            web.loadUrl("file:///android_asset/" + page);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_FILE_CHOOSER) {
            if (fileCallback == null) return;
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null) {
                ClipData clip = data.getClipData();
                if (clip != null && clip.getItemCount() > 0) {
                    results = new Uri[clip.getItemCount()];
                    for (int i = 0; i < clip.getItemCount(); i++) results[i] = clip.getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    results = new Uri[]{ data.getData() };
                }
            }
            fileCallback.onReceiveValue(results);
            fileCallback = null;
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    /** intent 的 page 只能是 assets 根下的一个 .html 文件名：拒绝 ../、绝对路径、query 之类（本 Activity 是 exported 的） */
    private static boolean isSafePage(String page) {
        return page != null && page.matches("[A-Za-z0-9_.-]+\\.html");
    }

    /** 虚拟站点：把 assets/<root> 当成本地站点（livebook.local / companion.local），SPA 路由才能 pushState。 */
    private static final Map<String, String> MIME = new HashMap<>();
    static {
        MIME.put("html", "text/html"); MIME.put("js", "application/javascript"); MIME.put("mjs", "application/javascript");
        MIME.put("css", "text/css"); MIME.put("json", "application/json"); MIME.put("map", "application/json");
        MIME.put("png", "image/png"); MIME.put("jpg", "image/jpeg"); MIME.put("jpeg", "image/jpeg");
        MIME.put("webp", "image/webp"); MIME.put("gif", "image/gif"); MIME.put("svg", "image/svg+xml");
        MIME.put("mp3", "audio/mpeg"); MIME.put("m4a", "audio/mp4"); MIME.put("wav", "audio/wav");
        MIME.put("mp4", "video/mp4"); MIME.put("webm", "video/webm");
        MIME.put("woff", "font/woff"); MIME.put("woff2", "font/woff2"); MIME.put("ttf", "font/ttf"); MIME.put("otf", "font/otf");
        MIME.put("wasm", "application/wasm"); MIME.put("pdf", "application/pdf"); MIME.put("ico", "image/x-icon");
    }

    private WebResourceResponse assetResponse(String root, String path) {
        if (path == null || path.length() == 0 || "/".equals(path)) path = "/index.html";
        if (path.contains("..")) path = "/__denied__.x";   // 不给 ../ 穿越的机会
        if (path.endsWith("/")) path = path + "index.html";
        InputStream in = null;
        boolean htmlFallback = false;
        try { in = getAssets().open(root + path); }
        catch (IOException e1) {
            String last = path.substring(path.lastIndexOf('/') + 1);
            if (last.indexOf('.') < 0) {   // SPA 路由：没有扩展名 → 交给 index.html
                try { in = getAssets().open(root + "/index.html"); htmlFallback = true; } catch (IOException e2) { }
            }
        }
        if (in == null) {
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, new ByteArrayInputStream(new byte[0]));
        }
        String ext = htmlFallback ? "html" : MimeTypeMap.getFileExtensionFromUrl(path);
        String mime = MIME.get(ext);
        if (mime == null) mime = "application/octet-stream";
        String enc = (mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json") || mime.contains("svg")) ? "utf-8" : null;
        return new WebResourceResponse(mime, enc, in);
    }

    /** 软 kiosk：全屏 + 粘性沉浸（吸收原厂 LaunchActivity 的 hideBottomUIMenu 做法）。 */
    private void hideSystemBars() {
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override
    public void onBackPressed() {
        // 主屏不退出（原厂 LaunchActivity 同样吞掉返回键）
    }

    /** JS 桥：desk.openCard('doubao-ai-study') / desk.checkPin('2468') / desk.usageToday() */
    class DeskApi {
        @JavascriptInterface
        public void openCard(String id) {
            runOnUiThread(() -> router.open(id));
        }

        @JavascriptInterface
        public boolean checkPin(String pin) {
            return gate.check(pin);
        }

        @JavascriptInterface
        public boolean pinIsSet() {
            return gate.isSet();
        }

        @JavascriptInterface
        public String usageToday() {
            return usage.todayJson();
        }

        @JavascriptInterface
        public void openSystemHome() {
            runOnUiThread(() -> router.openSystemHome());
        }

        /** 把小豆的问题交给豆包爱学的「问答」页：直达问答 tab，再由无障碍服务填字 + 点发送 */
        @JavascriptInterface
        public void askDoubao(String text) {
            DeskA11yService.pendingQuery = text;
            DeskA11yService.pendingAt = System.currentTimeMillis();
            openDoubao(null);
        }

        /** 只打开豆包爱学的「问答」页（在那边按住说话） */
        @JavascriptInterface
        public void openDoubaoQA() {
            openDoubao(null);
        }

        /** 无障碍服务有没有开（没开的话填字这一步不会发生，界面上要给家长提示） */
        @JavascriptInterface
        public boolean a11yEnabled() {
            String on = "";
            try {
                on = android.provider.Settings.Secure.getString(getContentResolver(),
                        android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            } catch (Exception e) { }
            return on != null && on.contains("ai.doubao.desk/");
        }

        private void openDoubao(String unused) {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("snssdk520947://home/main?home_index=2"));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            runOnUiThread(() -> {
                try { startActivity(i); } catch (Exception e) {
                    Log.e("Desk", "openDoubao " + e);
                    Intent h = getPackageManager().getLaunchIntentForPackage("com.aitutor.hippo");
                    if (h != null) { h.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(h); }
                }
            });
        }

        /** 「我的应用」里点一个图标：直接按包名找 LAUNCHER intent，找不到返回 false */
        @JavascriptInterface
        public boolean openPackage(String pkg) {
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) return false;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            runOnUiThread(() -> startActivity(i));
            return true;
        }
    }
}
