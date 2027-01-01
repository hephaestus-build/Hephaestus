package de.tum.cit.aet.hephaestus.platform.tenancy;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * What a pass remembers between its runs, such as a cursor or a due time. An {@link OrganizationJob} visits one
 * organization after another with one bean, so a plain field gives the answer of one organization to the next one.
 */
public final class PerOrganization<T> {
    private final Map<Long, T> values = new ConcurrentHashMap<>();
    private final Supplier<T> initial;

    /** @param initial the state of an organization before its first run */
    public PerOrganization(Supplier<T> initial) {
        this.initial = initial;
    }

    public T current() {
        return values.computeIfAbsent(OrganizationJobs.requireCurrent().id(), ignored -> initial.get());
    }

    public void set(T value) {
        values.put(OrganizationJobs.requireCurrent().id(), value);
    }
}
