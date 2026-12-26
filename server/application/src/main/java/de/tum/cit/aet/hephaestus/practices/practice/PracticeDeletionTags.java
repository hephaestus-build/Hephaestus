package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrials;
import de.tum.cit.aet.hephaestus.practices.spi.WorkspaceReviewDefaultsProvider;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * A practice tag covers the practice and all its versions. A draft tag also covers each trial and its state.
 * A group tag covers the group, its members and the feedback settings they inherit.
 */
@Component
@RequiredArgsConstructor
public class PracticeDeletionTags {
    private final PracticeRepository practices;
    private final WorkspaceReviewDefaultsProvider defaults;
    private final ObjectProvider<PracticeTrials> trials;

    Map<Long, String> histories(long workspaceId, Collection<Long> ids, Set<Long> draftIds) {
        if (ids.isEmpty()) return Map.of();
        Map<Long, String> trialTags =
                draftIds.isEmpty() ? Map.of() : trials.getObject().trialTags(workspaceId, draftIds);
        return practices.historiesWithDrafts(workspaceId, ids).stream()
                .collect(Collectors.toMap(
                        PracticeRepository.History::getPracticeId,
                        row -> trialTags.containsKey(row.getPracticeId())
                                ? row.getVersions() + "|" + trialTags.get(row.getPracticeId())
                                : row.getVersions()));
    }

    String practice(Practice practice, Map<Long, String> histories) {
        return practice(
                practice.getId(),
                Objects.requireNonNull(practice.getCurrentVersion().getId()),
                practice.getState(),
                practice.getUpdatedAt(),
                histories);
    }

    String practice(
            long id, long current, PracticeState state, @Nullable Instant updatedAt, Map<Long, String> histories) {
        return new CanonicalDigest()
                .add("practice")
                .add(Long.toString(id))
                .add(Long.toString(current))
                .add(state.name())
                .addNullable(updatedAt == null ? null : updatedAt.toString())
                .addNullable(histories.get(id))
                .hex();
    }

    String practice(long workspaceId, Practice practice) {
        long id = practice.getId();
        return practice(
                practice,
                histories(
                        workspaceId, List.of(id), practice.getState() == PracticeState.DRAFT ? Set.of(id) : Set.of()));
    }

    void checkPractice(long workspaceId, Practice practice, @Nullable EntityTagPrecondition expected) {
        EntityTagPrecondition.requireExact(expected, practice(workspaceId, practice));
    }

    Map<Long, List<PracticeRepository.Member>> members(long workspaceId, Collection<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        return practices.membersWithDrafts(workspaceId, ids).stream()
                .collect(Collectors.groupingBy(PracticeRepository.Member::groupId));
    }

    String group(
            PracticeGroup group,
            @Nullable FeedbackMode mode,
            boolean workCopy,
            Map<Long, List<PracticeRepository.Member>> members) {
        var digest = new CanonicalDigest()
                .add("group")
                .add(group.getId().toString())
                .add(group.getName())
                .addNullable(group.getDescription())
                .addNullable(group.getIcon())
                .addNullable(group.getColor())
                .addInt(group.getPosition())
                .addInt(group.isShownToPeople() ? 1 : 0)
                .add(String.valueOf(group.getFeedbackMode()))
                .addInt(group.isWorkCopyEnabled() ? 1 : 0)
                .add(String.valueOf(mode))
                .addInt(workCopy ? 1 : 0);
        for (var member : members.getOrDefault(group.getId(), List.of())) {
            digest.add(Long.toString(member.id()))
                    .add(String.valueOf(member.mode()))
                    .addInt(member.workCopy() ? 1 : 0);
        }
        return digest.hex();
    }

    void checkGroup(long workspaceId, PracticeGroup group, @Nullable EntityTagPrecondition expected) {
        EntityTagPrecondition.requireExact(
                expected,
                group(
                        group,
                        defaults.rawDefaultFeedbackMode(workspaceId),
                        defaults.forWorkspace(workspaceId).workCopyEnabled(),
                        members(workspaceId, List.of(group.getId()))));
    }
}
