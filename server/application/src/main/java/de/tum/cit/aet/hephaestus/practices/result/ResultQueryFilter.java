package de.tum.cit.aet.hephaestus.practices.result;

import de.tum.cit.aet.hephaestus.practices.review.TeamContent;
import de.tum.cit.aet.hephaestus.practices.spi.Currentness;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.Severity;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record ResultQueryFilter(
        @Nullable UUID reviewId,
        @Nullable Long itemId,
        @Nullable String itemKind,
        @Nullable String practiceSlug,
        @Nullable String groupSlug,
        @Nullable Long developerId,
        @Nullable List<ResultOutcome> outcomes,
        @Nullable List<Severity> severities,
        @Nullable Currentness currentness,
        @Nullable Boolean markedIncorrect,
        @Nullable Boolean accepted,
        @Nullable Instant from,
        @Nullable Instant to,
        TeamContent teamContent,
        @Nullable FlagFilter flag) {
    public record FlagFilter(long readerAccountId, boolean flagged) {}

    public static final ResultQueryFilter ALL =
            new ResultQueryFilter(null, null, null, null, null, null, null, null, null, null, null, null, null);

    /** A filter that reads no team's results, as a member's own route does. */
    public ResultQueryFilter(
            @Nullable UUID reviewId,
            @Nullable Long itemId,
            @Nullable String itemKind,
            @Nullable String practiceSlug,
            @Nullable String groupSlug,
            @Nullable Long developerId,
            @Nullable List<ResultOutcome> outcomes,
            @Nullable List<Severity> severities,
            @Nullable Currentness currentness,
            @Nullable Boolean markedIncorrect,
            @Nullable Boolean accepted,
            @Nullable Instant from,
            @Nullable Instant to) {
        this(
                reviewId,
                itemId,
                itemKind,
                practiceSlug,
                groupSlug,
                developerId,
                outcomes,
                severities,
                currentness,
                markedIncorrect,
                accepted,
                from,
                to,
                TeamContent.NONE,
                null);
    }

    /**
     * This filter, also reading the results of the team reviews of the teams in {@code content} (ADR 0167 decision 3).
     * It excludes reviews whose submitted version ended.
     */
    public ResultQueryFilter readableBy(TeamContent content) {
        return new ResultQueryFilter(
                reviewId,
                itemId,
                itemKind,
                practiceSlug,
                groupSlug,
                developerId,
                outcomes,
                severities,
                currentness,
                markedIncorrect,
                accepted,
                from,
                to,
                content,
                flag);
    }

    public ResultQueryFilter withFlag(@Nullable Boolean flagged, long readerAccountId) {
        if (flagged == null) return this;
        return new ResultQueryFilter(
                reviewId,
                itemId,
                itemKind,
                practiceSlug,
                groupSlug,
                developerId,
                outcomes,
                severities,
                currentness,
                markedIncorrect,
                accepted,
                from,
                to,
                teamContent,
                new FlagFilter(readerAccountId, flagged));
    }
}
