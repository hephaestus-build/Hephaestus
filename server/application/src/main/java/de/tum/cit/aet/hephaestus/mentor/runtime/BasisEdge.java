package de.tum.cit.aet.hephaestus.mentor.runtime;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** One row that an attempt read, by id, revision and time, never by text. */
public record BasisEdge(
        MentorAttemptBasisEdge.Kind kind,
        String refId,
        @Nullable String refRevision,
        @Nullable Instant refAt) {}
