package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record FeedbackBasisInput(UUID checkId, @Nullable UUID problemId, int ordinal) {}
