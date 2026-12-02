package com.timesheet.app.geofence;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.timesheet.app.geofence.PresenceGate.Action;
import com.timesheet.app.geofence.PresenceGate.State;

import org.junit.Test;

public class PresenceGateTest {

    private static final String OFFICE = "AcmeCorp";
    private static final String D1 = "2026-11-24";
    private static final String D2 = "2026-11-25";

    // ---------------- Wi-Fi mode ----------------

    @Test
    public void enterThenJoinWifi_arrivesOnWifi() {
        State s = new State();
        assertEquals(Action.HINT, PresenceGate.onFence(s, true, OFFICE, null, D1));
        assertFalse(s.atOffice);
        assertEquals(Action.EMIT_ENTER, PresenceGate.onWifiJoined(s, OFFICE, "\"AcmeCorp\"", D1));
        assertTrue(s.atOffice);
    }

    @Test
    public void wifiThenEnter_arrivesOnEnter() {
        State s = new State();
        // Wi-Fi joined before the geofence reported ENTER: can't count yet.
        assertEquals(Action.NONE, PresenceGate.onWifiJoined(s, OFFICE, OFFICE, D1));
        assertEquals(Action.EMIT_ENTER, PresenceGate.onFence(s, true, OFFICE, OFFICE, D1));
    }

    @Test
    public void enterWithoutWifi_hintsOnly() {
        State s = new State();
        assertEquals(Action.HINT, PresenceGate.onFence(s, true, OFFICE, "CafeteriaGuest", D1));
        assertFalse(s.atOffice);
    }

    @Test
    public void lookalikeHotspotOutsideFence_ignored() {
        State s = new State();
        assertEquals(Action.NONE, PresenceGate.onWifiJoined(s, OFFICE, OFFICE, D1));
        assertFalse(s.atOffice);
    }

    @Test
    public void roamingAndReconnecting_singleArrival() {
        State s = new State();
        PresenceGate.onFence(s, true, OFFICE, null, D1);
        assertEquals(Action.EMIT_ENTER, PresenceGate.onWifiJoined(s, OFFICE, OFFICE, D1));
        assertEquals(Action.NONE, PresenceGate.onWifiJoined(s, OFFICE, OFFICE, D1));
        assertEquals(Action.NONE, PresenceGate.onWifiJoined(s, OFFICE, OFFICE, D1));
        // A duplicate geofence ENTER while already counted is also nothing.
        assertEquals(Action.NONE, PresenceGate.onFence(s, true, OFFICE, OFFICE, D1));
    }

    @Test
    public void exitThenReturn_reEnters() {
        State s = new State();
        PresenceGate.onFence(s, true, OFFICE, OFFICE, D1);
        assertEquals(Action.EMIT_EXIT, PresenceGate.onFence(s, false, OFFICE, null, D1));
        assertFalse(s.atOffice);
        assertFalse(s.insideFence);
        PresenceGate.onFence(s, true, OFFICE, null, D1);
        assertEquals(Action.EMIT_ENTER, PresenceGate.onWifiJoined(s, OFFICE, OFFICE, D1));
    }

    @Test
    public void lobbyVisitWithoutReachingOffice_noPunchOut() {
        State s = new State();
        PresenceGate.onFence(s, true, OFFICE, null, D1); // hint
        assertEquals(Action.NONE, PresenceGate.onFence(s, false, OFFICE, null, D1));
    }

    @Test
    public void overnightExit_stillPunchesOut() {
        State s = new State();
        PresenceGate.onFence(s, true, OFFICE, OFFICE, D1);
        assertEquals(Action.EMIT_EXIT, PresenceGate.onFence(s, false, OFFICE, null, D2));
    }

    @Test
    public void staleAtOfficeFromMissedExit_doesNotBlockNextDay() {
        // Arrived yesterday; Android never delivered the EXIT.
        State s = new State(true, true, D1);
        assertEquals(Action.EMIT_ENTER, PresenceGate.onWifiJoined(s, OFFICE, OFFICE, D2));
        assertEquals(D2, s.atOfficeDay);
    }

    // ---------------- Punch-out time from the Wi-Fi drop ----------------

    private static final long MIN = 60_000L;
    private static final long T0 = 1_000_000_000_000L; // arbitrary epoch ms

    @Test
    public void punchOutTime_usesWifiDropWithinGap() {
        // Arrived T0, Wi-Fi dropped at +8h, Android reported EXIT 4 min later.
        long lost = T0 + 480 * MIN;
        assertEquals(lost, PresenceGate.punchOutTime(lost + 4 * MIN, lost, T0));
        // Exactly at the cap still counts.
        assertEquals(lost, PresenceGate.punchOutTime(lost + 15 * MIN, lost, T0));
    }

