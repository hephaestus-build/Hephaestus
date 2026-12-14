package de.tum.cit.aet.hephaestus.mentor.runtime;

import org.jspecify.annotations.Nullable;

/** The workspace and Slack binding half of {@link ScopeColumns}. Each is null for a scope that has no such place. */
interface ScopePlaceColumns {
    @Nullable
    Long getScopeWorkspaceId();

    @Nullable
    Long getScopeWorkspaceGeneration();

    @Nullable
    Long getScopeBindingId();

    @Nullable
    Long getScopeBindingGeneration();
}
