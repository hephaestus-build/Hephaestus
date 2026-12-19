package de.tum.cit.aet.hephaestus.reviews.practices.acrossworkspace;

import de.tum.cit.aet.hephaestus.core.SmallCounts;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.page.PracticePageFeedbackService;
import de.tum.cit.aet.hephaestus.practices.PracticeGroupService;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeGroup;
import de.tum.cit.aet.hephaestus.reviews.practices.acrossworkspace.dto.PracticesAcrossWorkspaceDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.acrossworkspace.dto.PracticesAcrossWorkspaceTilesDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.acrossworkspace.dto.WorkspaceGroupSplitDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.acrossworkspace.dto.WorkspacePracticeSplitDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.acrossworkspace.dto.WorkspaceTileDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.result.PracticeGroupStandingService;
import de.tum.cit.aet.hephaestus.reviews.practices.result.PracticeStandingService;
import de.tum.cit.aet.hephaestus.reviews.practices.result.PracticeStandingService.StandingSnapshot;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.result.StandingScale;
import de.tum.cit.aet.hephaestus.reviews.practices.result.dto.PracticeGroupStandingDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.result.trend.PracticeTrendService;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.PracticeStanding;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.StandingBasis;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Composes Practices across the workspace (ADR 0051) from one standing read of the workspace, classified by the same
 * reader and group summary the Practice profile uses, then counted by {@link WorkspaceSplits}. Each developer counts
 * once, at the standing their profile shows, however much work they had reviewed. The splits and the open feedback
 * read the current standing; only the tiles read a window.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PracticesAcrossWorkspaceService {
    private final PracticeStandingService standings;
    private final PracticeGroupStandingService groupStandings;
    private final PracticeGroupService practiceGroups;
    private final ResultRepository results;
    private final PersonProcessingSuppression suppression;
    private final CurrentDeveloperLookup currentDeveloper;
    private final PracticePageFeedbackService feedback;
    private final EvidenceAuthorization evidenceAuthorization;
    private final PracticeTrendService trends;
    private final Clock clock;

    /** The splits by the current standing and the open feedback, whatever window the tiles read. */
    @Transactional(readOnly = true)
    public PracticesAcrossWorkspaceDTO read(WorkspaceContext context) {
        return evidenceAuthorization.asOneRead(context.id(), () -> readOverview(context));
    }

    private PracticesAcrossWorkspaceDTO readOverview(WorkspaceContext context) {
        Long workspaceId = context.id();
        Members members = members(workspaceId, trends.horizon());
        PracticeStandingService.WorkspaceStandings read =
                standings.getCurrentWorkspaceStandings(workspaceId, members.read());
        // A group with no practice review is admitted for has nothing to split. No verdict in it can vote, so
        // leaving it out changes no one's standing.
        List<PracticeGroup> groups = practiceGroups.listGroups(context, true).stream()
                .filter(group -> !read.eligiblePracticesByGroup()
                        .getOrDefault(group.getSlug(), List.of())
                        .isEmpty())
                .toList();
        Cohort current = cohort(groups, members, read.byDeveloper());
        StandingSnapshot yours = current.snapshotOf(members.reader());

        List<WorkspaceGroupSplitDTO> rows = new ArrayList<>();
        for (PracticeGroup group : groups) {
            List<WorkspacePracticeSplitDTO> practiceSplits = new ArrayList<>();
            for (Practice practice : read.eligiblePracticesByGroup().getOrDefault(group.getSlug(), List.of())) {
                practiceSplits.add(new WorkspacePracticeSplitDTO(
                        practice.getSlug(),
                        Objects.requireNonNull(practice.getCurrentVersion().getName()),
                        current.readerCounted() ? standingIn(yours, practice.getSlug()) : null,
                        current.readerCounted() ? basisIn(yours, practice.getSlug()) : null,
                        WorkspaceSplits.shown(WorkspaceSplits.split(current.withAStanding().stream()
                                .map(developer -> standingIn(current.snapshotOf(developer), practice.getSlug()))
                                .toList()))));
            }
            PracticeGroupStandingDTO yourGroup = current.groupStandingOf(members.reader(), group.getSlug());
            rows.add(new WorkspaceGroupSplitDTO(
                    group.getSlug(),
                    group.getName(),
                    group.getIcon(),
                    group.getColor(),
                    current.readerCounted() && yourGroup != null ? yourGroup.standing() : null,
                    current.readerCounted() && yourGroup != null ? yourGroup.basis() : null,
                    WorkspaceSplits.shown(WorkspaceSplits.split(current.withAStanding().stream()
                            .map(developer -> groupStanding(current.groupStandingOf(developer, group.getSlug())))
                            .toList())),
                    practiceSplits));
        }

        // The reader's own open feedback, open now whatever window the tiles read. No range beside it: whether a card
        // is open follows the live delivery gate, which a staff change to one person's membership or scope moves.
        @Nullable Long reader = members.reader();
        int yourOpenFeedback = reader == null
                ? 0
                : feedback.countOpen(workspaceId, Set.of(reader)).getOrDefault(reader, 0);
        return new PracticesAcrossWorkspaceDTO(
                new WorkspaceTileDTO(yourOpenFeedback, null), current.includesEarlierReviews(), rows);
    }

    /** The reader's figures over the window beside the middle half of the developers with a standing in it. */
    @Transactional(readOnly = true)
    public PracticesAcrossWorkspaceTilesDTO readTiles(WorkspaceContext context, PracticesAcrossWorkspaceWindow window) {
        return evidenceAuthorization.asOneRead(context.id(), () -> readWindow(context, window));
    }

    private PracticesAcrossWorkspaceTilesDTO readWindow(
            WorkspaceContext context, PracticesAcrossWorkspaceWindow window) {
        Long workspaceId = context.id();
        Instant since = window.since(clock.instant());
        Members members = members(workspaceId, since);
        Cohort inWindow = cohort(
                practiceGroups.listGroups(context, true),
                members,
                standings
                        .getWorkspaceStandings(workspaceId, members.read(), since)
                        .byDeveloper());
        StandingSnapshot yours = inWindow.snapshotOf(members.reader());
        List<StandingSnapshot> others = inWindow.withAStanding().stream()
                .filter(developer -> !developer.equals(members.reader()))
                .map(inWindow::snapshotOf)
                .toList();
        return new PracticesAcrossWorkspaceTilesDTO(
                window,
                SmallCounts.count(inWindow.withAStanding().size()),
                yours.practices().size(),
                inWindow.includesEarlierReviews(),
                tile(yours, others, PracticesAcrossWorkspaceService::reviewedWork),
                tile(yours, others, snapshot -> practicesAt(snapshot, PracticeStanding.STRENGTH)),
                tile(yours, others, snapshot -> practicesAt(snapshot, PracticeStanding.DEVELOPING)));
    }

    /**
     * The developers the page counts, and the reader, who need not be one of them.
     *
     * @param counted every developer the page counts, each once
     */
    private record Members(Set<Long> counted, @Nullable Long reader) {
        Set<Long> read() {
            Set<Long> read = new LinkedHashSet<>(counted);
            if (reader != null) {
                read.add(reader);
            }
            return read;
        }
    }

    /**
     * Everyone whose work was reviewed in the period. Hiding a member, the review scope, membership and suspension are
     * staff choices: one that changed who is counted would let staff compare two reads and learn where a named person
     * stands. Only an erasure or a processing suppression, which the person asks for, removes someone. Bots are never
     * reviewed, so they are never counted.
     */
    private Members members(Long workspaceId, Instant since) {
        List<Long> reviewed = results.developersSince(workspaceId, since);
        Set<Long> suppressed = reviewed.isEmpty() ? Set.of() : suppression.suppressedAccountIds(reviewed);
        Set<Long> counted = reviewed.stream()
                .filter(developer -> !suppressed.contains(developer))
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return new Members(counted, currentDeveloper.currentDeveloperId().orElse(null));
    }

    /**
     * The developers read on one basis, the current standing or a window: each one's snapshot and group standings,
     * and the counted developers with a standing, a verdict in a group the page shows.
     */
    private record Cohort(
            Map<Long, StandingSnapshot> snapshots,
            Map<Long, Map<String, PracticeGroupStandingDTO>> groupStandings,
            List<Long> withAStanding,
            boolean readerCounted) {

        StandingSnapshot snapshotOf(@Nullable Long developer) {
            return developer == null
                    ? StandingSnapshot.EMPTY
                    : snapshots.getOrDefault(developer, StandingSnapshot.EMPTY);
        }

        /** The developer's standing in the group; null for a caller nothing was read for. */
        @Nullable
        PracticeGroupStandingDTO groupStandingOf(@Nullable Long developer, String groupSlug) {
            return developer == null
                    ? null
                    : groupStandings.getOrDefault(developer, Map.of()).get(groupSlug);
        }

        /**
         * Whether the page says that some standings rest on earlier reviews. It is a fact about the developers who
         * have that basis, so it needs as many of them as a count does: one known developer would be identified.
         */
        boolean includesEarlierReviews() {
            return SmallCounts.enough(withAStanding.stream()
                    .filter(developer -> snapshotOf(developer).practices().values().stream()
                            .map(practice -> practice.dto().basis())
                            .filter(Objects::nonNull)
                            .anyMatch(StandingBasis::isEarlierReviews))
                    .count());
        }
    }

    private Cohort cohort(List<PracticeGroup> groups, Members members, Map<Long, StandingSnapshot> snapshots) {
        Map<Long, Map<String, PracticeGroupStandingDTO>> byDeveloper = new HashMap<>();
        snapshots.forEach((developer, snapshot) -> byDeveloper.put(
                developer,
                groupStandings.summarize(groups, snapshot).stream()
                        .collect(Collectors.toMap(PracticeGroupStandingDTO::groupSlug, group -> group))));
        // With a standing: a verdict in any practice review is admitted for. Which groups the page shows, and which
        // group a practice sits in, are display choices of staff, so they change the rows and never who is counted.
        List<Long> withAStanding = members.counted().stream()
                .filter(developer ->
                        snapshots.getOrDefault(developer, StandingSnapshot.EMPTY).practices().values().stream()
                                .anyMatch(practice ->
                                        StandingScale.isVerdict(practice.dto().standing())))
                .toList();
        return new Cohort(
                snapshots,
                byDeveloper,
                withAStanding,
                members.reader() != null && withAStanding.contains(members.reader()));
    }

    private static PracticeStanding groupStanding(@Nullable PracticeGroupStandingDTO group) {
        return group == null ? PracticeStanding.NOT_OBSERVED : group.standing();
    }

    /** A developer's standing in a practice; one their snapshot does not list is one nothing reached. */
    private static PracticeStanding standingIn(StandingSnapshot snapshot, String practiceSlug) {
        var practice = snapshot.practices().get(practiceSlug);
        return practice == null ? PracticeStanding.NOT_OBSERVED : practice.dto().standing();
    }

    private static @Nullable StandingBasis basisIn(StandingSnapshot snapshot, String practiceSlug) {
        var practice = snapshot.practices().get(practiceSlug);
        return practice == null ? null : practice.dto().basis();
    }

    private static WorkspaceTileDTO tile(
            StandingSnapshot yours, List<StandingSnapshot> others, ToIntFunction<StandingSnapshot> figure) {
        return new WorkspaceTileDTO(
                figure.applyAsInt(yours),
                WorkspaceSplits.middleHalf(
                        others.stream().map(figure::applyAsInt).toList()));
    }

    /** Distinct pieces of work any practice's standing was read from, verdict or not: the work that was reviewed. */
    private static int reviewedWork(StandingSnapshot snapshot) {
        return (int) snapshot.practices().values().stream()
                .flatMap(practice -> practice.evidence().stream())
                .map(view -> view.result().itemId())
                .distinct()
                .count();
    }

    private static int practicesAt(StandingSnapshot snapshot, PracticeStanding standing) {
        return (int) snapshot.practices().values().stream()
                .filter(practice -> practice.dto().standing() == standing)
                .count();
    }
}
