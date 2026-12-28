package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityQueryRepository.WorkEvent;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityQueryRepository.WorkGroup;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityActionDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityWorkEventsDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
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

    List<ActivityWorkDTO> assemble(List<WorkGroup> groups) {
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
                                ? WorkItemDTO.fromAvailable(workById.get(workId(group.getId())))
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
                                .map(user -> Objects.requireNonNull(UserInfoDTO.fromUser(user)))
                                .toList()))
                .toList();
    }

    private static Stream<Long> actorIds(WorkGroup group) {
        return Arrays.stream(group.getActorIds().split(",")).map(Long::valueOf);
    }

    List<ActivityWorkEventsDTO.Event> assembleEvents(List<WorkEvent> events) {
        var users = scm.users(events.stream().map(WorkEvent::getActorId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));
        return events.stream()
                .flatMap(event -> {
                    var user = users.get(event.getActorId());
                    if (user == null) return Stream.empty();
                    return Stream.of(new ActivityWorkEventsDTO.Event(
                            event.getId(),
                            event.getOccurredAt(),
                            ActivityKind.of(event.getEventType()).orElseThrow(),
                            Objects.requireNonNull(UserInfoDTO.fromUser(user))));
                })
                .toList();
    }

    private static Long workId(String groupId) {
        return Long.valueOf(groupId.substring(WORK.length()));
    }
}
