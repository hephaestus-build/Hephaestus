package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityQueryRepository.Occurrence;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityQueryRepository.WorkGroup;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityActionDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.spi.ActivityScmFacts;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Turns a page of work groups into work list entries, loading the page's pull requests, issues and people once
 * each. A group whose source work is gone remains without source details.
 */
@Component
@RequiredArgsConstructor
class ActivityWorkAssembler {

    private static final String WORK = "work:";

    private final WorkItemQueryRepository workItems;
    private final ActivityScmFacts scm;
    private final ScmReferences references;

    List<ActivityWorkDTO> assemble(ActivityScope scope, List<WorkGroup> groups, Map<String, List<Occurrence>> recent) {
        var page = references.page(scope.workspaceId());
        Set<Long> workIds = groups.stream()
                .map(WorkGroup::getId)
                .filter(id -> id.startsWith(WORK))
                .map(ActivityWorkAssembler::workId)
                .collect(Collectors.toSet());
        Map<Long, Issue> workById = workIds.isEmpty()
                ? Map.of()
                : workItems.findAllByIdIn(workIds).stream()
                        .collect(Collectors.toMap(Issue::getId, Function.identity()));
        Map<Long, User> userById =
                scm
                        .users(groups.stream()
                                .flatMap(ActivityWorkAssembler::actorIds)
                                .collect(Collectors.toSet()))
                        .stream()
                        .collect(Collectors.toMap(User::getId, Function.identity()));

        return groups.stream()
                .map(group -> new ActivityWorkDTO(
                        group.getId(),
                        group.getId().startsWith(WORK)
                                ? available(scope, page, workById.get(workId(group.getId())))
                                : null,
                        Arrays.stream(ActivityKind.values())
                                .filter(kind -> group.count(kind) > 0)
                                .map(kind -> new ActivityActionDTO(kind, (int) group.count(kind)))
                                .toList(),
                        group.getLastOccurredAt(),
                        actorIds(group)
                                .map(userById::get)
                                .filter(Objects::nonNull)
                                .sorted(ActivityScopeResolver.BY_NAME)
                                .map(user -> Objects.requireNonNull(UserInfoDTO.fromUser(user, page)))
                                .toList(),
                        recent.getOrDefault(group.getId(), List.of()).stream()
                                .filter(event -> userById.containsKey(event.getActorId()))
                                .map(event -> new ActivityWorkDTO.ActivityOccurrenceDTO(
                                        ActivityKind.of(event.getEventType()).orElseThrow(),
                                        event.getOccurredAt(),
                                        event.getActorId()))
                                .toList()))
                .toList();
    }

    private static @Nullable WorkItemDTO available(ActivityScope scope, ScmReferences.Page page, @Nullable Issue work) {
        if (work == null
                || work.getDeletedAt() != null
                || work.getRepository() == null
                || !scope.repositoryIds().contains(work.getRepository().getId())) return null;
        return WorkItemDTO.from(work, page, null, null);
    }

    private static Stream<Long> actorIds(WorkGroup group) {
        return Arrays.stream(group.getActorIds().split(",")).map(Long::valueOf);
    }

    private static Long workId(String groupId) {
        return Long.valueOf(groupId.substring(WORK.length()));
    }
}
