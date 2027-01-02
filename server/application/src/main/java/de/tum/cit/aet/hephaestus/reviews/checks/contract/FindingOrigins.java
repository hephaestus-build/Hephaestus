package de.tum.cit.aet.hephaestus.reviews.checks.contract;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Where the versions of Findings come from. */
public interface FindingOrigins {
    /** These versions of Findings. One that does not exist is missing. The caller has bound the workspace. */
    Map<UUID, Origin> of(long workspaceId, long accountId, Collection<UUID> versionIds);

    /**
     * @param reviewId the review that said it. For the words of a decision, the review that said it last before. Null
     *     when that review is gone
     * @param itemVersion the version of the item that it is about
     * @param checks the answers about this account that it explains
     * @param practices the ids of the Learning entries that it rests on
     */
    record Origin(@Nullable UUID reviewId, String itemVersion, Set<UUID> checks, Set<Long> practices) {
        public Origin {
            checks = Set.copyOf(checks);
            practices = Set.copyOf(practices);
        }
    }
}
