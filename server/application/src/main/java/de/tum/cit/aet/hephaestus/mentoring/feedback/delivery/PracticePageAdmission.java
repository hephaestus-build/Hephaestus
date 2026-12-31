package de.tum.cit.aet.hephaestus.mentoring.feedback.delivery;

import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackGate;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentoring.spi.PracticePageDecision;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PracticePageAdmission {
    private final ReviewSnapshotQuery reviews;
    private final Practices practices;
    private final PracticePageSupportReader pageSupport;
    private final PracticePageFeedbackRouter pageRouter;
    private final FeedbackGate gate;

    public record Decision(
            PracticePageDecision decision, @Nullable FeedbackStopReason stopReason) {}

    public Decision decide(
            Result about, List<Result> support, PracticePageSupportReader.Selection selection, Instant now) {
        if (role(about) == null)
            return new Decision(PracticePageDecision.UNATTRIBUTABLE_SUBJECT, FeedbackStopReason.RECIPIENT_UNAVAILABLE);
        if (gate.mode(about) == FeedbackMode.OFF)
            return new Decision(PracticePageDecision.FEEDBACK_OFF, FeedbackStopReason.FEEDBACK_OFF);
        if (pageSupport.isBackfillOnly(about.getWorkspaceId(), support))
            return new Decision(PracticePageDecision.BACKFILL_HELD, FeedbackStopReason.BACKFILL_QUIET);
        var review = reviews.find(about.getWorkspaceId(), about.getReviewId()).orElseThrow();
        var check = gate.evaluateComposition(
                review,
                Objects.requireNonNull(about.getAboutAccountId()),
                support.isEmpty() ? List.of(about) : support,
                FeedbackDestination.PRACTICE_PAGE);
        if (!check.allowed())
            return new Decision(PracticePageDecision.GATE_REFUSED, Objects.requireNonNull(check.reason()));
        // Support starts where the previous card left off (when it was prepared, or closed), so a result recorded no
        // later than that has no new support: that is nothing new, not missing evidence.
        if (support.isEmpty())
            return selection
                            .previous()
                            .filter(card -> !about.getRecordedAt().isAfter(card.nextEvidenceSince(Instant.EPOCH)))
                            .isPresent()
                    ? new Decision(PracticePageDecision.RECENTLY_SURFACED, FeedbackStopReason.NOTHING_NEW)
                    : new Decision(PracticePageDecision.NO_EVIDENCE, FeedbackStopReason.NO_EVIDENCE);
        if (!pageRouter.supportsPattern(about, support))
            return new Decision(PracticePageDecision.UNCORROBORATED, FeedbackStopReason.UNCORROBORATED);
        if (selection
                .previous()
                .filter(card -> card.preparedAt().isAfter(now.minus(Duration.ofDays(14))))
                .isPresent())
            return new Decision(PracticePageDecision.RECENTLY_SURFACED, FeedbackStopReason.NOTHING_NEW);
        return new Decision(PracticePageDecision.ADMIT, null);
    }

    @Nullable
    String role(Result result) {
        Long versionId = result.getPracticeVersionId();
        return versionId == null
                ? null
                : Optional.ofNullable(practices
                                .versions(result.getWorkspaceId(), Set.of(versionId))
                                .get(versionId))
                        .map(VersionFacts::about)
                        .orElse(null);
    }
}
