package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineApiClient.PageReader;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** Who waits when Outline limits a read. */
public enum LimitWaits implements PageReader {
    /** A job waits for a short limit itself: with its limits on, Outline allows 25 exports a minute. */
    JOB(2),
    /** The inbox waits for a delivery, and that wait costs the event no attempt. */
    DELIVERY(0);

    /** A longer limit ends the pass, so that one page cannot hold the workspace's sync for it. */
    private static final Duration LONGEST = Duration.ofMinutes(1);

    private final int perRead;

    LimitWaits(int perRead) {
        this.perRead = perRead;
    }

    @Override
    public <T extends @Nullable Object> T read(Supplier<T> request) {
        for (int waits = 0; ; waits++) {
            try {
                return request.get();
            } catch (ThrottleException limited) {
                Duration wait = Duration.between(Instant.now(), limited.until());
                if (waits == perRead || wait.compareTo(LONGEST) > 0 || !slept(wait)) throw limited;
            }
        }
    }

    /** Whether the wait is over. False if the server stops this thread meanwhile. */
    private static boolean slept(Duration wait) {
        try {
            if (wait.isPositive()) Thread.sleep(wait);
            return true;
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
