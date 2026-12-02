package com.timesheet.app.geofence;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Runs the jobs scheduled by {@link WifiJobs}. Both finish synchronously. */
public class WifiJobService extends JobService {

    @Override
    public boolean onStartJob(JobParameters params) {
        GeofenceStore.Office office = GeofenceStore.getOffice(this);
        if (office == null || office.wifiSsid == null) return false;

        if (params.getJobId() == WifiJobs.JOB_ARRIVAL) {
            int attempt = params.getExtras().getInt(WifiJobs.EXTRA_ATTEMPT, 0);
            runArrival(office, attempt);
        } else if (params.getJobId() == WifiJobs.JOB_LOST) {
            runLost(office);
        }
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }

    /** On some Wi-Fi while in the building: is it the office one yet? */
    private void runArrival(GeofenceStore.Office office, int attempt) {
        long now = System.currentTimeMillis();
        String today = GeofenceStore.localDate(now);
        PresenceGate.State state = GeofenceStore.getPresence(this);

        if (!PresenceGate.awaitingWifi(state, office.wifiSsid, today)) {
            AutoPunchLog.log(this, "arrival-job", "not needed (" + AutoPunchLog.describe(state) + ")");
            return;
        }

        String ssid = WifiUtil.currentSsid(this);
        PresenceGate.Action action = PresenceGate.onWifiJoined(state, office.wifiSsid, ssid, today);
        GeofenceStore.savePresence(this, state);
        AutoPunchLog.log(this, "arrival-job", "#" + attempt + " " + AutoPunchLog.describeWifi(this)
            + " -> " + action);

        if (action == PresenceGate.Action.EMIT_ENTER) {
            AutoPunchEvents.apply(this, office, action, now);
        } else {
            WifiJobs.scheduleArrival(this, attempt + 1);
        }
    }

    /** On mobile data after arriving: office Wi-Fi has just dropped. */
    private void runLost(GeofenceStore.Office office) {
        PresenceGate.State state = GeofenceStore.getPresence(this);
        if (!state.atOffice) return; // Already punched out; nothing to time.

        if (stillOnOfficeWifi(office.wifiSsid)) {
            AutoPunchLog.log(this, "lost-job", "still on office Wi-Fi; re-checking later");
            WifiJobs.recheckLost(this);
            return;
        }

        if (state.wifiLostMs == 0L) {
            state.wifiLostMs = System.currentTimeMillis();
            GeofenceStore.savePresence(this, state);
        }
        AutoPunchLog.log(this, "lost-job", "office Wi-Fi lost at " + GeofenceStore.localTime(state.wifiLostMs));
    }

    /**
     * On the office network, or on some Wi-Fi whose name Android won't reveal
     * (can't rule out the office, so don't claim a departure).
     */
    private boolean stillOnOfficeWifi(String officeSsid) {
        String ssid = WifiUtil.currentSsid(this);
        if (ssid != null) return PresenceGate.ssidMatches(officeSsid, ssid);
        return WifiUtil.onWifiTransport(this);
    }
}
