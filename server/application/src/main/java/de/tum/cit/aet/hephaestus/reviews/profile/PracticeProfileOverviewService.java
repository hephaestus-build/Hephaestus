package de.tum.cit.aet.hephaestus.reviews.profile;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.profile.dto.OverviewWindowDTO;
import de.tum.cit.aet.hephaestus.reviews.profile.dto.PracticeProfileOverviewDTO;
import de.tum.cit.aet.hephaestus.reviews.profile.dto.ProfileReviewRefDTO;
import de.tum.cit.aet.hephaestus.reviews.result.PageReadSnapshot;
import de.tum.cit.aet.hephaestus.reviews.result.PracticeStandingService;
import de.tum.cit.aet.hephaestus.reviews.result.ResultSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.result.ResultView;
import de.tum.cit.aet.hephaestus.reviews.result.ResultViewQuery;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackOfResults;
import de.tum.cit.aet.hephaestus.reviews.review.MemberReviewReadinessService;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewProgressService;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PracticeProfileOverviewService {
    private final CurrentDeveloperLookup currentDeveloperLookup;
    private final ResultViewQuery views;
    private final ResultVisibilityPolicy visibility;
    private final Clock clock;
    private final ProfileChangeQuery profileChanges;
    private final PracticeStandingService standings;
    private final MemberReviewReadinessService readiness;
    private final ProfileOverviewRepository overview;
    private final ResultSourceAuthorization sources;
    private final ProductReferenceQuery references;
    private final ReviewProgressService progress;
    private final FeedbackOfResults feedback;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public PracticeProfileOverviewDTO getOverview(WorkspaceContext ws) {
        return visibility.asOneRead(ws.id(), () -> readOverview(ws));
    }

    private PracticeProfileOverviewDTO readOverview(WorkspaceContext ws) {
        var now = clock.instant();
        var account = currentDeveloperLookup.currentDeveloperId();
        if (account.isEmpty()) {
            var empty = OverviewWindow.sincePreviousRun(null, now);
            return new PracticeProfileOverviewDTO(
                    new OverviewWindowDTO(empty.since(), empty.until()), null, List.of(), List.of(), null, null, null);
        }
        // One read of the look-back serves the page and its changes, which reach no further back.
        var historyStart = now.minus(OverviewWindow.LOOKBACK);
        var history = standings.history(ws.id(), account.get(), historyStart);
        var projected = history.permittedViews();
        var newest = new LinkedHashMap<UUID, ResultView>();
        projected.forEach(v -> newest.putIfAbsent(v.result().reviewId(), v));
        var newestReviews = List.copyOf(newest.values());
        var latest = views.latestForDeveloper(ws.id(), account.get()).orElse(null);
        var window = OverviewWindow.sincePreviousRun(
                newestReviews.size() < 2 ? null : newestReviews.get(1).result().recordedAt(), now);
        var changes = profileChanges.changes(ws.id(), account.get(), window, history);
        var reviewed = projected.stream()
                .filter(v -> window.contains(v.result().recordedAt()))
                .map(ResultView::item)
                .distinct()
                .toList();
        var since = latest != null && latest.result().recordedAt().isAfter(historyStart)
                ? latest.result().recordedAt()
                : historyStart;
        var attempt = withoutObservations(ws.id(), account.get(), since);
        boolean finished =
                attempt != null && attempt.status() != null && attempt.status().isTerminal();
        return new PracticeProfileOverviewDTO(
                new OverviewWindowDTO(window.since(), window.until()),
                latest == null ? null : latestRef(ws.id(), latest),
                changes,
                reviewed,
                readiness.readiness(ws.id(), account.get()),
                finished ? null : attempt,
                finished ? attempt : null);
    }

    private ProfileReviewRefDTO latestRef(long ws, ResultView latest) {
        var review = latest.review();
        var status = review.getStatus();
        return new ProfileReviewRefDTO(
                review.getId(),
                latest.result().recordedAt(),
                latest.item(),
                status,
                progress.progress(ws, Map.of(review.getId(), status)).get(review.getId()),
                status.isTerminal()
                        ? feedback.afterReviews(ws, List.of(review.getId()), true)
                                .get(review.getId())
                        : null);
    }

    // Without a result the work itself must pass the source check.
    private @Nullable ProfileReviewRefDTO withoutObservations(long ws, long account, Instant since) {
        var attempt = overview.withoutObservations(ws, account, since).orElse(null);
        if (attempt == null) return null;
        var status = ReviewStatus.valueOf(attempt.getStatus());
        if (!sources.permitsItem(ws, attempt.getItemId(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)) return null;
        var item = references.items(ws, List.of(attempt.getItemId())).get(attempt.getItemId());
        if (item == null) return null;
        var id = attempt.getReviewId();
        return new ProfileReviewRefDTO(
                id,
                attempt.getOrderedAt(),
                item,
                status,
                status.isTerminal()
                        ? null
                        : progress.progress(ws, Map.of(id, status)).get(id),
                status.isTerminal()
                        ? feedback.afterReviews(ws, List.of(id), true).get(id)
                        : null);
    }
}
