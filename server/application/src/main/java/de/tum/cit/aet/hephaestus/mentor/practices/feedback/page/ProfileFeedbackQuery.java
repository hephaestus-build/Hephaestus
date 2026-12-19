package de.tum.cit.aet.hephaestus.mentor.practices.feedback.page;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.decision.FeedbackDecisionRepository;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackClosedBy;
import de.tum.cit.aet.hephaestus.reviews.practices.profile.OverviewWindow;
import de.tum.cit.aet.hephaestus.reviews.practices.profile.ProfileFeedbackFacts;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultView;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultViewQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ProfileChangeResolvedBy;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ProfileFeedbackQuery implements ProfileFeedbackFacts {
    private final FeedbackRepository feedbackRepository;
    private final FeedbackDecisionRepository decisions;
    private final PracticePageFeedbackBasis feedbackEvidence;
    private final ResultViewQuery views;
    private final FeedbackResponseRepository responses;
    private final PracticePageFeedbackService page;

    @Override
    public Facts find(long ws, long account, Instant now, OverviewWindow window) {
        var readable = feedbackRepository.findReadablePracticePage(ws, List.of(account)).stream()
                .filter(f -> !f.getCreatedAt().isBefore(now.minus(OverviewWindow.LOOKBACK)))
                .toList();
        var withdrawn = readable.isEmpty()
                ? Set.<UUID>of()
                : decisions
                        .findCurrentVisibilityForFeedbackIds(
                                ws, readable.stream().map(Feedback::getId).toList())
                        .stream()
                        .filter(d -> d.getAction() == FeedbackDecisionAction.WITHDRAW)
                        .map(d -> d.getFeedbackId())
                        .collect(Collectors.toSet());
        var recent =
                readable.stream().filter(f -> !withdrawn.contains(f.getId())).toList();
        var ids = recent.stream().map(Feedback::getId).toList();
        var shown = feedbackEvidence.cardEvidence(ws, recent);
        var changed = feedbackEvidence.practiceChangedAt(shown);
        var viewById = new HashMap<UUID, ResultView>();
        // The changes name the evidence's work and practice; none asks whether its sources are current.
        views.viewsOnDemand(ws, shown.values().stream().flatMap(List::stream).toList())
                .forEach(view -> viewById.putIfAbsent(view.result().id(), view));
        var projected = new LinkedHashMap<UUID, List<ResultView>>();
        shown.forEach((id, r) -> projected.put(
                id,
                r.stream()
                        .map(row -> Objects.requireNonNull(viewById.get(row.id())))
                        .toList()));
        Map<UUID, Instant> addressed = ids.isEmpty()
                ? Map.of()
                : responses.addressed(ws, ids, window.until()).stream()
                        .collect(Collectors.toMap(
                                FeedbackResponseRepository.AddressedFeedback::getFeedbackId,
                                FeedbackResponseRepository.AddressedFeedback::getCreatedAt));
        var at = new LinkedHashMap<UUID, Instant>();
        recent.stream()
                .filter(f -> window.contains(f.getCreatedAt()))
                .forEach(f -> at.put(f.getReviewId(), f.getCreatedAt()));
        var resolutions = feedbackEvidence.workResolutions(ws, recent, shown, changed, window.until());
        // One closure for each feedback, also one whose changed practice has no resolution.
        var closures = new HashMap<UUID, Closure>();
        for (var id : ids) {
            var resolution = resolutions.get(id);
            var closure = FeedbackClosure.of(
                    resolution == null ? null : resolution.resolvedAt(), addressed.get(id), changed.get(id));
            if (closure != null) closures.put(id, new Closure(closure.at(), resolvedBy(closure.by())));
        }
        return new Facts(
                recent.stream()
                        .map(f -> new RecentFeedback(f.getId(), f.getReviewId()))
                        .toList(),
                at,
                projected,
                resolutions,
                feedbackEvidence.workResolutions(ws, recent, shown, changed, window.since()),
                addressed.keySet(),
                closures);
    }

    @Override
    public Map<Long, Integer> countOpen(long workspaceId, Collection<Long> developerIds) {
        return page.countOpen(workspaceId, developerIds);
    }

    /** A change to the practice's review criteria resolves nothing on the profile. */
    private static @Nullable ProfileChangeResolvedBy resolvedBy(FeedbackClosedBy by) {
        return switch (by) {
            case WORK -> ProfileChangeResolvedBy.WORK;
            case DEVELOPER -> ProfileChangeResolvedBy.DEVELOPER;
            case PRACTICE_CHANGED -> null;
        };
    }
}
