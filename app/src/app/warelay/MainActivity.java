package app.warelay;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.VpnService;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The app's only screen: status, start/stop, settings, setup shortcuts and the activity log. */
public class MainActivity extends Activity {
    private static final int TEAL = 0xFF00897B, TEAL_DARK = 0xFF00695C;
    private static final int GREEN = 0xFF2E7D32, RED = 0xFFC62828, ORANGE = 0xFFE65100, GREY = 0xFF757575;
    private static final int TEXT = 0xFF212121, TEXT2 = 0xFF5F6368, BG = 0xFFF1F3F4;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final Pattern BYTES = Pattern.compile("(up|down)=(\\d+)B");

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 2000);
        }
    };

    private TextView relayValue, vpnValue, vpnHint, twinValue, trafficValue, vpnAppValue, batteryValue,
            stoppedHint, logView;
    private Button toggleButton, vpnButton, batteryButton;
    private String vpnAppPkg, vpnAppName; // the user's VPN app, if known

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(TEAL_DARK);
        if (Relay.enabled(this) && !RelayService.isWanted()) {
            Relay.start(this);
        }
        setContentView(buildUi());
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadVpnApp();
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }

    // ---------------------------------------------------------------- layout

    private View buildUi() {
        LinearLayout root = vertical();
        root.setBackgroundColor(BG);

        LinearLayout header = vertical();
        header.setBackgroundColor(TEAL);
        header.setPadding(dp(20), dp(18), dp(20), dp(20));
        header.addView(text("WA Relay", 24, Color.WHITE, true));
        header.addView(text("Lets the twin WhatsApp use the VPN of the main space", 14, 0xDDFFFFFF, false));
        root.addView(header, new LinearLayout.LayoutParams(MATCH, WRAP));

        LinearLayout content = vertical();
        content.setPadding(dp(12), 0, dp(12), dp(20));
        root.addView(content, new LinearLayout.LayoutParams(MATCH, WRAP));

        // Status
        LinearLayout status = card(content, "STATUS");
        relayValue = row(status, "Relay");
        vpnValue = row(status, "VPN");
        vpnHint = text("", 13, ORANGE, false);
        status.addView(vpnHint);
        twinValue = row(status, "Twin WhatsApp");
        trafficValue = row(status, "Traffic since start");
        toggleButton = button(status, "", v -> toggle());
        stoppedHint = text("While the relay is stopped, the twin WhatsApp can't connect at all.", 13, RED, false);
        stoppedHint.setPadding(0, dp(6), 0, 0);
        status.addView(stoppedHint);
        vpnButton = button(status, "Open VPN app", v -> openVpnApp());

        // Settings
        LinearLayout settings = card(content, "SETTINGS");
        Switch autoSwitch = new Switch(this);
        autoSwitch.setText("Start when the phone starts");
        autoSwitch.setTextSize(16);
        autoSwitch.setTextColor(TEXT);
        autoSwitch.setPadding(0, dp(8), 0, dp(4));
        autoSwitch.setChecked(Relay.autostart(this));
        autoSwitch.setOnCheckedChangeListener((s, on) -> Relay.setAutostart(this, on));
        settings.addView(autoSwitch, new LinearLayout.LayoutParams(MATCH, WRAP));
        vpnAppValue = row(settings, "Your VPN app");
        TextView anyVpn = text("Any VPN app works. This choice is only for the \"Open\" button.", 13, TEXT2, false);
        settings.addView(anyVpn);
        button(settings, "Choose VPN app", v -> chooseVpnApp(false));

        // One-time setup
        LinearLayout setup = card(content, "ONE-TIME SETUP");
        step(setup, "1. Proxy in the twin WhatsApp",
                "Opens WhatsApp's proxy screen. Choose the WhatsApp with the twin badge, then tap Save.");
        button(setup, "Set up twin WhatsApp", v -> openProxyLink());
        step(setup, "2. Keep running in the background",
                "Huawei closes apps in the background. Find WA Relay, turn off \"Manage automatically\", "
                        + "then turn on Auto-launch, Secondary launch and Run in background.");
        button(setup, "Open app launch settings", v -> openAppLaunch());
        step(setup, "3. Battery optimization", null);
        batteryValue = row(setup, "Unrestricted battery use");
        batteryButton = button(setup, "Allow", v -> requestBatteryExemption());
        step(setup, "4. Start the VPN by itself",
                "So the VPN is on again after a phone restart: tap the gear next to your VPN app "
                        + "and turn on \"Always-on VPN\". Works with any VPN app.");
        button(setup, "Open VPN settings", v -> openVpnSettings());

        // Activity log
        LinearLayout logCard = card(content, "ACTIVITY (NEWEST FIRST)");
        logView = text("", 12, TEXT2, false);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        logView.setPadding(0, dp(6), 0, 0);
        logCard.addView(logView, new LinearLayout.LayoutParams(MATCH, WRAP));
        button(logCard, "Copy log", v -> copyLog());

        // Manual settings
        LinearLayout manual = card(content, "PROXY SETTINGS TO ENTER BY HAND");
        TextView m = text("Proxy host: " + Relay.HOST + "\nChat port: " + Relay.CHAT_PORT + "  (Use TLS: off)\n"
                + "Media port: " + Relay.MEDIA_PORT + "\n\nTwin WhatsApp → Settings → Storage and data → Proxy",
                14, TEXT, false);
        m.setTextIsSelectable(true);
        m.setPadding(0, dp(6), 0, 0);
        manual.addView(m);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        scroll.addView(root);
        return scroll;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private LinearLayout vertical() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private LinearLayout card(LinearLayout parent, String title) {
        LinearLayout c = vertical();
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(12));
        c.setBackground(bg);
        c.setElevation(dp(1));
        c.setPadding(dp(16), dp(14), dp(16), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(12);
        parent.addView(c, lp);
        TextView t = text(title, 12, TEAL, true);
        t.setLetterSpacing(0.08f);
        c.addView(t);
        return c;
    }

    private TextView row(LinearLayout parent, String label) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(8), 0, dp(8));
        r.addView(text(label, 15, TEXT2, false), new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView v = text("…", 15, TEXT, true);
        v.setGravity(Gravity.END);
        r.addView(v, new LinearLayout.LayoutParams(WRAP, WRAP));
        parent.addView(r, new LinearLayout.LayoutParams(MATCH, WRAP));
        return v;
    }

    private void step(LinearLayout parent, String title, String body) {
        TextView t = text(title, 16, TEXT, true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(12);
        parent.addView(t, lp);
        if (body != null) {
            TextView b = text(body, 14, TEXT2, false);
            b.setPadding(0, dp(2), 0, 0);
            parent.addView(b);
        }
    }

    private Button button(LinearLayout parent, String label, View.OnClickListener onClick) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setStateListAnimator(null);
        b.setOnClickListener(onClick);
        style(b, false, TEAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, dp(46));
        lp.topMargin = dp(10);
        parent.addView(b, lp);
        return b;
    }

    /** filled = solid colour with white text; otherwise an outlined button. */
    private void style(Button b, boolean filled, int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(23));
        if (filled) {
            shape.setColor(color);
            b.setTextColor(Color.WHITE);
        } else {
            shape.setColor(Color.WHITE);
            shape.setStroke(dp(1), color);
            b.setTextColor(color);
        }
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33000000), shape, null));
    }

    // ---------------------------------------------------------------- status

    private void refresh() {
        boolean wanted = RelayService.isWanted();
        boolean running = RelayService.isProgramRunning();
        JSONObject stats = running ? readStats() : null;

        if (!wanted) set(relayValue, "Stopped", RED);
        else if (running) set(relayValue, "Running", GREEN);
        else set(relayValue, "Starting…", ORANGE);
        toggleButton.setText(wanted ? "Stop relay" : "Start relay");
        style(toggleButton, !wanted, wanted ? RED : TEAL);
        stoppedHint.setVisibility(wanted ? View.GONE : View.VISIBLE);

        int vpn = vpnState();
        if (vpn == VPN_COVERS_US) set(vpnValue, "On", GREEN);
        else if (vpn == VPN_SKIPS_US) set(vpnValue, "On, but skips WA Relay", ORANGE);
        else set(vpnValue, "Off", RED);
        vpnHint.setText(vpn == VPN_SKIPS_US
                ? "Your VPN leaves WA Relay out. In your VPN app's per-app settings, let WA Relay use the VPN."
                : "Turn on your VPN. Without it the twin WhatsApp's media can't get through.");
        vpnHint.setVisibility(vpn == VPN_COVERS_US ? View.GONE : View.VISIBLE);
        vpnButton.setText(vpnAppName == null ? "Open VPN app" : "Open " + vpnAppName);
        vpnButton.setVisibility(vpn == VPN_COVERS_US ? View.GONE : View.VISIBLE);
        set(vpnAppValue, vpnAppName == null ? "Not chosen" : vpnAppName, vpnAppName == null ? GREY : TEXT);

        long chat = stats == null ? 0 : stats.optLong("chat");
        long media = stats == null ? 0 : stats.optLong("media");
        if (stats == null) set(twinValue, "—", GREY);
        else if (chat > 0) set(twinValue, media > 0 ? "Connected, media moving" : "Connected", GREEN);
        else set(twinValue, "Not connected now", GREY);

        if (stats == null) set(trafficValue, "—", GREY);
        else set(trafficValue, "↑ " + size(stats.optLong("up")) + "   ↓ " + size(stats.optLong("down")), TEXT);

        boolean exempt = getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
        set(batteryValue, exempt ? "Allowed ✓" : "Not allowed", exempt ? GREEN : ORANGE);
        batteryButton.setVisibility(exempt ? View.GONE : View.VISIBLE);

        logView.setText(readLogTail(25));
    }

    private static void set(TextView v, String s, int color) {
        v.setText(s);
        v.setTextColor(color);
    }

    private static final int VPN_OFF = 0, VPN_SKIPS_US = 1, VPN_COVERS_US = 2;

    /**
     * Works with any VPN app. What matters is whether this app's own traffic (and so the relay's)
     * goes through a VPN: Android routes it the same way whichever app provides the VPN.
     */
    private int vpnState() {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        Network active = cm.getActiveNetwork();
        NetworkCapabilities ac = active == null ? null : cm.getNetworkCapabilities(active);
        if (ac != null && ac.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return VPN_COVERS_US;
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities c = cm.getNetworkCapabilities(n);
            if (c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return VPN_SKIPS_US;
        }
        return VPN_OFF;
    }

    /** Installed apps that provide a VPN (they all declare an android.net.VpnService). */
    private List<String> vpnApps() {
        PackageManager pm = getPackageManager();
        List<String> pkgs = new ArrayList<>();
        for (ResolveInfo r : pm.queryIntentServices(new Intent(VpnService.SERVICE_INTERFACE), 0)) {
            String p = r.serviceInfo.packageName;
            if (!pkgs.contains(p) && !p.equals(getPackageName()) && pm.getLaunchIntentForPackage(p) != null) {
                pkgs.add(p);
            }
        }
        return pkgs;
    }

    /** The saved VPN app; if none is saved and exactly one VPN app is installed, that one. */
    private void loadVpnApp() {
        String p = Relay.vpnApp(this);
        if (p != null && getPackageManager().getLaunchIntentForPackage(p) == null) p = null; // uninstalled
        if (p == null) {
            List<String> all = vpnApps();
            if (all.size() == 1) {
                p = all.get(0);
                Relay.setVpnApp(this, p);
            }
        }
        vpnAppPkg = p;
        vpnAppName = p == null ? null : appLabel(p);
    }

    private String appLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) {
            return pkg;
        }
    }

    private JSONObject readStats() {
        try {
            String s = readTail(Relay.statsFile(this), 4096);
            return s == null ? null : new JSONObject(s);
        } catch (Exception e) {
            return null;
        }
    }

    private String readLogTail(int maxLines) {
        String raw;
        try {
            raw = readTail(Relay.logFile(this), 12288);
        } catch (Exception e) {
            return "Log not readable: " + e.getMessage();
        }
        if (raw == null || raw.trim().isEmpty()) return "No activity yet.";
        String[] lines = raw.split("\n");
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        // The first line may be cut in half by the tail read, so it is skipped when there is more.
        for (int i = lines.length - 1; i >= (lines.length > 1 ? 1 : 0) && shown < maxLines; i--) {
            if (lines[i].trim().isEmpty()) continue;
            sb.append(pretty(lines[i])).append('\n');
            shown++;
        }
        return sb.toString().trim();
    }

    /** Last {@code max} bytes of a file, or null if it doesn't exist. */
    private static String readTail(File f, int max) throws Exception {
        if (!f.exists()) return null;
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            long len = raf.length();
            int n = (int) Math.min(len, max);
            byte[] b = new byte[n];
            raf.seek(len - n);
            raf.readFully(b);
            return new String(b, StandardCharsets.UTF_8);
        }
    }

    /** Makes a relay log line short and readable: "14:29:41 #1 chat open". */
    private static String pretty(String line) {
        String s = line.trim();
        if (s.length() > 11 && s.charAt(4) == '/' && s.charAt(7) == '/') s = s.substring(11);
        s = s.replace("relay 127.0.0.1:5222 -> g.whatsapp.net:5222", "ready for chat")
                .replace("relay 127.0.0.1:7777 -> whatsapp.net:443", "ready for media")
                .replace("127.0.0.1:5222 -> g.whatsapp.net:5222", "chat")
                .replace("127.0.0.1:7777 -> whatsapp.net:443", "media")
                .replace("127.0.0.1:5222", "chat")
                .replace("127.0.0.1:7777", "media")
                .replaceAll(" \\([0-9a-fA-F.:\\[\\]]+\\)", "");
        Matcher m = BYTES.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            m.appendReplacement(out, ("up".equals(m.group(1)) ? "↑" : "↓") + size(Long.parseLong(m.group(2))));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String size(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format(Locale.US, "%.0f KB", b / 1024.0);
        return String.format(Locale.US, "%.1f MB", b / 1048576.0);
    }

    // ---------------------------------------------------------------- actions

    private void toggle() {
        if (RelayService.isWanted()) Relay.stop(this);
        else Relay.start(this);
        refresh();
        handler.postDelayed(this::refresh, 700);
    }

    private void openVpnApp() {
        Intent i = vpnAppPkg == null ? null : getPackageManager().getLaunchIntentForPackage(vpnAppPkg);
        if (i != null) startActivity(i);
        else chooseVpnApp(true);
    }

    private void chooseVpnApp(boolean openAfter) {
        List<String> pkgs = vpnApps();
        if (pkgs.isEmpty()) {
            toast("No VPN app found on this phone");
            return;
        }
        String[] names = new String[pkgs.size()];
        for (int i = 0; i < names.length; i++) names[i] = appLabel(pkgs.get(i));
        new AlertDialog.Builder(this)
                .setTitle("Which VPN app do you use?")
                .setItems(names, (d, which) -> {
                    Relay.setVpnApp(this, pkgs.get(which));
                    loadVpnApp();
                    refresh();
                    if (openAfter) openVpnApp();
                })
                .show();
    }

    private void openVpnSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_VPN_SETTINGS));
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS));
        }
    }

    private void openProxyLink() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(Relay.PROXY_LINK)));
        } catch (ActivityNotFoundException e) {
            toast("WhatsApp not found");
        }
    }

    private void openAppLaunch() {
        String[] screens = {
                "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
        };
        for (String cls : screens) {
            try {
                startActivity(new Intent().setComponent(new ComponentName("com.huawei.systemmanager", cls)));
                return;
            } catch (Exception ignored) {
                // try the next one
            }
        }
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())));
    }

    private void requestBatteryExemption() {
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        }
    }

    private void copyLog() {
        try {
            String raw = readTail(Relay.logFile(this), 32768);
            getSystemService(ClipboardManager.class)
                    .setPrimaryClip(ClipData.newPlainText("WA Relay log", raw == null ? "" : raw));
            toast("Log copied");
        } catch (Exception e) {
            toast("Could not copy the log");
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
