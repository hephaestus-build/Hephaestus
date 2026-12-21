package de.tum.cit.aet.hephaestus.reviews.profile;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeGroupFacts;
import de.tum.cit.aet.hephaestus.reviews.profile.dto.ProfileChangeDTO;
import de.tum.cit.aet.hephaestus.reviews.result.PracticeGroupStandingService;
import de.tum.cit.aet.hephaestus.reviews.result.PracticeStandingService;
import de.tum.cit.aet.hephaestus.reviews.result.ResultView;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.result.trend.PracticeTrendService;
import de.tum.cit.aet.hephaestus.reviews.result.trend.WorkResolution;
import de.tum.cit.aet.hephaestus.reviews.result.trend.WorkResolution.Work;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ProfileChangeResolvedBy;
import de.tum.cit.aet.hephaestus.reviews.spi.ProfileChangeType;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What changed on one developer's Practice profile in one window, newest first. The Practice profile overview and
 * a weekly digest written before the digest was retired both read their changes here, so one rule decides what a
 * change is.
 *
 * <p>Standing, trend, first-result and group changes come from {@link ProfileChangeDetector}. The {@code FEEDBACK_*}
 * changes come from Practice page feedback. A change about a practice that is no longer shown is dropped.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
@NamedInterface(name = "profile", propagate = false)
public class ProfileChangeQuery {
    private final PracticeStandingService practiceStandingService;
    private final PracticeTrendService practiceTrendService;
    private final PracticeGroupStandingService practiceGroupStandingService;
    private final ReviewPracticeQueries practices;
    private final ResultVisibilityPolicy visibility;
    private final ProductReferenceQuery references;
    private final ProfileFeedbackFacts feedbackFacts;
    private final ProfileOverviewRepository ledger;

    public List<ProfileChangeDTO> changes(long workspaceId, long accountId, OverviewWindow window) {
        return visibility.asOneRead(
                workspaceId,
                () -> readChanges(
                        workspaceId,
                        accountId,
                        window,
                        practiceStandingService.history(workspaceId, accountId, since(window))));
    }

    /** The changes read off a history that reaches back to the window's start and the standing's look-back. */
    public List<ProfileChangeDTO> changes(
            long workspaceId, long accountId, OverviewWindow window, PracticeStandingService.History history) {
        return visibility.asOneRead(workspaceId, () -> readChanges(workspaceId, accountId, window, history));
    }

    // The changes read the window's rows and the standings as of its edges, which read back to the look-back.
    private Instant since(OverviewWindow window) {
        Instant lookBack = practiceTrendService.horizon();
        return lookBack.isBefore(window.since()) ? lookBack : window.since();
    }

    private List<ProfileChangeDTO> readChanges(
            long workspaceId, long accountId, OverviewWindow window, PracticeStandingService.History history) {
        var projected = history.from(window.since()).permittedViews().stream()
                .filter(v -> window.contains(v.result().recordedAt()))
                .toList();
        var snapshots = practiceStandingService.getStandingSnapshots(
                workspaceId, List.of(window.since(), window.until()), history);
        var before = snapshots.getFirst();
        var after = snapshots.getLast();
        var shown = practices.shownGroups(workspaceId);
        Map<String, List<Work>> windowWork = new LinkedHashMap<>();
        projected.stream()
                .collect(Collectors.groupingBy(v -> v.practice().slug()))
                .forEach((slug, v) ->
                        windowWork.put(slug, Work.newestFirst(v.stream().map(ResultView::work))));
        var first = ledger.firstOpportunities(workspaceId, accountId).stream()
                .collect(Collectors.toMap(
                        ProfileOverviewRepository.FirstOpportunity::getSlug,
                        ProfileOverviewRepository.FirstOpportunity::getRecordedAt));
        var feedback = feedbackFacts.find(workspaceId, accountId, window.until(), window);
        var cited = new LinkedHashSet<Long>();
        projected.forEach(v -> cited.add(v.result().itemId()));
        feedback.evidenceByFeedback()
                .values()
                .forEach(v -> v.forEach(e -> cited.add(e.work().itemId())));
        Stream.concat(
                        feedback.resolutionByFeedback().values().stream(),
                        feedback.resolutionBeforeByFeedback().values().stream())
                .forEach(r -> {
                    r.cleanWork().forEach(w -> cited.add(w.itemId()));
                    r.problemWork().forEach(w -> cited.add(w.itemId()));
                });
        var items = references.items(workspaceId, cited);
        var changes = new ArrayList<>(ProfileChangeDetector.detect(
                window,
                before.dtos(),
                after.dtos(),
                practiceGroupStandingService.summarize(shown, before),
                practiceGroupStandingService.summarize(shown, after),
                windowWork,
                first,
                items));
        changes.addAll(feedbackChanges(feedback, window, items));
        changes.removeIf(c -> c.practiceSlug() != null && !after.practices().containsKey(c.practiceSlug()));
        changes.sort(Comparator.comparing(ProfileChangeDTO::at).reversed());
        var seen = new HashSet<String>();
        return changes.stream()
                .filter(c -> c.feedbackId() == null || seen.add(c.practiceSlug() + ":" + c.type()))
                .toList();
    }

    /**
     * What a feedback card's changes name of one result it shows: its work and its practice as the practice reads now.
     * The view already carries the practice, its group and its current version as values, so naming them reads nothing.
     */
    public static ProfileEvidence evidence(ResultView view) {
        PracticeFacts practice = view.practice();
        PracticeGroupFacts group = practice.group();
        return new ProfileEvidence(
                view.work(),
                practice.slug(),
                practice.current().name(),
                group == null ? null : group.slug(),
                group == null ? null : group.name());
    }

