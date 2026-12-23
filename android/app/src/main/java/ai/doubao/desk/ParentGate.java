package ai.doubao.desk;

import android.content.Context;
import android.content.SharedPreferences;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * 家长 PIN：加盐 SHA-256，错 5 次锁 30 秒。
 * 原厂是「序列号 + 日期」算出来的 4 位 OneTimePassword —— 太容易被推算，不能照抄。
 */
public class ParentGate {

    private final SharedPreferences sp;

    public ParentGate(Context c) {
        sp = c.getSharedPreferences("parent_gate", Context.MODE_PRIVATE);
    }

    public boolean isSet() {
        return sp.contains("hash");
    }

    public void set(String pin) {
        byte[] salt = new byte[8];
        new SecureRandom().nextBytes(salt);
        String s = hex(salt);
        sp.edit().putString("salt", s).putString("hash", h(s, pin))
                .putInt("fails", 0).putLong("locked_until", 0L).apply();
    }

    public boolean check(String pin) {
        long now = System.currentTimeMillis();
        if (now < sp.getLong("locked_until", 0L)) return false;
        String salt = sp.getString("salt", "");
        boolean ok = h(salt, pin).equals(sp.getString("hash", ""));
        if (ok) {
            sp.edit().putInt("fails", 0).apply();
            return true;
        }
        int fails = sp.getInt("fails", 0) + 1;
        if (fails >= 5) {
            sp.edit().putInt("fails", 0).putLong("locked_until", now + 30000L).apply();
        } else {
            sp.edit().putInt("fails", fails).apply();
        }
        return false;
    }

    private static String h(String salt, String pin) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return hex(md.digest((salt + ":" + pin).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return "";
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }
}
