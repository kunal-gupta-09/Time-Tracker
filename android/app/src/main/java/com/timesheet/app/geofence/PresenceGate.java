package com.timesheet.app.geofence;

/**
 * Decides when a geofence transition or a Wi-Fi connection counts as
 * "arrived at / left the office". Pure Java (no Android types) so the rules are
 * unit-tested on the JVM — see PresenceGateTest.
 *
 * Two modes, chosen by whether an office Wi-Fi name is configured:
 *
 * GPS only (no Wi-Fi name) — unchanged behaviour: every geofence ENTER is an
 * arrival and every EXIT a departure.
 *
 * GPS + Wi-Fi (shared buildings) — the geofence only says "in the building";
 * arrival requires BOTH being inside the geofence AND connected to the office
 * Wi-Fi, which only reaches the office floor. Requiring both also means a
 * hotspot at home renamed to the office SSID can't fake a punch-in.
 * Departure is still the geofence EXIT: dropping Wi-Fi inside the building
 * (cafeteria, flaky signal) is ignored, which under first-in/last-out just
 * counts as time at work.
 *
 * Departure TIME, though, comes from Wi-Fi when it can: Android reports the
 * geofence EXIT minutes late (often a kilometre down the road), while the
 * moment the phone dropped off office Wi-Fi is when the user actually left the
 * floor. WifiLostJobService records that moment in {@link State#wifiLostMs};
 * {@link #punchOutTime} decides whether to trust it.
 */
public final class PresenceGate {

    /**
     * Longest gap between losing office Wi-Fi and the geofence EXIT for which
     * the Wi-Fi time is used. Covers walking down, the car park and Android's
     * EXIT latency; a longer gap means the user stayed in the building after
     * Wi-Fi dropped (dead spot, meeting room), so the EXIT time is truer.
     */
    public static final long MAX_WIFI_GAP_MS = 15 * 60_000L;

    public enum Action {
        /** Record an arrival (punch-in / re-entry). */
        EMIT_ENTER,
        /** Record a departure (punch-out). */
        EMIT_EXIT,
        /** In the building but not on office Wi-Fi — suggest connecting. */
        HINT,
        NONE,
    }

    /** Persisted between events (see GeofenceStore). Mutated by the methods below. */
    public static final class State {
        public boolean insideFence;
        public boolean atOffice;
        /** Local "YYYY-MM-DD" on which atOffice became true. */
        public String atOfficeDay;
        /**
         * When the phone was last seen leaving office Wi-Fi since arriving or
         * reconnecting; 0 = not since. Cleared by any reconnect, so it is always
         * the latest drop.
         */
        public long wifiLostMs;

        public State() {}

        public State(boolean insideFence, boolean atOffice, String atOfficeDay) {
            this(insideFence, atOffice, atOfficeDay, 0L);
        }

        public State(boolean insideFence, boolean atOffice, String atOfficeDay, long wifiLostMs) {
            this.insideFence = insideFence;
            this.atOffice = atOffice;
            this.atOfficeDay = atOfficeDay;
            this.wifiLostMs = wifiLostMs;
        }
    }

    /**
     * The time to record for a departure.
     *
     * @param exitMs      when the geofence EXIT happened
     * @param wifiLostMs  when office Wi-Fi was lost (0 = unknown)
     * @param notBeforeMs the latest arrival; a Wi-Fi drop before it is stale
     * @return wifiLostMs if it is known and within {@link #MAX_WIFI_GAP_MS}
     *     before the exit, otherwise exitMs
     */
    public static long punchOutTime(long exitMs, long wifiLostMs, long notBeforeMs) {
        if (wifiLostMs <= 0) return exitMs;
        if (wifiLostMs > exitMs) return exitMs;
        if (wifiLostMs < notBeforeMs) return exitMs;
        if (exitMs - wifiLostMs > MAX_WIFI_GAP_MS) return exitMs;
        return wifiLostMs;
    }

