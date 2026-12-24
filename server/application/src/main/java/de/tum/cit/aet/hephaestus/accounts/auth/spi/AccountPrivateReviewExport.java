package de.tum.cit.aet.hephaestus.accounts.auth.spi;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Reads what the private reviews that the owner asked for observed, also in a workspace that the owner left. */
public interface AccountPrivateReviewExport {
    List<Observation> observations(long accountId);

    /**
     * One observation, oldest first. It is about the captured work, and names no person.
     *
     * @param versionId the captured version that the review read, as the export's captured work names it
     * @param problems what each problem of the observation says
     */
    record Observation(
            String workspace,
            UUID reviewId,
            @Nullable String versionId,
            String practice,
            String outcome,
            @Nullable String summary,
            @Nullable String explanation,
            List<String> problems,
            Instant recordedAt) {
        public Observation {
            problems = List.copyOf(problems);
        }
    }
}
