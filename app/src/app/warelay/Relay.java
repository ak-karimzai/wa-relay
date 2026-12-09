package app.warelay;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.io.File;

/** Settings and start/stop helpers shared by the screen, the service and the boot receiver. */
final class Relay {
    static final String HOST = "127.0.0.1";
    static final int CHAT_PORT = 5222;
    static final int MEDIA_PORT = 7777;
    static final String PROXY_LINK = "https://wa.me/proxy?host=" + HOST
            + "&chatPort=" + CHAT_PORT + "&mediaPort=" + MEDIA_PORT + "&chatTLS=0";

    private static final String KEY_ENABLED = "enabled";     // user wants the relay on
    private static final String KEY_AUTOSTART = "autostart"; // start it after a phone restart
    private static final String KEY_VPN_APP = "vpn_app";     // VPN app chosen by the user

    private Relay() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    static boolean enabled(Context c) { return prefs(c).getBoolean(KEY_ENABLED, true); }

    static boolean autostart(Context c) { return prefs(c).getBoolean(KEY_AUTOSTART, true); }

    static void setAutostart(Context c, boolean on) { prefs(c).edit().putBoolean(KEY_AUTOSTART, on).apply(); }

    /** Package of the VPN app the user picked (any VPN app works; this is only for the "Open" button). */
    static String vpnApp(Context c) { return prefs(c).getString(KEY_VPN_APP, null); }

    static void setVpnApp(Context c, String pkg) { prefs(c).edit().putString(KEY_VPN_APP, pkg).apply(); }

    static File logFile(Context c) { return new File(c.getFilesDir(), "warelay.log"); }

    static File statsFile(Context c) { return new File(c.getFilesDir(), "stats.json"); }

    static void start(Context c) {
        prefs(c).edit().putBoolean(KEY_ENABLED, true).apply();
        c.startForegroundService(new Intent(c, RelayService.class));
    }

    static void stop(Context c) {
        prefs(c).edit().putBoolean(KEY_ENABLED, false).apply();
        RelayService.stopRelay();
        c.stopService(new Intent(c, RelayService.class));
    }
}
