package de.tum.cit.aet.hephaestus.practices.feedback.dto;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record OwnFeedbackFlagDTO(
        @Nullable String note,
        @NonNull Instant flaggedAt,
        @NonNull List<String> readers) {}
