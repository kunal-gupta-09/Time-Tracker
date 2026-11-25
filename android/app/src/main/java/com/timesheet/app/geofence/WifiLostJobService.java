package com.timesheet.app.geofence;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;

/**
 * Runs when the phone switches to mobile data after an office arrival — i.e.
 * office Wi-Fi just dropped. Records that moment as PresenceGate.State
 * wifiLostMs; the geofence EXIT then uses it as the punch-out time (if it
 * isn't too old — see PresenceGate.punchOutTime).
 *
 * Recording a drop is harmless on its own: walking into a Wi-Fi dead spot in
 * the building records one, and reconnecting (WifiReceiver) clears it again.
 */
public class WifiLostJobService extends JobService {

    @Override
    public boolean onStartJob(JobParameters params) {
        GeofenceStore.Office office = GeofenceStore.getOffice(this);
        if (office == null || office.wifiSsid == null) return false;

        PresenceGate.State state = GeofenceStore.getPresence(this);
        if (!state.atOffice) return false; // Already punched out; nothing to time.

        if (stillOnOfficeWifi(office.wifiSsid)) {
            // Mobile data counted as available while Wi-Fi is still up (some
            // phones keep both). Look again later rather than spin.
            WifiLostJob.schedule(this, true);
            return false;
        }

        if (state.wifiLostMs == 0L) {
            state.wifiLostMs = System.currentTimeMillis();
            GeofenceStore.savePresence(this, state);
        }
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false; // onStartJob finishes synchronously.
    }

    /**
     * On the office network, or on some Wi-Fi whose name Android won't reveal
     * (can't rule out the office, so don't claim a departure).
     */
    private boolean stillOnOfficeWifi(String officeSsid) {
        String ssid = WifiUtil.currentSsid(this);
        if (ssid != null) return PresenceGate.ssidMatches(officeSsid, ssid);
        return activeNetworkIsWifi();
    }

    private boolean activeNetworkIsWifi() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return false; // Wi-Fi mode needs 23+.
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (cm == null) return false;
        Network n = cm.getActiveNetwork();
        if (n == null) return false;
        NetworkCapabilities caps = cm.getNetworkCapabilities(n);
        return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
    }
}
