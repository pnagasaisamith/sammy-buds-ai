package ai.sammybuds.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Brings Sammy back by itself: when the buds connect, after a reboot, and after an update. No app needs to be opened. */
class BudsLinkReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        AutoPrefs.load(ctx)
        if (AutoPrefs.cfg.value.anyOn) AutomationService.start(ctx)
        // The buds just joined Bluetooth (taken out of the case): open Sammy's own link a moment later, without opening the app.
        if (intent.action == "android.bluetooth.device.action.ACL_CONNECTED") {
            val dev = runCatching { intent.getParcelableExtra<android.bluetooth.BluetoothDevice>(android.bluetooth.BluetoothDevice.EXTRA_DEVICE) }.getOrNull()
            val name = runCatching { dev?.name }.getOrNull().orEmpty()
            if (name.contains("T310", true)) {
                val app = ctx.applicationContext
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ app.engine.connect() }, 2500)
            }
        }
    }
}