    private PresenceGate() {}

    /** Android reports SSIDs wrapped in quotes and, without permission, as "<unknown ssid>". */
    public static String normalizeSsid(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            s = s.substring(1, s.length() - 1);
        }
        if (s.isEmpty() || "<unknown ssid>".equalsIgnoreCase(s)) return null;
        return s;
    }

    public static boolean ssidMatches(String configured, String actual) {
        String c = normalizeSsid(configured);
        String a = normalizeSsid(actual);
        return c != null && a != null && c.equalsIgnoreCase(a);
    }

    /**
     * Already counted as at the office today? A flag left over from an
     * earlier day (an EXIT Android never delivered) must not block today's
     * arrival.
     */
    public static boolean atOfficeToday(State s, String today) {
        return s.atOffice && today.equals(s.atOfficeDay);
    }

    /**
     * In Wi-Fi mode, inside the building and waiting for the office Wi-Fi:
     * either not yet arrived today, or arrived but Wi-Fi has since dropped
     * (a reconnect must clear that drop so it doesn't time the punch-out).
     * While true, WifiJobs' Wi-Fi job checks the network name whenever the
     * phone is on Wi-Fi.
     */
    public static boolean awaitingWifi(State s, String configuredSsid, String today) {
        return normalizeSsid(configuredSsid) != null && s.insideFence
            && (!atOfficeToday(s, today) || s.wifiLostMs > 0);
    }

    private static Action arrive(State s, String today) {
        s.atOffice = true;
        s.atOfficeDay = today;
        s.wifiLostMs = 0L;
        return Action.EMIT_ENTER;
    }

    /**
     * A geofence transition.
     *
     * @param configuredSsid office Wi-Fi name, or null for GPS-only mode
     * @param currentSsid    the Wi-Fi the phone is on right now (may be null)
     * @param today          local "YYYY-MM-DD" of the event
     */
    public static Action onFence(State s, boolean inside, String configuredSsid,
                                 String currentSsid, String today) {
        boolean wasAtOffice = s.atOffice;
        s.insideFence = inside;

        if (!inside) {
            // The caller reads wifiLostMs for the punch-out time BEFORE this.
            s.atOffice = false;
            s.atOfficeDay = null;
            s.wifiLostMs = 0L;
            if (normalizeSsid(configuredSsid) == null) return Action.EMIT_EXIT;
            // Wi-Fi mode: only someone who actually reached the office leaves
            // it. Walking through the lobby never punched in, so no punch-out.
            // (Deliberately not day-checked: an overnight shift exits tomorrow.)
            return wasAtOffice ? Action.EMIT_EXIT : Action.NONE;
        }

        if (normalizeSsid(configuredSsid) == null) {
            // GPS only: unchanged — every ENTER is an arrival. Duplicate
            // deliveries are filtered by the caller's time window.
            return arrive(s, today);
        }

        if (atOfficeToday(s, today)) return Action.NONE;
        if (ssidMatches(configuredSsid, currentSsid)) return arrive(s, today);
        return Action.HINT;
    }

    /** The phone is on a Wi-Fi network (WifiJobs' Wi-Fi job, or app open). */
    public static Action onWifiJoined(State s, String configuredSsid, String joinedSsid, String today) {
        if (normalizeSsid(configuredSsid) == null) return Action.NONE; // GPS-only mode
        if (!ssidMatches(configuredSsid, joinedSsid)) return Action.NONE;
        // Same name outside the office geofence: a lookalike hotspot, or a
        // geofence state we don't know yet. Never an arrival.
        if (!s.insideFence) return Action.NONE;
        // Back on office Wi-Fi: any earlier drop (cafeteria, dead spot) was
        // not the departure. The next drop is the one that counts.
        s.wifiLostMs = 0L;
        // Roaming between access points / reconnecting on the same floor.
        if (atOfficeToday(s, today)) return Action.NONE;
        return arrive(s, today);
    }
}
