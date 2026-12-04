package io.github.ccch1mneyyy.dsh_app.phone;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.test.AndroidTestCase;

import java.util.UUID;

public class CompanionScreenMuteClockTest extends AndroidTestCase {
    private String name;
    private Context isolated;
    private SharedPreferences prefs;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        name = "screen-mute-test-" + UUID.randomUUID();
        prefs = getContext().getSharedPreferences(name, Context.MODE_PRIVATE);
        isolated = new ContextWrapper(getContext()) {
            @Override
            public SharedPreferences getSharedPreferences(String key, int mode) {
                return prefs;
            }
        };
    }

    @Override
    protected void tearDown() throws Exception {
        getContext().deleteSharedPreferences(name);
        super.tearDown();
    }

    public void testExplicitResumeRetiresAnExpiredMuteWithoutCancellingAnActiveCapture() {
        long expired = System.currentTimeMillis() - 3_600_000L;
        assertTrue(prefs.edit().putLong("muted_until_ms", expired).commit());
        ScreenSettings settings = new ScreenSettings(isolated);
        long generation = settings.getCaptureGeneration();
        settings.unmute();
        assertEquals("a clock correction must not bring back a dismissed deadline",
                0L, prefs.getLong("muted_until_ms", -1L));
        assertEquals(generation, settings.getCaptureGeneration());
        assertEquals(0L, ((Number) new ScreenSettings(isolated).snapshot().get("muted_until_ms")).longValue());
    }

    public void testAnActiveMuteEndsOnceAndAnAlreadyClearResumeLeavesCaptureAlone() {
        assertTrue(prefs.edit().putLong("muted_until_ms", System.currentTimeMillis() + 3_600_000L).commit());
        ScreenSettings settings = new ScreenSettings(isolated);
        long generation = settings.getCaptureGeneration();
        settings.unmute();
        assertEquals(0L, prefs.getLong("muted_until_ms", -1L));
        assertEquals(generation + 1, settings.getCaptureGeneration());
        settings.unmute();
        assertEquals(generation + 1, settings.getCaptureGeneration());
    }
}
