package com.timesheet.app.geofence;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * A short on-device history of what auto punch saw and decided: each geofence
 * transition, Wi-Fi callback and job run, with the Wi-Fi name Android reported
 * and the resulting action. Shown under Auto punch → Diagnostics so a missed
 * punch can be explained without a USB cable and adb.
 *
 * Contains only timestamps, event names and the Wi-Fi name the user already
 * configured or the phone is on — never coordinates. Kept on the phone.
 */
final class AutoPunchLog {

    private static final String TAG = "AutoPunch";
    private static final String PREFS = "tt_autopunch_log";
    private static final String K_LINES = "lines";
    private static final int MAX_LINES = 200;

    private AutoPunchLog() {}

    static synchronized void log(Context ctx, String source, String message) {
        String line = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date())
            + "  " + source + ": " + message;
        Log.i(TAG, line);

        SharedPreferences p = prefs(ctx);
        JSONArray lines = read(p);
        lines.put(line);
        while (lines.length() > MAX_LINES) lines.remove(0);
        // commit(): receivers may be killed right after onReceive returns.
        p.edit().putString(K_LINES, lines.toString()).commit();
    }

    static synchronized JSONArray lines(Context ctx) {
        return read(prefs(ctx));
    }

    static synchronized void clear(Context ctx) {
        prefs(ctx).edit().remove(K_LINES).apply();
    }

    /** Compact presence state for log lines. */
    static String describe(PresenceGate.State s) {
        return "inside=" + s.insideFence
            + " atOffice=" + s.atOffice + (s.atOfficeDay == null ? "" : "(" + s.atOfficeDay + ")")
            + (s.wifiLostMs > 0 ? " wifiLost=" + GeofenceStore.localTime(s.wifiLostMs) : "");
    }

    /** Wi-Fi name for log lines, distinguishing "hidden" from "not on Wi-Fi". */
    static String describeWifi(Context ctx) {
        String ssid = WifiUtil.currentSsid(ctx);
        if (ssid != null) return "wifi=\"" + ssid + "\"";
        return WifiUtil.onWifiTransport(ctx) ? "wifi=<name hidden>" : "wifi=none";
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static JSONArray read(SharedPreferences p) {
        try {
            return new JSONArray(p.getString(K_LINES, "[]"));
        } catch (org.json.JSONException e) {
            return new JSONArray();
        }
    }
}
