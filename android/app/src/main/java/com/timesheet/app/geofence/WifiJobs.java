package com.timesheet.app.geofence;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.os.PersistableBundle;
import android.util.Log;

/**
 * The two JobScheduler jobs behind Wi-Fi mode, both run by WifiJobService.
 *
 * ARRIVAL — "run when the phone is on Wi-Fi", armed when the geofence says
 * we're in the building but not yet on office Wi-Fi. It's a second path to
 * punch-in besides WifiReceiver's connect callback, which some phones
 * delay or drop, and which can fire before Android reveals the Wi-Fi name.
 * If the name doesn't match yet, it re-checks every couple of minutes while
 * still in the building (bounded by MAX_ARRIVAL_ATTEMPTS).
 *
 * LOST — "run when the phone is on mobile data", armed on arrival. Office
 * Wi-Fi dropping is what puts the phone on mobile data, so its run time is
 * when the user left the floor; that times the punch-out (see
 * PresenceGate.punchOutTime). Android never wakes a closed app on Wi-Fi LOSS
 * any other way.
 *
 * Both are best effort: if they never run, punch-in waits for the connect
 * callback / next app open, and punch-out uses the geofence EXIT time.
 */
final class WifiJobs {

    private static final String TAG = "AutoPunch";

    static final int JOB_LOST = 4201;
    static final int JOB_ARRIVAL = 4202;

    static final String EXTRA_ATTEMPT = "attempt";
    /** ~2 h of re-checks at RECHECK_DELAY_MS — longer than any walk up. */
    static final int MAX_ARRIVAL_ATTEMPTS = 60;
    private static final long RECHECK_DELAY_MS = 2 * 60_000L;

    private WifiJobs() {}

    // ---------------- Arrival ----------------

    /** First check: as soon as the phone is on Wi-Fi. */
    static void scheduleArrival(Context ctx) {
        scheduleArrival(ctx, 0);
    }

    /** @param attempt 0 = immediate; later attempts wait RECHECK_DELAY_MS. */
    static void scheduleArrival(Context ctx, int attempt) {
        if (attempt >= MAX_ARRIVAL_ATTEMPTS) {
            AutoPunchLog.log(ctx, "arrival-job", "giving up after " + attempt + " checks");
            return;
        }
        PersistableBundle extras = new PersistableBundle();
        extras.putInt(EXTRA_ATTEMPT, attempt);
        schedule(ctx, JOB_ARRIVAL, JobInfo.NETWORK_TYPE_UNMETERED, extras, attempt == 0 ? 0 : RECHECK_DELAY_MS);
    }

    static void cancelArrival(Context ctx) {
        cancel(ctx, JOB_ARRIVAL);
    }

    // ---------------- Lost ----------------

    static void scheduleLost(Context ctx) {
        schedule(ctx, JOB_LOST, cellularType(), null, 0);
    }

    /**
     * The job ran but the phone was still on office Wi-Fi — some phones keep
     * mobile data up alongside Wi-Fi and count that as "on cellular". Wait a
     * while instead of looping.
     */
    static void recheckLost(Context ctx) {
        schedule(ctx, JOB_LOST, cellularType(), null, 5 * 60_000L);
    }

    static void cancelLost(Context ctx) {
        cancel(ctx, JOB_LOST);
    }

    static void cancelAll(Context ctx) {
        cancelArrival(ctx);
        cancelLost(ctx);
    }

    // ---------------- Plumbing ----------------

    @SuppressWarnings("deprecation")
    private static int cellularType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            ? JobInfo.NETWORK_TYPE_CELLULAR
            : JobInfo.NETWORK_TYPE_METERED;
    }

    private static void schedule(Context ctx, int id, int networkType, PersistableBundle extras, long delayMs) {
        if (!GeofenceRegistrar.wifiSupported()) return;
        Context app = ctx.getApplicationContext();
        JobScheduler js = scheduler(app);
        if (js == null) return;

        if (delayMs == 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Expedited: exempt from App Standby deferral, so it runs within
            // seconds of the network changing even if the app is rarely opened.
            try {
                JobInfo job = builder(app, id, networkType, extras).setExpedited(true).build();
                if (js.schedule(job) == JobScheduler.RESULT_SUCCESS) return;
            } catch (RuntimeException e) {
                Log.w(TAG, "Expedited job " + id + " rejected; using a regular job", e);
            }
        }

        JobInfo.Builder b = builder(app, id, networkType, extras);
        if (delayMs > 0) b.setMinimumLatency(delayMs);
        try {
            js.schedule(b.build());
        } catch (RuntimeException e) {
            AutoPunchLog.log(app, "jobs", "could not schedule job " + id + ": " + e.getMessage());
        }
    }

    private static JobInfo.Builder builder(Context app, int id, int networkType, PersistableBundle extras) {
        JobInfo.Builder b = new JobInfo.Builder(id, new ComponentName(app, WifiJobService.class))
            .setRequiredNetworkType(networkType)
            // Survive a reboot while at the office (RECEIVE_BOOT_COMPLETED is held).
            .setPersisted(true);
        if (extras != null) b.setExtras(extras);
        return b;
    }

    private static void cancel(Context ctx, int id) {
        JobScheduler js = scheduler(ctx.getApplicationContext());
        if (js != null) js.cancel(id);
    }

    private static JobScheduler scheduler(Context app) {
        return (JobScheduler) app.getSystemService(Context.JOB_SCHEDULER_SERVICE);
    }
}
