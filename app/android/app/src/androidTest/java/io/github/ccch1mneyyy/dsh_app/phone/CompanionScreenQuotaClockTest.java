package io.github.ccch1mneyyy.dsh_app.phone;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.test.AndroidTestCase;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

public class CompanionScreenQuotaClockTest extends AndroidTestCase {
    private static final long HOUR = 3_600_000L;
    private String name;
    private SharedPreferences prefs;
    private Context isolated;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        name = "screen-quota-test-" + UUID.randomUUID();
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

    private void seed(List<Long> times) {
        assertTrue(prefs.edit().putInt("serious_per_hour", 10)
                .putString("serious", TextUtils.join(",", times)).commit());
    }

    private List<Long> times() {
        List<Long> times = new ArrayList<>();
        for (String entry : prefs.getString("serious", "").split(",")) {
            if (!entry.isEmpty()) times.add(Long.parseLong(entry));
        }
        return times;
    }

    public void testCorrectedClockStopsBlockingAfterOneHourAndReopensWithoutNewCharges() {
        long now = System.currentTimeMillis();
        seed(Collections.nCopies(10, now + 48 * HOUR));
        ScreenSettings settings = new ScreenSettings(isolated);
        assertTrue(settings.reserve("cheap"));
        assertFalse(settings.reserve("serious"));
        List<Long> first = times();
        assertEquals(10, first.size());
        assertFalse(settings.reserve("serious"));
        assertFalse(new ScreenSettings(isolated).reserve("serious"));
        assertEquals(first, times());

        // Age exactly the persisted slots as if the corrected clock advanced.
        List<Long> later = new ArrayList<>();
        for (long time : first) later.add(time - HOUR - 1000);
        seed(later);
        assertTrue("a fresh owner can speak after a full corrected hour", new ScreenSettings(isolated).reserve("serious"));
        assertEquals(1, times().size());
    }

    public void testOnlyFutureTimesMoveAndNormalForwardTimeExpiresOldSlots() {
        long now = System.currentTimeMillis();
        List<Long> mixed = new ArrayList<>(Collections.nCopies(8, now - HOUR / 2));
        mixed.add(now + HOUR);
        mixed.add(now + 2 * HOUR);
        seed(mixed);
        assertFalse(new ScreenSettings(isolated).reserve("serious"));
        List<Long> saved = times();
        assertEquals(mixed.subList(0, 8), saved.subList(0, 8));
        assertEquals(10, saved.size());
        for (long time : saved.subList(8, 10)) assertTrue(time >= now && time <= System.currentTimeMillis());

        seed(Collections.nCopies(10, now - HOUR / 2));
        assertFalse(new ScreenSettings(isolated).reserve("serious"));
        assertEquals(Collections.nCopies(10, now - HOUR / 2), times());
        seed(Collections.nCopies(10, now - 2 * HOUR));
        assertTrue(new ScreenSettings(isolated).reserve("serious"));
        assertEquals(1, times().size());
    }
}
