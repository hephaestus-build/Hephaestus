package de.tum.cit.aet.hephaestus.reviews.checks.contract;

import de.tum.cit.aet.hephaestus.platform.persistence.events.ContentFree;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What became of one Finding. It names the Finding and no words of it: read them with {@link FindingWords}.
 *
 * @param versionId the newest version of the Finding
 * @param positive whether it says what is good. Such a Finding is never {@code REPAIRED}
 * @param severity CRITICAL, MAJOR or MINOR. Null for a positive one, and when nobody says it any more
 * @param about whom the answers are about that the Finding explains. When their question holds nobody responsible, the
 *     author of the item, or who asked for the review when the tool names no author. Empty when nobody says it any more
 */
public record FindingNews(
        UUID findingId,
        UUID versionId,
        News news,
        boolean positive,
        @ContentFree @Nullable String severity,
        List<About> about) {
    public FindingNews {
        about = List.copyOf(about);
    }

    /**
     * @param accountId the account, which can be unclaimed
     * @param authorOfItem whether the person is meant as the author of the item. The author of a comment in the item is not
     */
    public record About(long accountId, boolean authorOfItem) {}

    public enum News {
        /** Nobody said it before. */
        FIRST,
        /** It is said again in the same words. */
        AGAIN,
        /** It is said again in other words. */
        CHANGED,
        /** A person withdrew it. The words that it is about changed since, and now it is said again. */
        RETURNED,
        /** The work changed, and now it is right. */
        REPAIRED,
        /** It was never right: a person withdrew it, or the same version of the work got another answer. */
        WITHDRAWN,
        /** The place that it is about changed or is gone, and the run did not judge it again. */
        LAPSED
    }
}
