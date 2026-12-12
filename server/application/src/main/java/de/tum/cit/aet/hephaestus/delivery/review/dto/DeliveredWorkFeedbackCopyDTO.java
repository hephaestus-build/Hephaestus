package de.tum.cit.aet.hephaestus.delivery.review.dto;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeLabels;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record DeliveredWorkFeedbackCopyDTO(
        @NonNull UUID id,
        @NonNull FeedbackCopyKind kind,
        @Nullable String externalRef,
        @Nullable String externalUrl,
        @Nullable String path,
        @Nullable Integer startLine,
        @Nullable Integer endLine,
        @Nullable CitationSide side,
        @NonNull Instant postedAt,
        LabelDTO kindLabel) {

    public DeliveredWorkFeedbackCopyDTO(
            UUID id,
            FeedbackCopyKind kind,
            @Nullable String externalRef,
            @Nullable String externalUrl,
            @Nullable String path,
            @Nullable Integer startLine,
            @Nullable Integer endLine,
            @Nullable CitationSide side,
            Instant postedAt) {
        this(
                id,
                kind,
                externalRef,
                externalUrl,
                path,
                startLine,
                endLine,
                side,
                postedAt,
                PracticeLabels.feedbackCopyKind(kind));
    }
}
