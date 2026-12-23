package ai.doubao.desk;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;

/**
 * 吸收原厂 ClickEventBean（pkgname / classname / ParmObject / mtype）+ ClickEventHandlerChain。
 * 原厂 10 个 Handler 砍成 3 步：enabled → gate → target（+ 记一笔）。
 */
public class CardRouter {

    private final Context ctx;
    private JSONObject root;

    public CardRouter(Context ctx) {
        this.ctx = ctx;
        this.root = load();
    }

    private JSONObject load() {
        try {
            InputStream in = ctx.getAssets().open("cards.json");
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return new JSONObject(new String(bo.toByteArray(), "UTF-8"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    public void open(String cardId) {
        JSONObject card = find(cardId);
        if (card == null) return;
        // 1) EnabledHandler：enabled=false 的卡在孩子桌面根本不出现（不是弹窗拦）
        if (!card.optBoolean("enabled", true)) return;

        // 2) GateHandler：原厂按包名硬编码三个入口才弹密码，这里改成卡上的 gate.parent
        JSONObject gateCfg = card.optJSONObject("gate");
        if (gateCfg != null && gateCfg.optBoolean("parent", false)) {
            // 由 DeskActivity 先弹 PIN，验证通过后再调 open()
            return;
        }

        String kind = card.optString("kind", "app");
        if ("app".equals(kind)) {
            openApp(card);
        } else if ("system".equals(kind)) {
            openSystemHome();
        }
        // panel / web 由 desk.html 自己渲染
    }

    private JSONObject find(String id) {
        try {
            org.json.JSONArray arr = root.optJSONArray("cards");
            if (arr == null) return null;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject c = arr.getJSONObject(i);
                if (id.equals(c.optString("id"))) return c;
            }
        } catch (Exception ignore) { }
        return null;
    }

    /** 开一个已装 App。activity=auto 时用 LAUNCHER intent 找（原厂写死类名，ROM 一换就失效）。 */
    private void openApp(JSONObject card) {
        JSONObject t = card.optJSONObject("target");
        if (t == null) return;
        String pkg = t.optString("pkg", "");
        String cls = t.optString("activity", "auto");

        Intent i = new Intent(Intent.ACTION_MAIN);
        i.addCategory(Intent.CATEGORY_LAUNCHER);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        if (!"auto".equals(cls) && cls.length() > 0) {
            i.setComponent(new ComponentName(pkg, cls));
        } else {
            i.setPackage(pkg);
        }
        try {
            ctx.startActivity(i);
        } catch (Exception e) {
            // 原厂在这里 downApk()；我们不自动装东西 → 只报错
        }
    }

    /** 吸收原厂 LauncherModel.startParentCenter("android") 的 HOME 回退链，去掉写死的老类名。 */
    public void openSystemHome() {
        Intent home = new Intent(Intent.ACTION_MAIN);
        home.addCategory(Intent.CATEGORY_HOME);
        home.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        List<ResolveInfo> list = ctx.getPackageManager()
                .queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY);
        for (ResolveInfo ri : list) {
            String p = ri.activityInfo.packageName;
            if (p.equals(ctx.getPackageName())) continue;   // 别把自己挑出来
            try {
                home.setPackage(p);
                ctx.startActivity(home);
                return;
            } catch (Exception ignore) { }
        }
        // 兜底：系统设置
        try {
            ctx.startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ignore) { }
    }
}
