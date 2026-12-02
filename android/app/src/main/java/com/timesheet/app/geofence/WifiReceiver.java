package com.timesheet.app.geofence;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Fired by ConnectivityManager (registered with a PendingIntent in
 * GeofenceRegistrar) whenever the phone connects to a Wi-Fi network — even
 * with the app closed. In Wi-Fi mode, joining the office network while inside
 * the office geofence is the arrival; see PresenceGate for the full rules.
 *
 * Not the only path: WifiJobs' arrival job re-checks too, because this
 * callback can be delayed or dropped by the phone, and can arrive before
 * Android reveals the network's name.
 */
public class WifiReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        GeofenceStore.Office office = GeofenceStore.getOffice(context);
        if (office == null || office.wifiSsid == null) return;

        long now = System.currentTimeMillis();
        String today = GeofenceStore.localDate(now);

        PresenceGate.State state = GeofenceStore.getPresence(context);
        String ssid = WifiUtil.currentSsid(context);
        PresenceGate.Action action = PresenceGate.onWifiJoined(state, office.wifiSsid, ssid, today);
        GeofenceStore.savePresence(context, state);

        AutoPunchLog.log(context, "wifi-connected", AutoPunchLog.describeWifi(context)
            + " -> " + action + " (" + AutoPunchLog.describe(state) + ")");

        if (action == PresenceGate.Action.NONE) {
            if (state.atOffice && PresenceGate.ssidMatches(office.wifiSsid, ssid)) {
                // Reconnected while already at the office (cafeteria → desk):
                // onWifiJoined cleared the earlier drop; re-arm so the NEXT
                // drop is caught. (A fresh arrival arms it in apply.)
                WifiJobs.scheduleLost(context);
            } else if (PresenceGate.awaitingWifi(state, office.wifiSsid, today)) {
                // In the building but the name didn't match — possibly read
                // before Android revealed it. Look again shortly.
                WifiJobs.scheduleArrival(context, 1);
            }
        }

        AutoPunchEvents.apply(context, office, action, now);
    }
}
