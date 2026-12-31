package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

record RuntimeBinding(long workspace, UUID run, String principal, long generation, String audience) {
    static RuntimeBinding of(Review review, UUID run) {
        return new RuntimeBinding(
                review.getWorkspaceId(),
                run,
                principalOf(review.getRequestedById()),
                1,
                review.getAudience().name());
    }

    private static String principalOf(@Nullable Long id) {
        return id == null ? "system" : "account:" + id;
    }

    PinnedSources.Access access(String kind, UUID id) {
        return new PinnedSources.Access(
                workspace,
                principal.equals("system") ? 0 : Long.parseLong(principal.substring(8)),
                kind,
                id.toString(),
                generation,
                audience);
    }

    String owner() {
        return "run:" + run;
    }
}
