package de.tum.cit.aet.hephaestus.aimodels.agent.catalog;

import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import org.jspecify.annotations.Nullable;

/**
 * Binds a workspace to exactly one catalog model — the shape {@link LlmModelResolver} needs without
 * depending on {@code agent.config}. Exactly one of the two model getters is non-null for a usable
 * binding.
 */
public interface ModelBindingSource {
    DataHandlingTier getDataHandlingTier();

    @Nullable
    LlmModel getInstanceModel();

    @Nullable
    WorkspaceLlmModel getWorkspaceModel();

    Workspace getWorkspace();

    boolean isEnabled();

    int getTimeoutSeconds();
}