    @Test
    public void punchOutTime_fallsBackToExit() {
        long exit = T0 + 480 * MIN;
        // No drop recorded (mobile data off, job deferred).
        assertEquals(exit, PresenceGate.punchOutTime(exit, 0L, T0));
        // Dropped Wi-Fi in a meeting room an hour before actually leaving.
        assertEquals(exit, PresenceGate.punchOutTime(exit, exit - 60 * MIN, T0));
        // A drop from before the latest arrival is stale.
        assertEquals(exit, PresenceGate.punchOutTime(exit, T0 - MIN, T0));
        // Clock oddity: drop "after" the exit.
        assertEquals(exit, PresenceGate.punchOutTime(exit, exit + MIN, T0));
    }

    @Test
    public void rejoiningOfficeWifi_clearsDrop() {
        State s = new State();
        PresenceGate.onFence(s, true, OFFICE, OFFICE, D1);
        s.wifiLostMs = T0; // cafeteria dead spot
        // Back at the desk: already at office, so no event — but the drop is void.
        assertEquals(Action.NONE, PresenceGate.onWifiJoined(s, OFFICE, OFFICE, D1));
        assertEquals(0L, s.wifiLostMs);
    }

    @Test
    public void otherWifi_doesNotClearDrop() {
        State s = new State();
        PresenceGate.onFence(s, true, OFFICE, OFFICE, D1);
        s.wifiLostMs = T0;
        PresenceGate.onWifiJoined(s, OFFICE, "CafeteriaGuest", D1);
        assertEquals(T0, s.wifiLostMs);
    }

    @Test
    public void exitAndArrival_clearDrop() {
        State s = new State();
        PresenceGate.onFence(s, true, OFFICE, OFFICE, D1);
        s.wifiLostMs = T0;
        assertEquals(Action.EMIT_EXIT, PresenceGate.onFence(s, false, OFFICE, null, D1));
        assertEquals(0L, s.wifiLostMs);

        s.wifiLostMs = T0; // leftover, e.g. restored from an old save
        PresenceGate.onFence(s, true, OFFICE, null, D1);
        assertEquals(Action.EMIT_ENTER, PresenceGate.onWifiJoined(s, OFFICE, OFFICE, D1));
        assertEquals(0L, s.wifiLostMs);
    }

    @Test
    public void awaitingWifi_onlyInsideAndNotYetArrived() {
        State s = new State();
        assertFalse(PresenceGate.awaitingWifi(s, OFFICE, D1));      // outside
        PresenceGate.onFence(s, true, OFFICE, null, D1);           // hint
        assertTrue(PresenceGate.awaitingWifi(s, OFFICE, D1));       // keep checking
        assertFalse(PresenceGate.awaitingWifi(s, null, D1));        // GPS-only: never
        // Name was hidden on the first look, readable on a re-check.
        assertEquals(Action.NONE, PresenceGate.onWifiJoined(s, OFFICE, null, D1));
        assertEquals(Action.EMIT_ENTER, PresenceGate.onWifiJoined(s, OFFICE, OFFICE, D1));
        assertFalse(PresenceGate.awaitingWifi(s, OFFICE, D1));      // arrived: stop
        // Stale arrival from yesterday doesn't stop today's checks.
        assertTrue(PresenceGate.awaitingWifi(s, OFFICE, D2));
        // Arrived, then Wi-Fi dropped inside the building: watch for the
        // reconnect that voids the drop.
        s.wifiLostMs = T0;
        assertTrue(PresenceGate.awaitingWifi(s, OFFICE, D1));
        PresenceGate.onWifiJoined(s, OFFICE, OFFICE, D1);
        assertFalse(PresenceGate.awaitingWifi(s, OFFICE, D1));
    }

    // ---------------- GPS-only mode (unchanged behaviour) ----------------

    @Test
    public void gpsOnly_everyEnterAndExitEmits() {
        State s = new State();
        assertEquals(Action.EMIT_ENTER, PresenceGate.onFence(s, true, null, null, D1));
        assertEquals(Action.EMIT_EXIT, PresenceGate.onFence(s, false, null, null, D1));
        assertEquals(Action.EMIT_ENTER, PresenceGate.onFence(s, true, null, null, D1));
    }

    @Test
    public void gpsOnly_wifiEventsIgnored() {
        State s = new State();
        PresenceGate.onFence(s, true, null, null, D1);
        assertEquals(Action.NONE, PresenceGate.onWifiJoined(s, null, OFFICE, D1));
    }

    // ---------------- SSID matching ----------------

    @Test
    public void ssidMatching_ignoresQuotesAndCase() {
        assertTrue(PresenceGate.ssidMatches("AcmeCorp", "\"acmecorp\""));
        assertTrue(PresenceGate.ssidMatches("\"AcmeCorp\"", " AcmeCorp "));
        assertFalse(PresenceGate.ssidMatches("AcmeCorp", "AcmeCorp-Guest"));
        assertFalse(PresenceGate.ssidMatches("AcmeCorp", null));
        assertFalse(PresenceGate.ssidMatches(null, "AcmeCorp"));
    }

    @Test
    public void unknownSsid_neverMatches() {
        assertNull(PresenceGate.normalizeSsid("<unknown ssid>"));
        assertFalse(PresenceGate.ssidMatches("AcmeCorp", "<unknown ssid>"));
    }
}
