package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationAnchors.Anchor;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationAnchors.Checked;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationAnchors.Kind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamEvidenceModel;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultHolds;
import de.tum.cit.aet.hephaestus.work.integration.core.api.TeamItemAttribution;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedElements;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamItems;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ProjectTeamMembership;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Checks the same team, submitted version and observations at admission, at the model handoff and at the attempt's end. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamEvidenceAccess {
    private final ProjectTeamMembership teams;
    private final ContentAudienceGuard audience;
    private final TeamAiPermission teamAi;
    private final TeamEvidenceModel teamModel;
    private final TeamItems teamItems;
    private final SubmittedVersions versions;
    private final SubmittedElements snapshotElements;
    private final TeamItemAttribution attribution;
    private final AssessmentPort assessments;
    private final ResultHolds results;

    /** Hold the version and results before the tree, in the order that an erasure takes them. */
    void hold(ConversationTurn turn) {
        var anchors = ConversationAnchors.of(turn);
        if (anchors.isEmpty()) return;
        Anchor first = anchors.getFirst();
        var version = ConversationAnchors.work(first);
        UUID team = first.teamId();
        if (version == null || team == null) return;
        results.holdWithVersions(
                turn.getWorkspaceId(),
                team,
                List.of(version.versionId()),
                anchors.stream()
                        .filter(anchor -> anchor.kind() == Kind.OBSERVATION)
                        .map(ConversationAnchors::observation)
                        .flatMap(Optional::stream)
                        .toList(),
                List.of());
    }

    /** The build names the work it read. The turn holds its exact elements and observation revisions. */
    boolean stillAvailable(ConversationTurn turn, long itemId, @Nullable String revision) {
        var anchors = ConversationAnchors.of(turn);
        var version = SubmittedVersions.Ref.of(itemId, revision);
        if (version == null
                || anchors.isEmpty()
                || anchors.size() != turn.getAnchors().size()
                || !version.equals(ConversationAnchors.work(anchors.getFirst()))) return false;
        long workspaceId = turn.getWorkspaceId();
        long accountId = turn.getAccountId();
        // Fail closed at handoff and end if current routing no longer admits the asker on the team model.
        return check(workspaceId, accountId, anchors, () -> teamModel.admitsNow(workspaceId, accountId)).stream()
                .allMatch(Checked::available);
    }

    /** Checks the stored attachments of a timeline page, with batched attribution before and after the content load. */
    Map<UUID, List<Checked>> checkPage(long workspaceId, long accountId, Map<UUID, List<Anchor>> byTurn) {
        Map<UUID, SubmittedVersions.Ref> readable = new HashMap<>();
        byTurn.forEach((turn, anchors) -> {
            var work = readableWork(workspaceId, accountId, anchors, () -> teamModel.admitsNow(workspaceId, accountId));
            if (work != null) readable.put(turn, work);
        });
        var allowed = attribution.check(
                workspaceId,
                readable.values().stream()
                        .map(SubmittedVersions.Ref::teamItemId)
                        .collect(Collectors.toSet()));
        Map<UUID, Loaded> loaded = new HashMap<>();
        byTurn.forEach((turn, anchors) -> {
            var content = load(workspaceId, accountId, anchors, readable.get(turn), allowed);
            if (content != null) loaded.put(turn, content);
        });
        var afterLoad = recheck(workspaceId, loaded.values());
        Map<UUID, List<Checked>> checked = new HashMap<>();
        byTurn.forEach((turn, anchors) -> checked.put(turn, render(workspaceId, anchors, loaded.get(turn), afterLoad)));
        return checked;
    }

    List<Checked> check(long workspaceId, long accountId, List<Anchor> anchors, BooleanSupplier onTeamModel) {
        var work = readableWork(workspaceId, accountId, anchors, onTeamModel);
        var allowed = attribution.check(workspaceId, work == null ? List.of() : List.of(work.teamItemId()));
        var loaded = load(workspaceId, accountId, anchors, work, allowed);
        var afterLoad = recheck(workspaceId, loaded == null ? List.of() : List.of(loaded));
        return render(workspaceId, anchors, loaded, afterLoad);
    }

    private SubmittedVersions.@Nullable Ref readableWork(
            long workspaceId, long accountId, List<Anchor> anchors, BooleanSupplier onTeamModel) {
        if (anchors.isEmpty()) return null;
        Anchor first = anchors.getFirst();
        UUID team = first.teamId();
        SubmittedVersions.@Nullable Ref work = first.kind() == Kind.WORK_ITEM ? ConversationAnchors.work(first) : null;
        return team != null
                        && work != null
                        // The team AI rule (ADR 0165) comes first: with the team mentor off, no team work reaches a
                        // model.
                        && teamAi.permitsTeamWork(workspaceId)
                        // Team work uses only the course-approved model, not a model of the person's own choice.
                        && onTeamModel.getAsBoolean()
                        && teams.isCurrentMember(workspaceId, team, accountId)
                        // The guard adds the account's status. Staff outside the team stay out through membership.
                        && audience.mayReadTeam(workspaceId, team, accountId)
                        && teamItems
                                .teamOf(workspaceId, work.teamItemId())
                                .filter(team::equals)
                                .isPresent()
                        && versions.states(workspaceId, List.of(work)).get(work) == SubmittedVersions.State.AVAILABLE
                ? work
                : null;
    }

    private record Loaded(
            long teamItemId,
            @Nullable String title,
            Map<String, SubmittedElements.Element> elements,
            Map<UUID, AssessmentPort.TeamObservation> observations) {}

    private @Nullable Loaded load(
            long workspaceId,
            long accountId,
            List<Anchor> anchors,
            SubmittedVersions.@Nullable Ref work,
            TeamItemAttribution.Read allowed) {
        if (work == null || !allowed.allows(workspaceId, work.teamItemId())) return null;
        Anchor first = anchors.getFirst();
        var title = versions.titles(workspaceId, List.of(work)).get(work);
        var elements = snapshotElements.elements(
                workspaceId,
                work,
                anchors.stream()
                        .skip(1)
                        .filter(anchor -> ConversationAnchors.element(anchor, first))
                        .map(Anchor::id)
                        .toList());
        var observations = assessments.teamObservations(
                workspaceId,
                accountId,
                Objects.requireNonNull(first.teamId()),
                work.teamItemId(),
                work.versionId(),
                anchors.stream()
                        .skip(1)
                        .filter(anchor -> anchor.kind() == Kind.OBSERVATION)
                        .map(ConversationAnchors::observation)
                        .flatMap(Optional::stream)
                        .toList());
        return new Loaded(work.teamItemId(), title, elements, observations);
    }

    /** A restriction can commit while the content loads, so every loaded work is checked again before it renders. */
    private TeamItemAttribution.Read recheck(long workspaceId, Collection<Loaded> loaded) {
        return attribution.check(
                workspaceId, loaded.stream().map(Loaded::teamItemId).collect(Collectors.toSet()));
    }

    private static List<Checked> render(
            long workspaceId, List<Anchor> anchors, @Nullable Loaded loaded, TeamItemAttribution.Read afterLoad) {
        if (anchors.isEmpty()) return List.of();
        // The check after the load decides for the work's title, its elements and its observations alike.
        var kept = loaded != null && afterLoad.allows(workspaceId, loaded.teamItemId()) ? loaded : null;
        var elements = kept == null ? Map.<String, SubmittedElements.Element>of() : kept.elements();
        var observations = kept == null ? Map.<UUID, AssessmentPort.TeamObservation>of() : kept.observations();
        Anchor first = anchors.getFirst();
        List<Checked> checked = new ArrayList<>();
        checked.add(new Checked(Kind.WORK_ITEM, first, kept != null, kept == null ? null : kept.title(), null, null));
        for (Anchor anchor : anchors.subList(1, anchors.size())) {
            switch (anchor.kind()) {
                case ELEMENT -> {
                    var element = ConversationAnchors.element(anchor, first) ? elements.get(anchor.id()) : null;
                    checked.add(new Checked(
                            Kind.ELEMENT,
                            anchor,
                            element != null,
                            element == null ? null : element.label(),
                            element,
                            null));
                }
                case OBSERVATION -> {
                    var observation = ConversationAnchors.observation(anchor)
                            .map(observations::get)
                            .orElse(null);
                    String label = observation == null
                            ? null
                            : observation.practiceName() != null
                                    ? observation.practiceName()
                                    : observation.practiceSlug();
                    checked.add(new Checked(Kind.OBSERVATION, anchor, observation != null, label, null, observation));
                }
                // The send admits the work only first; a stored turn holds no other.
                case WORK_ITEM -> checked.add(new Checked(Kind.WORK_ITEM, anchor, false, null, null, null));
            }
        }
        return checked;
    }
}
