package de.tum.cit.aet.hephaestus.reviews.context;

import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceCaptures;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/** Captured copies of a job's work for tests that need no reviewed work. */
public final class CapturedCopies {
    private CapturedCopies() {}

    /** A copy of a capture that recorded no file. */
    public static Function<UUID, CopyContents> noFiles() {
        return copy -> contents(AttemptInputs.digest(List.of()), Instant.now().plus(Duration.ofHours(1)));
    }

    /** Publishes {@code files} as the current copy of the job, as its running attempt does. */
    public static UUID publish(EvidenceCaptures captures, AttemptInputs inputs, ReviewJob job, Map<String, Path> files)
            throws Exception {
        return publish(captures, inputs, job, files, null, Instant.now().plus(Duration.ofHours(1)));
    }

    public static UUID publish(
            EvidenceCaptures captures,
            AttemptInputs inputs,
            ReviewJob job,
            Map<String, Path> files,
            @Nullable CapturedInputs captured,
            Instant expiresAt)
            throws Exception {
        UUID copy = captures.beginCapture(job);
        captures.finishCapture(
                        job,
                        id -> contents(
                                inputs.record(job.getWorkspaceId(), job.getId(), id, files, captured), expiresAt))
                .close();
        return copy;
    }

    private static CopyContents contents(String digest, Instant expiresAt) {
        return new CopyContents(digest, Set.of(), expiresAt, List.of(), Map.of(), Map.of());
    }
}
