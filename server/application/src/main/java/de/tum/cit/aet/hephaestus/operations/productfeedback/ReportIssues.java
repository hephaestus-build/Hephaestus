package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.IssueActions;
import de.tum.cit.aet.hephaestus.delivery.action.IssueActions.IssueAction;
import de.tum.cit.aet.hephaestus.delivery.action.IssueRemovals;
import de.tum.cit.aet.hephaestus.delivery.action.Wanted;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * The GitHub issues of a report: the first one, and one for each publication. Each issue has one action, whose key holds
 * the marker that the issue body carries. A report's first issue carries the report's id, and a publication's issue the
 * marker that derives from the private issue it starts from ({@link IssueRenderer#promotionMarker}). An issue that the
 * reporter makes private keeps its marker and its action.
 */
@Component
@RequiredArgsConstructor
public class ReportIssues {
    /** How long a removal tries before an instance admin takes over. */
    static final Duration REMOVED_WITHIN = Duration.ofDays(30);

    private static final String KEY_PREFIX = "issue:";
    private static final String LANE_PREFIX = "file_issue:";

    /**
     * Separates the issue number in the key of a private issue from before 1.0, whose own marker is not known. The key
     * then holds the report's id.
     */
    private static final char NUMBER = '#';

    private final IssueActions actions;
    private final IssueRemovals removals;
    private final DestinationSettings destinations;
    private final ObjectMapper mapper;

    static String key(UUID marker) {
        return KEY_PREFIX + marker;
    }

    static UUID marker(String key) {
        int number = key.indexOf(NUMBER);
        return UUID.fromString(key.substring(KEY_PREFIX.length(), number < 0 ? key.length() : number));
    }

    /** The lane of every GitHub write about one report that still exists. */
    static String lane(UUID report) {
        return LANE_PREFIX + report;
    }

    /** Each removal has its own lane, so an issue that GitHub does not let go holds back no other one. */
    static String removalLane(UUID report, String key) {
        return lane(report) + ":" + key.substring(KEY_PREFIX.length());
    }

    @Nullable
    IssuePlace place(@Nullable String stored) {
        return stored == null ? null : mapper.readValue(stored, IssuePlace.class);
    }

    String stored(IssuePlace place) {
        return mapper.writeValueAsString(place);
    }

    /** The report of an action. Empty when the action is gone. */
    Optional<UUID> reportOf(UUID actionId) {
        return actions.reportOf(actionId);
    }

    /** Keeps where the issue is ({@link IssueActions#keepPlace(ActionAttempt, String)}). */
    boolean keep(ActionAttempt attempt, @Nullable IssuePlace place) {
        return actions.keepPlace(attempt, place == null ? null : stored(place));
    }

    void keep(ActionCheck check, IssuePlace place) {
        actions.keepPlace(check, stored(place));
    }

    /** Gives a live action another wish for its issue ({@link IssueActions#replace}). */
    boolean replace(IssueAction action, FileIssueAdapter.Wish wish) {
        return actions.replace(action, FileIssueAdapter.payload(mapper, wish));
    }

    /** Keeps where a removal found its issue, and adds the removals that this issue leads to. */
    @Transactional
    public boolean keepFound(ActionAttempt attempt, UUID report, IssuePlace place) {
        if (!keep(attempt, place)) return false;
        addSuccessors(report, place);
        return true;
    }

    /** A public write can have reached GitHub before its number, or the result of a move, is known. */
    record Latest(@Nullable IssuePlace place, boolean publication, boolean live, boolean confirmed) {
        boolean unconfirmed(ProductFeedbackFiling filing) {
            if (place == null) return publication || filing.publicRoute();
            return place.publicIssue() && (place.number() == null || !confirmed);
        }
    }

    Map<UUID, Latest> latest(Collection<UUID> reports) {
        var last = new HashMap<UUID, Latest>();
        for (IssueAction action : actions.of(reports)) {
            if (action.wanted() != Wanted.PRESENT) continue;
            var place = place(action.place());
            boolean possible = action.reason() == ActionStopReason.RESTORE_UNPROVEN
                    || (action.mayExist() && action.reason() != ActionStopReason.ABSENT);
            if (!possible && (place == null || place.number() == null)) continue;
            if (place != null && !place.publicIssue() && place.number() == null) continue;
            boolean confirmed = !possible
                    || action.state() == ActionState.DONE
                    || (place != null && Boolean.TRUE.equals(place.confirmed()));
            last.put(
                    action.report(),
                    new Latest(
                            place, !marker(action.key()).equals(action.report()), action.endedAt() == null, confirmed));
        }
        return last;
    }

    /** The issue that the report has now: the last one that GitHub confirmed. */
    Optional<IssuePlace> current(UUID report) {
        return Optional.ofNullable(current(List.of(report)).get(report));
    }

    Map<UUID, IssuePlace> current(Collection<UUID> reports) {
        var last = new HashMap<UUID, IssuePlace>();
        for (IssueAction action : actions.of(reports)) {
            var place = confirmed(action);
            if (place != null) last.put(action.report(), place);
        }
        return last;
    }

    private @Nullable IssuePlace confirmed(IssueAction action) {
        var place = action.wanted() == Wanted.PRESENT ? place(action.place()) : null;
        return place == null || place.number() == null ? null : place;
    }

    /** The action of the report's current issue. */
    Optional<IssueAction> currentAction(UUID report) {
        return actions.of(List.of(report)).stream()
                .filter(action -> confirmed(action) != null)
                .reduce((earlier, later) -> later);
    }

    /** What a person's export says about one issue of a report. The text of the issue is in the filing. */
    public record ExportedIssue(
            Wanted wanted,
            ActionState state,
            @Nullable String repository,
            @Nullable Long number,
            @Nullable String url,
            Instant createdAt,
            @Nullable Instant endedAt) {}

    /** The issues of these reports, for the export of the reporter's data. */
    public Map<UUID, List<ExportedIssue>> exported(Collection<UUID> reportIds) {
        return actions.of(reportIds).stream()
                .collect(Collectors.groupingBy(
                        IssueAction::report, Collectors.mapping(this::exported, Collectors.toList())));
    }

    private ExportedIssue exported(IssueAction action) {
        var place = place(action.place());
        return new ExportedIssue(
                action.wanted(),
                action.state(),
                place == null ? null : place.repository(),
                place == null ? null : place.number(),
                place == null ? null : place.url(),
                action.createdAt(),
                action.endedAt());
    }

    /** The removals that wait for an instance admin. */
    long countSteps() {
        return removals.countSteps();
    }

    /** The running removals that can still find a public issue. */
    long countPublicRemovals() {
        return removals.placesOfRunningRemovals().stream()
                .map(this::place)
                .filter(place -> place != null && place.publicIssue())
                .count();
    }

    /** The private issue that the publication with this marker starts from. */
    Optional<IssuePlace> source(UUID report, UUID marker) {
        return actions.of(List.of(report)).stream()
                .map(action -> place(action.place()))
                .filter(place -> place != null
                        && place.node() != null
                        && IssueRenderer.promotionMarker(report, place.node()).equals(marker))
                .findFirst();
    }

    /** The actions of the report but this one, oldest first. */
    List<IssueAction> others(UUID report, UUID actionId) {
        return actions.of(List.of(report)).stream()
                .filter(action -> !action.id().equals(actionId))
                .toList();
    }

    /**
     * Adds the removals of the issues that can follow this one without an action. A publication that a restored backup
     * predates starts from a private issue and leaves its public issue without an action. Such an issue carries the marker
     * that derives from the private one, or, from before 1.0, the marker that all publications of the report shared. So
     * each private issue that an erased report turns out to have leads to the next one. Most reports have no such issue,
     * so a search that finds nothing ends without a step.
     */
    void addSuccessors(UUID report, IssuePlace place) {
        String publicRepository = destinations.current().getPublicRepository();
        if (place.publicIssue() || place.node() == null || publicRepository == null) return;
        var published = IssuePlace.named(publicRepository, true, place.since());
        search(report, IssueRenderer.promotionMarker(report, place.node()), published);
        search(report, IssueRenderer.earlierPromotionMarker(report), published);
    }

    /** Adds the removal of an issue that may exist under this marker. A marker that has an action keeps it. */
    void search(UUID report, UUID marker, IssuePlace place) {
        String key = key(marker);
        removals.addRemoval(
                key,
                removalLane(report, key),
                FileIssueAdapter.payload(mapper, new FileIssueAdapter.Remove(report)),
                stored(place),
                REMOVED_WITHIN);
    }

    /** Deletes a search that has its answer. An attempt that still runs records nothing. */
    @Transactional
    public void forget(UUID search) {
        actions.forget(List.of(search));
    }

    /** Turns a locked action into the removal of its issue. */
    void remove(IssueAction action, IssuePlace fallback) {
        removals.remove(
                action,
                removalLane(action.report(), action.key()),
                FileIssueAdapter.payload(mapper, new FileIssueAdapter.Remove(action.report())),
                stored(fallback),
                REMOVED_WITHIN);
    }
}
