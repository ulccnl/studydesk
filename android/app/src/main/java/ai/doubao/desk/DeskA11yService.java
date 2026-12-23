package ai.doubao.desk;

import android.accessibilityservice.AccessibilityService;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * 小豆 → 豆包爱学 的桥：桌面把问题放进 pendingQuery，
 * 本服务在豆包爱学的「问答」页里把文字填进输入框并点发送。
 * （豆包爱学没有对外的「带问题打开」接口，只能走无障碍。）
 */
public class DeskA11yService extends AccessibilityService {
    private static final String TAG = "DeskA11y";
    public static volatile String pendingQuery = null;
    public static volatile long pendingAt = 0L;      // 30 秒没送出去就作废（不然哪天猫后来看到输入框会突然被打字）
    private final Handler h = new Handler(Looper.getMainLooper());
    private long lastClick = 0;

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        final String q = pendingQuery;
        if (q == null || q.length() == 0) return;
        if (System.currentTimeMillis() - pendingAt > 30000L) { pendingQuery = null; return; }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        AccessibilityNodeInfo edit = findEditable(root);
        if (edit == null) {
            // 还是「按住说话」模式 → 点右边那个按钮切到键盘输入，下一轮事件里就会出现输入框
            if (System.currentTimeMillis() - lastClick > 800) {
                AccessibilityNodeInfo toggle = findById(root, "com.aitutor.hippo:id/1v");
                if (toggle != null) {
                    lastClick = System.currentTimeMillis();
                    toggle.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                    Log.i(TAG, "toggled to text input");
                }
            }
            return;
        }
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, q);
        boolean ok = edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
        Log.i(TAG, "setText ok=" + ok);
        if (!ok) return;
        pendingQuery = null;   // 只发一次
        h.postDelayed(new Runnable() { @Override public void run() {
            AccessibilityNodeInfo r2 = getRootInActiveWindow();
            if (r2 == null) return;
            // 填了字之后那个按钮会变成「发送」（id 1t）；没填字时它是 1v（语音通话），别点错
            AccessibilityNodeInfo send = findById(r2, "com.aitutor.hippo:id/1t");
            if (send == null) send = findById(r2, "com.aitutor.hippo:id/1v");
            if (send == null) send = findById(r2, "com.aitutor.hippo:id/1k");
            if (send != null) {
                send.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                Log.i(TAG, "clicked send");
            } else Log.w(TAG, "send button not found");
        } }, 600);
    }

    private AccessibilityNodeInfo findEditable(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo byId = findById(root, "com.aitutor.hippo:id/1p");
        if (byId != null && byId.isEditable()) return byId;
        return findEditableRec(root);
    }

    private AccessibilityNodeInfo findEditableRec(AccessibilityNodeInfo n) {
        if (n == null) return null;
        if (n.isEditable() && n.isVisibleToUser()) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo r = findEditableRec(n.getChild(i));
            if (r != null) return r;
        }
        return null;
    }

    private AccessibilityNodeInfo findById(AccessibilityNodeInfo n, String id) {
        if (n == null) return null;
        if (id.equals(n.getViewIdResourceName())) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo r = findById(n.getChild(i), id);
            if (r != null) return r;
        }
        return null;
    }

    @Override public void onInterrupt() {}
}
