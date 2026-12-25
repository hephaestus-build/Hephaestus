package de.tum.cit.aet.hephaestus.accounts.auth.spi;

import org.jspecify.annotations.Nullable;

/** Reads the owner's goal while the export holds its source fence. */
public interface AccountPersonalGoalExport {
    @Nullable
    Goal goal(long accountId);

    /** The goal's words, and the address of the workspace whose private answers may use it, unless it has none. */
    record Goal(String words, @Nullable String workspaceSlug) {}
}
