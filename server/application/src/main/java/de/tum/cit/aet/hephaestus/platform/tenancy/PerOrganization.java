package de.tum.cit.aet.hephaestus.platform.tenancy;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import java.time.Duration;
import java.util.function.Supplier;

/**
 * What a pass remembers between its runs, such as a cursor or a due time. An {@link OrganizationJob} visits one
 * organization after another with one bean, so a plain field gives the answer of one organization to the next one.
 * It never holds the data or the ID of one workspace or person. No replica hears that an organization was deleted, so
 * each one forgets an organization that no pass visited for a day. Each pass runs more often than that.
 */
public final class PerOrganization<T> {
    private static final Duration KEPT = Duration.ofDays(1);

    private final Cache<Long, T> values;
    private final Supplier<T> initial;

    /** @param initial the state of an organization before its first run */
    public PerOrganization(Supplier<T> initial) {
        this(initial, Ticker.systemTicker());
    }

    PerOrganization(Supplier<T> initial, Ticker ticker) {
        this.initial = initial;
        this.values =
                Caffeine.newBuilder().expireAfterAccess(KEPT).ticker(ticker).build();
    }

    public T current() {
        return values.get(OrganizationJobs.requireCurrent().id(), ignored -> initial.get());
    }

    public void set(T value) {
        values.put(OrganizationJobs.requireCurrent().id(), value);
    }
}
