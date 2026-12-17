package de.tum.cit.aet.hephaestus.core.tenancy;

import java.util.Set;

/** Records the violation and refuses the statement. */
@FunctionalInterface
public interface TenancyViolationReporter {
    void report(String sql, Set<String> unguardedTables);
}