    static List<ProfileChangeDTO> feedbackChanges(
            ProfileFeedbackFacts.Facts facts, OverviewWindow window, Map<Long, ItemRefDTO> targets) {
        List<ProfileChangeDTO> changes = new ArrayList<>();
        for (var feedback : facts.recent()) {
            Instant preparedByRunAt = facts.reviewedAtByRun().get(feedback.reviewId());
            List<ProfileEvidence> evidence = facts.evidenceByFeedback().get(feedback.id());
            if (preparedByRunAt != null && evidence != null) {
                changes.add(feedbackChange(
                        ProfileChangeType.FEEDBACK_NEW, preparedByRunAt, feedback.id(), null, evidence, targets));
            }
        }
        for (var feedback : facts.recent()) {
            ProfileChangeDTO reset = feedbackReset(facts, feedback, window, targets);
            if (reset != null) {
                changes.add(reset);
            }
        }
        Set<UUID> answered = new LinkedHashSet<>(facts.resolutionByFeedback().keySet());
        answered.addAll(facts.addressed());
        for (UUID feedbackId : answered) {
            ProfileChangeDTO resolved = feedbackResolved(facts, feedbackId, window, targets);
            if (resolved != null) {
                changes.add(resolved);
            }
        }
        return changes;
    }

    /**
     * Open feedback the developer's work had started to answer and has now fallen back on: its clean run
     * stood somewhere at the window's lower edge and stands at nothing at its upper edge, because work
     * reviewed inside the window raised the problem again. Feedback already closed (a {@code closures} entry)
     * cannot fall back: what the work says about it afterwards is new feedback's business, exactly as
     * {@link WorkResolution} puts it.
     */
    private static @Nullable ProfileChangeDTO feedbackReset(
            ProfileFeedbackFacts.Facts facts,
            ProfileFeedbackFacts.RecentFeedback feedback,
            OverviewWindow window,
            Map<Long, ItemRefDTO> targets) {
        UUID feedbackId = feedback.id();
        WorkResolution atTheEnd = facts.resolutionByFeedback().get(feedbackId);
        WorkResolution atTheStart = facts.resolutionBeforeByFeedback().get(feedbackId);
        List<ProfileEvidence> evidence = facts.evidenceByFeedback().get(feedbackId);
        if (atTheEnd == null
                || atTheStart == null
                || evidence == null
                || facts.closures().containsKey(feedbackId)
                || atTheStart.cleanWork().isEmpty()
                || !atTheEnd.cleanWork().isEmpty()) {
            return null;
        }
        List<Work> problems = atTheEnd.problemWork().stream()
                .filter(work -> window.contains(work.at()))
                .toList();
        if (problems.isEmpty()) {
            return null;
        }
        return feedbackChange(
                ProfileChangeType.FEEDBACK_RESET,
                problems.getFirst().at(),
                feedbackId,
                null,
                WorkResolution.CLEAN_NEEDED,
                evidence.getFirst(),
                ProfileChangeDetector.refs(problems, targets));
    }

    /** The resolution its card reports, when it falls inside the window. */
    private static @Nullable ProfileChangeDTO feedbackResolved(
            ProfileFeedbackFacts.Facts facts, UUID feedbackId, OverviewWindow window, Map<Long, ItemRefDTO> targets) {
        List<ProfileEvidence> evidence = facts.evidenceByFeedback().get(feedbackId);
        WorkResolution resolution = facts.resolutionByFeedback().getOrDefault(feedbackId, WorkResolution.NONE);
        ProfileFeedbackFacts.Closure closure = facts.closures().get(feedbackId);
        if (evidence == null || closure == null || !window.contains(closure.at())) {
            return null;
        }
        // A change to the practice's review criteria closed it: the profile reports no change.
        ProfileChangeResolvedBy resolvedBy = closure.resolvedBy();
        if (resolvedBy == null) {
            return null;
        }
        return switch (resolvedBy) {
            case WORK ->
                feedbackChange(
                        ProfileChangeType.FEEDBACK_RESOLVED,
                        closure.at(),
                        feedbackId,
                        ProfileChangeResolvedBy.WORK,
                        null,
                        evidence.getFirst(),
                        ProfileChangeDetector.refs(Work.newestFirst(resolution.cleanWork().stream()), targets));
            case DEVELOPER ->
                feedbackChange(
                        ProfileChangeType.FEEDBACK_RESOLVED,
                        closure.at(),
                        feedbackId,
                        ProfileChangeResolvedBy.DEVELOPER,
                        evidence,
                        targets);
        };
    }

    /** A change citing the feedback's own evidence, newest first. */
    private static ProfileChangeDTO feedbackChange(
            ProfileChangeType type,
            Instant at,
            UUID feedbackId,
            @Nullable ProfileChangeResolvedBy resolvedBy,
            List<ProfileEvidence> evidence,
            Map<Long, ItemRefDTO> targets) {
        return feedbackChange(
                type,
                at,
                feedbackId,
                resolvedBy,
                null,
                evidence.getFirst(),
                ProfileChangeDetector.refs(Work.newestFirst(evidence.stream().map(ProfileEvidence::work)), targets));
    }

    /** The practice is the one the feedback is about, read off its newest evidence. */
    private static ProfileChangeDTO feedbackChange(
            ProfileChangeType type,
            Instant at,
            UUID feedbackId,
            @Nullable ProfileChangeResolvedBy resolvedBy,
            @Nullable Integer cleanNeeded,
            ProfileEvidence evidence,
            List<ItemRefDTO> work) {
        return new ProfileChangeDTO(
                type,
                at,
                evidence.practiceSlug(),
                Objects.requireNonNull(evidence.practiceName()),
                evidence.groupSlug(),
                evidence.groupName(),
                null,
                null,
                null,
                feedbackId,
                resolvedBy,
                cleanNeeded,
                work);
    }
}
