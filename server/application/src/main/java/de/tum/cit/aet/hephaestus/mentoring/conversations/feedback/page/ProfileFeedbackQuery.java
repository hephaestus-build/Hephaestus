package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.DeliveredFeedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackClosedBy;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProfileChangeResolvedBy;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckView;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckViewQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.OverviewWindow;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.ProfileFeedbackFacts;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
    private final DeliveredFeedback delivered;
    private final PracticePageFeedbackBasis feedbackEvidence;
    private final CheckViewQuery views;
    private final FeedbackResponseRepository responses;
    private final PracticePageFeedbackService page;

    @Override
    public Facts find(long ws, long account, Instant now, OverviewWindow window) {
        var recent = delivered.read(ws, account).stream()
                .filter(card -> !card.at().isBefore(now.minus(OverviewWindow.LOOKBACK)))
                .toList();
        var ids = recent.stream().map(DeliveredFeedback.Card::id).toList();
        var shown = recent.stream()
                .collect(Collectors.toMap(
                        DeliveredFeedback.Card::id,
                        card -> List.of(card.check()),
                        (first, ignored) -> first,
                        LinkedHashMap::new));
        var changed = feedbackEvidence.practiceChangedAt(shown);
        var viewById = new HashMap<UUID, CheckView>();
        // The changes name the evidence's work and practice; none asks whether its sources are current.
        views.viewsOnDemand(ws, shown.values().stream().flatMap(List::stream).toList())
                .forEach(view -> viewById.putIfAbsent(view.check().id(), view));
        var projected = new LinkedHashMap<UUID, List<CheckView>>();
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
                .filter(f -> window.contains(f.at()))
                .forEach(f -> at.put(f.check().reviewId(), f.at()));
        var resolutions = feedbackEvidence.workResolutions(ws, recent, changed, window.until());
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
                        .map(f -> new RecentFeedback(f.id(), f.check().reviewId()))
                        .toList(),
                at,
                projected,
                resolutions,
                feedbackEvidence.workResolutions(ws, recent, changed, window.since()),
                addressed.keySet(),
                closures);
    }

    @Override
    public Map<Long, Integer> countOpen(long workspaceId, Collection<Long> developerIds) {
        return page.countOpen(workspaceId, developerIds);
    }

    /** Neither a change to the practice's review criteria nor a disagreement resolves anything on the profile. */
    private static @Nullable ProfileChangeResolvedBy resolvedBy(FeedbackClosedBy by) {
        return switch (by) {
            case WORK -> ProfileChangeResolvedBy.WORK;
            case DEVELOPER -> ProfileChangeResolvedBy.DEVELOPER;
            case PRACTICE_CHANGED, DISAGREED -> null;
        };
    }
}
