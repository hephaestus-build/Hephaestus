package de.tum.cit.aet.hephaestus.ai.models;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import org.jspecify.annotations.Nullable;

/**
 * Binds a workspace to exactly one catalog model, for {@link LlmModelResolver}. Exactly one of the two model getters
 * is non-null for a usable binding.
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
