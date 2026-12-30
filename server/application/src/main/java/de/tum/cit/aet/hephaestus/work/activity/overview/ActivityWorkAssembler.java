package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityQueryRepository.Occurrence;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityQueryRepository.WorkGroup;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityActionDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmLinkedWork;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmLinks;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.spi.ActivityScmFacts;
import de.tum.cit.aet.hephaestus.work.spi.ActivityOutcomes;
import java.util.Arrays;
import java.util.HashMap;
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
@ConditionalOnServerRole
@RequiredArgsConstructor
class ActivityWorkAssembler {

    private static final String WORK = "work:";

    private final WorkItemQueryRepository workItems;
    private final ActivityScmFacts scm;
    private final ScmReferences references;
    private final ScmLinkedWork linkedWork;
    private final ActivityOutcomes outcomes;
    private final ScmLinks links;

    List<ActivityWorkDTO> assemble(
            ActivityScope scope,
            List<WorkGroup> groups,
            Map<String, List<Occurrence>> recent,
            boolean includeOwnOutcomes) {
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
        Map<Long, User> userById = scm
                .users(Stream.concat(
                                groups.stream().flatMap(ActivityWorkAssembler::actorIds),
                                workById.values().stream().flatMap(ActivityWorkAssembler::operatorIds))
                        .collect(Collectors.toSet()))
                .stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));

        var items = new HashMap<String, WorkItemDTO>();
        var origins = new HashMap<Long, ProviderReference>();
        for (var group : groups) {
            if (!group.getId().startsWith(WORK)) continue;
            var id = workId(group.getId());
            var item = available(group, page.onConnection(group.getConnectionId()), workById.get(id));
            if (item != null) {
                items.put(group.getId(), item);
                origins.put(id, item.reference());
            }
        }
        var reader = SecurityUtils.getCurrentAccountId();
        var resolved = reader.filter(ignored -> !origins.isEmpty())
                .map(id -> linkedWork.resolve(scope.workspaceId(), id, origins))
                .orElseGet(Map::of);
        var reviews = reader.filter(ignored -> includeOwnOutcomes && !resolved.isEmpty())
                .map(id -> outcomes.forReader(
                        scope.workspaceId(),
                        id,
                        resolved.values().stream()
                                .map(ScmLinkedWork.Resolved::itemId)
                                .toList()))
                .orElseGet(Map::of);
        return groups.stream()
                .map(group -> {
                    var source = page.onConnection(group.getConnectionId());
                    var item = items.get(group.getId());
                    var link = item == null ? null : resolved.get(item.id());
                    return new ActivityWorkDTO(
                            group.getId(),
                            item,
                            Arrays.stream(ActivityKind.values())
                                    .filter(kind -> group.count(kind) > 0)
                                    .map(kind -> new ActivityActionDTO(kind, (int) group.count(kind)))
                                    .toList(),
                            group.getLastOccurredAt(),
                            actorIds(group)
                                    .map(userById::get)
                                    .filter(Objects::nonNull)
                                    .sorted(ActivityScopeResolver.BY_NAME)
                                    .map(user -> Objects.requireNonNull(UserInfoDTO.fromUser(user, source)))
                                    .toList(),
                            recent.getOrDefault(group.getId(), List.of()).stream()
                                    .filter(event -> userById.containsKey(event.getActorId()))
                                    .map(event -> new ActivityWorkDTO.ActivityOccurrenceDTO(
                                            ActivityKind.of(event.getEventType())
                                                    .orElseThrow(),
                                            event.getOccurredAt(),
                                            event.getActorId(),
                                            item != null
                                                            && link != null
                                                            && item.reference()
                                                                    instanceof ProviderReference.Visible visible
                                                    ? links.comment(visible, event.getPermalink())
                                                    : null,
                                            item == null
                                                    ? null
                                                    : operator(event, workById.get(item.id()), userById, source)))
                                    .toList(),
                            link == null ? null : Long.toString(link.itemId()),
                            link != null && link.hasLinkedWork(),
                            link == null ? null : reviews.get(link.itemId()));
                })
                .toList();
    }

    /** The ledger credits an outcome to the author. The work itself names who merged or closed it, and when. */
    private static @Nullable UserInfoDTO operator(
            Occurrence event, @Nullable Issue work, Map<Long, User> users, ScmReferences.Page page) {
        if (work == null) return null;
        var operator = switch (event.getEventType()) {
            case PULL_REQUEST_MERGED ->
                work instanceof PullRequest pull && event.getOccurredAt().equals(pull.getMergedAt())
                        ? pull.getMergedBy()
                        : null;
            case PULL_REQUEST_CLOSED, ISSUE_CLOSED -> work.closedByAt(event.getOccurredAt());
            default -> null;
        };
        var user = operator == null ? null : users.get(operator.getId());
        return user == null ? null : UserInfoDTO.fromUser(user, page);
    }

    private static Stream<Long> operatorIds(Issue work) {
        return Stream.of(work.getClosedBy(), work instanceof PullRequest pull ? pull.getMergedBy() : null)
                .filter(Objects::nonNull)
                .map(User::getId);
    }

    private static @Nullable WorkItemDTO available(WorkGroup group, ScmReferences.Page page, @Nullable Issue work) {
        if (work == null
                || work.getDeletedAt() != null
                || work.getRepository() == null
                || work.getRepository().getId() != group.getRepositoryId()) return null;
        return WorkItemDTO.from(work, page, null, null);
    }

    private static Stream<Long> actorIds(WorkGroup group) {
        return Arrays.stream(group.getActorIds().split(",")).map(Long::valueOf);
    }

    private static Long workId(String groupId) {
        return Long.valueOf(groupId.substring(WORK.length()));
    }
}
