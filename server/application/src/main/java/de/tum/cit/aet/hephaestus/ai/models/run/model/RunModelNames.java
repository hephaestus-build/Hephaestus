package de.tum.cit.aet.hephaestus.ai.models.run.model;

import org.jspecify.annotations.Nullable;

/** Current names of shared models and recorded names of models no longer available. */
public interface RunModelNames {
    String recordedModelName(long workspaceId, String reference, @Nullable String recordedName);
}
