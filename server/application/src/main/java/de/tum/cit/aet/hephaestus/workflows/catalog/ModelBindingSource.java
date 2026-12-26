package de.tum.cit.aet.hephaestus.workflows.catalog;

import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import org.jspecify.annotations.Nullable;

/**
 * Binds a workspace to exactly one catalog model — the shape {@link LlmModelResolver} needs without
 * depending on {@code workflows}. Exactly one of the two model getters is non-null for a usable
 * binding.
 */
public interface ModelBindingSource {
    DataHandlingTier getDataHandlingTier();

    @Nullable
    LlmModel getInstanceModel();

    @Nullable
    WorkspaceLlmModel getWorkspaceModel();

    long getWorkspaceId();

    boolean isEnabled();

    int getTimeoutSeconds();
}
