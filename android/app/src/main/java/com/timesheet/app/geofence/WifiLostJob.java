package com.timesheet.app.geofence;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.util.Log;

/**
 * Schedules {@link WifiLostJobService}: "run me once the phone is on mobile
 * data". That happens the moment office Wi-Fi drops, so the job's run time is
 * the user's real departure from the floor — minutes earlier than Android's
 * geofence EXIT. See PresenceGate.punchOutTime for how it is used.
 *
 * Why a job: Android never wakes a closed app when Wi-Fi is LOST (the
 * PendingIntent network callback only fires on connect, and connectivity
 * broadcasts no longer reach manifest receivers). JobScheduler, though, does
 * start the app when a job's network constraint becomes satisfied.
 *
 * Best effort: with mobile data off, or a phone that defers the job, nothing
 * is recorded and the punch-out falls back to the EXIT time, as before.
 */
final class WifiLostJob {

    private static final String TAG = "AutoPunch";
    static final int JOB_ID = 4201;

    /** Re-check cadence if the job ran while still on office Wi-Fi. */
    private static final long RECHECK_DELAY_MS = 5 * 60_000L;

    private WifiLostJob() {}

    /** Arm the job right after arriving / reconnecting to office Wi-Fi. */
    static void schedule(Context ctx) {
        schedule(ctx, false);
    }

    /**
     * @param recheck true when the job just ran but the phone was still on
     *     office Wi-Fi — some phones keep mobile data up alongside Wi-Fi and
     *     count that as "on cellular". Wait a while instead of looping.
     */
    static void schedule(Context ctx, boolean recheck) {
        if (!GeofenceRegistrar.wifiSupported()) return;
        Context app = ctx.getApplicationContext();
        JobScheduler js = scheduler(app);
        if (js == null) return;

        if (!recheck && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Expedited: not deferred by App Standby buckets, so it runs within
            // seconds of Wi-Fi dropping even if the app hasn't been opened today.
            try {
                if (js.schedule(builder(app).setExpedited(true).build()) == JobScheduler.RESULT_SUCCESS) {
                    return;
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "Expedited Wi-Fi-lost job rejected; using a regular job", e);
            }
        }

        JobInfo.Builder b = builder(app);
        if (recheck) b.setMinimumLatency(RECHECK_DELAY_MS);
        try {
            js.schedule(b.build());
        } catch (RuntimeException e) {
            // Punch-out still works, just with the geofence EXIT time.
            Log.w(TAG, "Wi-Fi-lost job could not be scheduled", e);
        }
    }

    static void cancel(Context ctx) {
        JobScheduler js = scheduler(ctx.getApplicationContext());
        if (js != null) js.cancel(JOB_ID);
    }

    private static JobScheduler scheduler(Context app) {
        return (JobScheduler) app.getSystemService(Context.JOB_SCHEDULER_SERVICE);
    }

    @SuppressWarnings("deprecation")
    private static JobInfo.Builder builder(Context app) {
        JobInfo.Builder b = new JobInfo.Builder(JOB_ID, new ComponentName(app, WifiLostJobService.class))
            // Survive a reboot while at the office (RECEIVE_BOOT_COMPLETED is held).
            .setPersisted(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            b.setRequiredNetworkType(JobInfo.NETWORK_TYPE_CELLULAR);
        } else {
            b.setRequiredNetworkType(JobInfo.NETWORK_TYPE_METERED);
        }
        return b;
    }
}
