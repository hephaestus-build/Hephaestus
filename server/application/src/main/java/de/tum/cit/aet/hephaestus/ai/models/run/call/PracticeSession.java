package de.tum.cit.aet.hephaestus.ai.models.run.call;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** @param stepId the workflow step whose session makes the call; null for a practice outside a workflow */
public record PracticeSession(
        @Nullable UUID stepId, @Nullable Long practiceId) {}
