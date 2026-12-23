package ai.doubao.desk;

import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;

import org.json.JSONObject;

import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 吸收原厂 StatisticsInfo：UsageStatsManager 取数，按天聚合，再按 usage_tag 归类。
 * 原厂用 queryUsageStats(4=日) + queryEvents 补精确时长；这里给骨架用日聚合。
 * 需要用户在系统设置里授权「使用情况访问」。
 */
public class UsageReport {

    private final Context ctx;

    public UsageReport(Context c) {
        this.ctx = c;
    }

    public Map<String, Long> todayByPackage() {
        Map<String, Long> out = new HashMap<>();
        UsageStatsManager usm = (UsageStatsManager) ctx.getSystemService(Context.USAGE_STATS_SERVICE);
        if (usm == null) return out;
        long start = startOfToday();
        long now = System.currentTimeMillis();
        List<UsageStats> list = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, now);
        if (list == null) return out;
        for (UsageStats u : list) {
            long ms = u.getTotalTimeInForeground();
            if (ms <= 0) continue;
            out.put(u.getPackageName(), ms);
        }
        return out;
    }

    public String todayJson() {
        Map<String, Long> m = todayByPackage();
        JSONObject o = new JSONObject();
        try {
            for (Map.Entry<String, Long> e : m.entrySet()) {
                o.put(e.getKey(), Math.round(e.getValue() / 60000.0));
            }
        } catch (Exception ignore) { }
        return o.toString();
    }

    private static long startOfToday() {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }
}
