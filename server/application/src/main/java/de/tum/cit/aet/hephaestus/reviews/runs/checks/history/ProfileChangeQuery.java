package de.tum.cit.aet.hephaestus.reviews.runs.checks.history;

import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.history.dto.ProfileChangeDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.PracticeGroupStandingService;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.PracticeStandingService;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.trend.PracticeTrendService;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.trend.WorkResolution.Work;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What changed on one developer's Practice profile in one window, newest first.
 *
 * <p>{@link ProfileChangeDetector} finds them. A change about a practice that is no longer shown is dropped.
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
    private final CheckVisibilityPolicy visibility;
    private final ProductReferenceQuery references;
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
                .filter(v -> window.contains(v.check().recordedAt()))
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
                        windowWork.put(slug, Work.newestFirst(v.stream().map(Work::of))));
        var first = firstOpportunities(workspaceId, accountId);
        var cited = new LinkedHashSet<Long>();
        projected.forEach(v -> cited.add(v.check().itemId()));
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
        changes.removeIf(c -> c.practiceSlug() != null && !after.practices().containsKey(c.practiceSlug()));
        changes.sort(Comparator.comparing(ProfileChangeDTO::at).reversed());
        return changes;
    }

    /** When each practice in use first recorded a check about the developer, by practice slug. */
    private Map<String, Instant> firstOpportunities(long workspaceId, long accountId) {
        var rows = ledger.firstOpportunities(workspaceId, accountId);
        var inUse = practices.inUseById(
                workspaceId,
                rows.stream()
                        .map(ProfileOverviewRepository.FirstOpportunity::getPracticeId)
                        .collect(Collectors.toUnmodifiableSet()));
        var first = new LinkedHashMap<String, Instant>();
        for (var row : rows) {
            var practice = inUse.get(row.getPracticeId());
            if (practice != null) first.put(practice.slug(), row.getRecordedAt());
        }
        return first;
    }
}
