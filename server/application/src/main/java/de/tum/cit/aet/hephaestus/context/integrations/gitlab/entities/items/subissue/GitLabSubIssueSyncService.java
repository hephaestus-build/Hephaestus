package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.subissue;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository.Related;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.events.GitLabPayloads;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.context.sync.scm.ScmWorkItemIndex;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;

/**
 * Syncs sub-issue (parent-child) relationships for GitLab issues.
 * <p>
 * Uses the GitLab GraphQL Work Item hierarchy API to fetch parent-child
 * relationships. GitLab models hierarchy through WorkItem widgets, not
 * through issue links (the REST issue links API does not support
 * {@code is_child_of}/{@code is_parent_of} — those types do not exist).
 * <p>
 * Uses a single paginated GraphQL query per repository.
 * <p>
 * Includes stale parent cleanup: if a parent-child relationship is
 * removed in GitLab, the local DB is updated to clear the parent.
 * <p>
 * No webhook support — runs only during scheduled sync.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabSubIssueSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitLabSubIssueSyncService.class);
    private static final String DOCUMENT_NAME = "GetProjectWorkItemHierarchy";
    private static final int PAGE_SIZE = 50;

    private final GitLabIssueRepository issueRepository;
    private final ProjectRepository repositoryRepository;
    private final GitLabGraphQlClientProvider graphQlClientProvider;
    private final GitLabGraphQlResponseHandler responseHandler;
    private final GitLabProjectAdmission admission;
    private final ApplicationEventPublisher events;
    private final ScmWorkItemIndex index;

    public GitLabSubIssueSyncService(
            GitLabIssueRepository issueRepository,
            ProjectRepository repositoryRepository,
            GitLabGraphQlClientProvider graphQlClientProvider,
            GitLabGraphQlResponseHandler responseHandler,
            GitLabProjectAdmission admission,
            ScmWorkItemIndex index,
            ApplicationEventPublisher events) {
        this.issueRepository = issueRepository;
        this.repositoryRepository = repositoryRepository;
        this.graphQlClientProvider = graphQlClientProvider;
        this.responseHandler = responseHandler;
        this.admission = admission;
        this.index = index;
        this.events = events;
    }

    /**
     * Syncs parent-child relationships for all issues in a repository
     * using the GitLab GraphQL WorkItem hierarchy API.
     *
     * @param scopeId    workspace scope ID
     * @param repository the repository to sync sub-issues for
     * @return sync result
     */
    public SyncResult syncSubIssuesForRepository(Long scopeId, Project repository) {
        return admission
                .capture(scopeId, repository)
                .map(read -> syncSubIssuesForRepository(scopeId, repository, read))
                .orElseGet(() -> SyncResult.completed(0));
    }

    public SyncResult syncSubIssuesForRepository(
            Long scopeId, Project repository, GitLabProjectAdmission.ProjectRead read) {
        String projectPath = repository.getPathWithNamespace();
        String safeProjectPath = Objects.requireNonNullElse(sanitizeForLog(projectPath), "<unknown>");

        if (!issueRepository.existsByProject_IdAndDeletedAtIsNull(repository.getId())) return SyncResult.completed(0);

        // Track which issues have a parent according to GitLab
        Set<Long> issuesWithParentInGitLab = new HashSet<>();
        Set<Long> unknownHierarchyIssueIds = new HashSet<>();
        int totalLinked = 0;

        HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId, Duration.ofSeconds(30));
        String cursor = null;
        String previousCursor = null;
        int page = 0;
        boolean complete = false;

        try {
            do {
                if (page >= GitLabSyncConstants.MAX_PAGINATION_PAGES) {
                    log.warn("Reached max pagination: project={}", safeProjectPath);
                    break;
                }

                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(DOCUMENT_NAME)
                        .variable("fullPath", projectPath)
                        .variable("first", PAGE_SIZE)
                        .variable("after", cursor));

                var handleResult = responseHandler.handle(response, "sub-issues for " + safeProjectPath, log);
                if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                    break;
                }
                if (!Objects.requireNonNull(response).getErrors().isEmpty()
                        || !responseHandler.isWholePage(response, "project.workItems")) {
                    break;
                }

                // The nodes as GitLab sent them: decoding them into maps again would drop an explicit
                // "parent": null. A page with an unreadable node applies none of its nodes.
                var nodesField = response.field("project.workItems.nodes");
                if (!(nodesField.getValue() instanceof List<?> workItems)
                        || !workItems.stream().allMatch(node -> node instanceof Map<?, ?>)) {
                    break;
                }
                List<Map<String, Object>> nodes = Objects.requireNonNull(nodesField.getValue());

                Integer linked = admission
                        .write(read, () -> {
                            Map<Integer, GitLabIssue> issueByIid = new HashMap<>();
                            for (GitLabIssue issue : issueRepository.findByProject_IdAndIidInAndDeletedAtIsNull(
                                    repository.getId(), namedIids(nodes))) {
                                issueByIid.put(issue.getIid(), issue);
                            }
                            int count = 0;
                            for (Map<String, Object> node : nodes) {
                                count += processWorkItemNode(
                                        node,
                                        issueByIid,
                                        issuesWithParentInGitLab,
                                        unknownHierarchyIssueIds,
                                        repository,
                                        scopeId);
                            }
                            return count;
                        })
                        .orElse(null);
                if (linked == null) return SyncResult.abortedError(totalLinked);
                totalLinked += linked;

                // Pagination
                GitLabPageInfo pageInfo = Objects.requireNonNull(
                        response.field("project.workItems.pageInfo").toEntity(GitLabPageInfo.class));
                if (!pageInfo.hasNextPage()) {
                    complete = true;
                    break;
                }
                cursor = pageInfo.endCursor();
                if (cursor == null
                        || cursor.isBlank()
                        || responseHandler.isPaginationLoop(
                                cursor, previousCursor, "sub-issues for " + safeProjectPath, log)) {
                    break;
                }
                previousCursor = cursor;
                page++;
            } while (true);

            // Unfetched issues may hide real parents. Cleanup requires a whole, error-free final page;
            // identified issues with unreadable hierarchy remain protected individually.
            if (!complete) {
                log.warn("Skipping stale-parent cleanup after an incomplete walk: project={}", safeProjectPath);
                return SyncResult.abortedError(totalLinked);
            }
            int staleCleared = admission
                    .write(
                            read,
                            () -> clearStaleParents(
                                    repository.getId(), issuesWithParentInGitLab, unknownHierarchyIssueIds, scopeId))
                    .orElse(0);

            if (totalLinked > 0 || staleCleared > 0) {
                log.info(
                        "GitLab sub-issue sync: project={}, linked={}, staleCleared={}",
                        safeProjectPath,
                        totalLinked,
                        staleCleared);
            }

            if (!admission.current(read)) return SyncResult.completed(0);
            return unknownHierarchyIssueIds.isEmpty()
                    ? SyncResult.completed(totalLinked)
                    : SyncResult.abortedError(totalLinked);
        } catch (SyncRunLostException lost) {
            throw lost;
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (Exception e) {
            log.warn("Failed sub-issue sync: project={}", safeProjectPath, e);
            return SyncResult.abortedError(totalLinked);
        } finally {
            if (!unknownHierarchyIssueIds.isEmpty()) {
                log.warn(
                        "Incomplete sub-issue sync: project={}, unknownHierarchyItems={}, reason=unreadableHierarchy",
                        safeProjectPath,
                        unknownHierarchyIssueIds.size());
            }
        }
    }

    /** The numbers of the issues on a page and of the parents that they name, in whichever project those are. */
    @SuppressWarnings("unchecked")
    private static Set<Integer> namedIids(List<Map<String, Object>> nodes) {
        var iids = new HashSet<Integer>();
        for (var node : nodes) {
            iids.add(extractIid(node));
            if (!(node.get("widgets") instanceof List<?> widgets)) continue;
            for (var widget : widgets) {
                if (((Map<String, Object>) widget).get("parent") instanceof Map<?, ?> parent)
                    iids.add(extractIid((Map<String, Object>) parent));
            }
        }
        iids.remove(null);
        return iids;
    }

    @SuppressWarnings("unchecked")
    private int processWorkItemNode(
            Map<String, Object> node,
            Map<Integer, GitLabIssue> issueByIid,
            Set<Long> issuesWithParentInGitLab,
            Set<Long> unknownHierarchyIssueIds,
            Project repository,
            Long scopeId) {
        String iidStr = node.get("iid") != null ? node.get("iid").toString() : null;
        if (iidStr == null) return 0;

        int iid;
        try {
            iid = Integer.parseInt(iidStr);
        } catch (NumberFormatException e) {
            return 0;
        }

        GitLabIssue issue = issueByIid.get(iid);
        if (issue == null) return 0;

        // Extract hierarchy widget
        List<Map<String, Object>> widgets = (List<Map<String, Object>>) node.get("widgets");
        if (widgets == null) {
            unknownHierarchyIssueIds.add(issue.getId());
            return 0;
        }

        Integer parentIid = null;
        String parentNamespacePath = null;
        for (Map<String, Object> widget : widgets) {
            String widgetType = (String) widget.get("type");
            if ("HIERARCHY".equals(widgetType)) {
                if (!widget.containsKey("parent")) {
                    unknownHierarchyIssueIds.add(issue.getId());
                    return 0;
                }
                Map<String, Object> parent = (Map<String, Object>) widget.get("parent");
                Object hasParent = widget.get("hasParent");
                if (Boolean.FALSE.equals(hasParent) && parent == null) {
                    return 0;
                }
                if (!Boolean.TRUE.equals(hasParent) || parent == null) {
                    unknownHierarchyIssueIds.add(issue.getId());
                    return 0;
                }
                parentIid = extractIid(parent);
                parentNamespacePath = extractNamespacePath(parent);
                break;
            }
        }

        if (parentIid == null || parentIid <= 0 || parentNamespacePath == null || parentNamespacePath.isBlank()) {
            unknownHierarchyIssueIds.add(issue.getId());
            return 0;
        }
        issuesWithParentInGitLab.add(issue.getId());
        GitLabIssue parentIssue;
        if (parentNamespacePath.equals(repository.getPathWithNamespace())) {
            parentIssue = issueByIid.get(parentIid);
        } else {
            parentIssue = findCrossRepoIssue(parentNamespacePath, parentIid, repository);
        }
        if (parentIssue == null) {
            unknownHierarchyIssueIds.add(issue.getId());
            return 0;
        }

        var move = index.parent(
                scopeId,
                repository.getId(),
                issue.getId(),
                issue.getUpdatedAt(),
                new Related(parentIssue.getId(), parentIssue.getProject().getId()),
                null);
        if (!move.changed()) return 0;
        if (move.previous() != null)
            issueRepository.findById(move.previous()).ifPresent(previous -> publishProgress(previous, scopeId));
        publishProgress(parentIssue, scopeId);
        return 1;
    }

    /**
     * Clears stored parents absent from a complete inventory, except issues with unreadable hierarchy.
     */
    private int clearStaleParents(
            long projectId, Set<Long> issuesWithParentInGitLab, Set<Long> unknownHierarchyIssueIds, Long scopeId) {
        var stale = new HashSet<>(index.withParent(scopeId, projectId));
        stale.removeAll(issuesWithParentInGitLab);
        stale.removeAll(unknownHierarchyIssueIds);
        if (stale.isEmpty()) return 0;
        int cleared = 0;
        for (GitLabIssue issue : issueRepository.findByIdInAndDeletedAtIsNull(stale)) {
            var move = index.parent(scopeId, projectId, issue.getId(), issue.getUpdatedAt(), null, null);
            if (move.changed() && move.previous() != null) {
                issueRepository.findById(move.previous()).ifPresent(previous -> publishProgress(previous, scopeId));
                cleared++;
            }
        }
        return cleared;
    }

    /**
     * GitLab reports a link only through a sync and gives no date for it, so the time of the read counts: without it, no
     * link could start a review.
     */
    private void publishProgress(GitLabIssue parent, Long scopeId) {
        if (parent.getTitle() == null || parent.getDeletedAt() != null) return;
        var context =
                EventContext.forSync(scopeId, parent.getProject().ref(), IdentityProviderType.GITLAB, Instant.now());
        events.publishEvent(new ScmDomainEvent.IssueUpdated(
                GitLabPayloads.issue(parent),
                Set.of(ScmItemEvents.ISSUE_PROGRESS_FIELD),
                context.occurredAt(),
                context,
                null));
    }

    /**
     * Looks up an issue in a different repository on the current provider by namespace path and IID.
     */
    @Nullable
    private GitLabIssue findCrossRepoIssue(String namespacePath, int iid, Project currentRepo) {
        Project crossRepo = repositoryRepository
                .findByServerIdAndPathWithNamespaceIgnoreCase(currentRepo.getServerId(), namespacePath)
                .orElse(null);
        if (crossRepo == null || crossRepo.getId().equals(currentRepo.getId())) {
            return null;
        }
        return issueRepository
                .findByProject_IdAndIidAndDeletedAtIsNull(crossRepo.getId(), iid)
                .orElse(null);
    }

    @Nullable
    @SuppressWarnings("unchecked")
    private static String extractNamespacePath(Map<String, Object> parentMap) {
        Object ns = parentMap.get("namespace");
        if (ns instanceof Map<?, ?> nsMap) {
            Object fullPath = nsMap.get("fullPath");
            return fullPath != null ? fullPath.toString() : null;
        }
        return null;
    }

    @Nullable
    private static Integer extractIid(Map<String, Object> map) {
        Object iid = map.get("iid");
        if (iid instanceof Number n) return n.intValue();
        if (iid instanceof String s) {
            try {
                return Integer.parseInt(s);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }
}
