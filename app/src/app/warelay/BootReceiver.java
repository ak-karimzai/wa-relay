package app.warelay;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Starts the relay after a phone restart (if "Start when the phone starts" is on) and after an app update. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(action);
        boolean updated = Intent.ACTION_MY_PACKAGE_REPLACED.equals(action);
        if ((boot && Relay.autostart(context)) || (updated && Relay.enabled(context))) {
            try {
                Relay.start(context);
            } catch (RuntimeException ignored) {
                // Android refused a background start; the user can start it from the app.
            }
        }
    }
}
