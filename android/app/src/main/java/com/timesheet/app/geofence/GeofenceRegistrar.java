package com.timesheet.app.geofence;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;

import androidx.core.content.ContextCompat;

import com.google.android.gms.location.Geofence;
import com.google.android.gms.location.GeofencingClient;
import com.google.android.gms.location.GeofencingRequest;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;

import java.util.Collections;

/**
 * Adds / removes the single office geofence. Shared by the plugin (user set or
 * changed their office) and BootReceiver (Android drops all geofences on reboot
 * and on app update).
 */
public final class GeofenceRegistrar {

    static final String GEOFENCE_ID = "office";

    private GeofenceRegistrar() {}

    public static boolean hasForegroundLocation(Context ctx) {
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
            == PackageManager.PERMISSION_GRANTED;
    }

    /** Pre-Android 10 there is no separate background grant; foreground covers it. */
    public static boolean hasBackgroundLocation(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return hasForegroundLocation(ctx);
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            == PackageManager.PERMISSION_GRANTED;
    }

    static PendingIntent pendingIntent(Context ctx) {
        Intent intent = new Intent(ctx, GeofenceBroadcastReceiver.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        // Geofencing fills in the transition extras, so the intent must be
        // mutable on Android 12+ — FLAG_IMMUTABLE here silently breaks delivery.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags |= PendingIntent.FLAG_MUTABLE;
        return PendingIntent.getBroadcast(ctx, 0, intent, flags);
    }

    /**
     * Registers the office geofence.
     *
     * @param initialEnter fire ENTER immediately if the phone is already inside.
     *     True only when the user has just set or changed the office; false on
     *     reboot / app-open re-registration, where an immediate ENTER would
     *     reopen a day the user had deliberately punched out of.
     */
    @SuppressLint("MissingPermission")
    public static Task<Void> register(Context ctx, GeofenceStore.Office office, boolean initialEnter) {
        Context app = ctx.getApplicationContext();
        if (!hasForegroundLocation(app) || !hasBackgroundLocation(app)) {
            return Tasks.forException(new SecurityException(
                "Location permission \"Allow all the time\" is required for auto punch."));
        }

        Geofence fence = new Geofence.Builder()
            .setRequestId(GEOFENCE_ID)
            .setCircularRegion(office.lat, office.lng, office.radius)
            .setExpirationDuration(Geofence.NEVER_EXPIRE)
            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER | Geofence.GEOFENCE_TRANSITION_EXIT)
            // Report transitions as soon as Android notices them. Batching
            // (60 s before) pushed the EXIT a kilometre down the road; geofencing
            // stays on the fused low-power provider either way. In Wi-Fi mode
            // the punch-out time comes from the Wi-Fi drop anyway (WifiLostJob).
            .setNotificationResponsiveness(0)
            .build();

        GeofencingRequest request = new GeofencingRequest.Builder()
            .setInitialTrigger(initialEnter ? GeofencingRequest.INITIAL_TRIGGER_ENTER : 0)
            .addGeofence(fence)
            .build();

        // Wi-Fi mode watches network connections too. Done here so BootReceiver
        // (which calls register) restores it after a reboot as well.
        if (office.wifiSsid != null) {
            registerWifi(app);
        } else {
            unregisterWifi(app);
            WifiJobs.cancelAll(app); // Switched to GPS-only mode.
        }

        GeofencingClient client = LocationServices.getGeofencingClient(app);
        // Replace, not add alongside: remove first so a changed radius takes effect.
        return client.removeGeofences(Collections.singletonList(GEOFENCE_ID))
            .continueWithTask(t -> client.addGeofences(request, pendingIntent(app)))
            .addOnSuccessListener(v -> {
                GeofenceStore.setRegisteredSignature(app, office.signature());
                AutoPunchLog.log(app, "register", "geofence " + (int) office.radius + " m"
                    + (office.wifiSsid == null ? ", GPS only" : ", Wi-Fi \"" + office.wifiSsid + "\""));
            })
            .addOnFailureListener(e -> {
                GeofenceStore.setRegisteredSignature(app, null);
                AutoPunchLog.log(app, "register", "FAILED: " + e.getMessage());
            });
    }

    public static Task<Void> unregister(Context ctx) {
        Context app = ctx.getApplicationContext();
        GeofenceStore.setRegisteredSignature(app, null);
        unregisterWifi(app);
        WifiJobs.cancelAll(app);
        return LocationServices.getGeofencingClient(app)
            .removeGeofences(Collections.singletonList(GEOFENCE_ID));
    }

    // ---------------- Office Wi-Fi (PresenceGate's second signal) ----------------

    /** PendingIntent-based network callbacks need API 23. */
    public static boolean wifiSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.M;
    }

    private static PendingIntent wifiPendingIntent(Context ctx) {
        Intent intent = new Intent(ctx, WifiReceiver.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        // ConnectivityManager adds the network extras, so it must be mutable.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags |= PendingIntent.FLAG_MUTABLE;
        return PendingIntent.getBroadcast(ctx, 1, intent, flags);
    }

    /**
     * Delivered to WifiReceiver whenever a Wi-Fi network becomes available,
     * including with the app killed. Registering the same PendingIntent again
     * replaces the earlier request, so this is safe to call repeatedly.
     */
    static void registerWifi(Context ctx) {
        if (!wifiSupported()) return;
        ConnectivityManager cm = ctx.getSystemService(ConnectivityManager.class);
        if (cm == null) return;
        NetworkRequest req = new NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build();
        try {
            cm.registerNetworkCallback(req, wifiPendingIntent(ctx));
        } catch (RuntimeException e) {
            // e.g. TooManyRequestsException on a misbehaving device. GPS still works.
            AutoPunchLog.log(ctx, "register", "Wi-Fi callback FAILED: " + e);
        }
    }

    private static void unregisterWifi(Context ctx) {
        if (!wifiSupported()) return;
        ConnectivityManager cm = ctx.getSystemService(ConnectivityManager.class);
        if (cm == null) return;
        try {
            cm.unregisterNetworkCallback(wifiPendingIntent(ctx));
        } catch (RuntimeException ignored) {
            // Wasn't registered.
        }
    }
}
