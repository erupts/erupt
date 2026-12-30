package xyz.erupt.ai.resume;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicLong;

/** Test clock: only advances when the test asks it to, so TTL/duration never need real sleeps. */
public class MutableClock extends Clock {

    private final AtomicLong millis = new AtomicLong(1_700_000_000_000L);

    @Override
    public ZoneId getZone() {
        return ZoneId.of("UTC");
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }

    @Override
    public Instant instant() {
        return Instant.ofEpochMilli(millis.get());
    }

    public void reset() {
        millis.set(1_700_000_000_000L);
    }

    public long advanceMillis(long delta) {
        return millis.addAndGet(delta);
    }

}
