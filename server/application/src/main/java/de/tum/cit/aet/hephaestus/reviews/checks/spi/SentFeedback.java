package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** What people were told about the Findings, and what they answered. The caller has bound the workspace. */
public interface SentFeedback {
    /**
     * A comment on the work whose delivery the tool confirmed. A comment that was removed later stays one.
     *
     * @param account the person whom it told, if their account is known
     */
    record Comment(UUID findingVersion, @Nullable Long account, Instant at) {}

    /** The last answer of a person. Without both values the person wrote only a note. */
    record Answer(
            UUID findingVersion,
            @Nullable FeedbackResolution resolution,
            @Nullable FeedbackUsefulness usefulness) {}

    List<Comment> comments(long workspace, Collection<UUID> findingVersions);

    /** The comments from {@code from} until before {@code to}. */
    List<Comment> comments(long workspace, Instant from, Instant to);

    /** The last answer to each version, if the person did not clear it. */
    List<Answer> lastAnswers(long workspace, Collection<UUID> findingVersions);

    /** The items with feedback or an answer after {@code cutoff}, or with feedback that is on its way. */
    Set<Long> activeItems(long workspace, Instant cutoff);
}
