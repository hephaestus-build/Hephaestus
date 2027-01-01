package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issuedependency;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.RepeatedOutage;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmWorkItemIndex;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmWorkItemIndex.IssueLink;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.entities.relations.ItemRelations.Inventory;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabReadTarget;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;

/**
 * Syncs issue dependency (blocking) relationships for GitLab issues.
 * <p>
 * Uses the GitLab REST API {@code GET /projects/:id/issues/:iid/links}
 * to fetch linked issues. Maps {@code blocks} and {@code is_blocked_by}
 * link types to item relations.
 * <p>
 * Every run reads the links of every issue, because no webhook reports a link change. The calls run one at a time, and
 * the run stops when GitLab limits them. A run that stops, or that could not read some issues' links, does not report
 * itself complete.
 * <p>
 * GitLab reports a link from both of its issues, so the blocked issue's own read removes an edge that GitLab dropped.
 * <p>
 * No webhook available (GitLab doesn't fire events for issue link changes).
 * Runs only during scheduled sync.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabIssueDependencySyncService {

    private static final Logger log = LoggerFactory.getLogger(GitLabIssueDependencySyncService.class);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

    private final GitLabIssueRepository issueRepository;
    private final ProjectRepository repositoryRepository;
    private final GitLabCalls gitlab;
    private final ScmWorkItemIndex index;
    private final GitLabProjectAdmission admission;

    public GitLabIssueDependencySyncService(
            GitLabIssueRepository issueRepository,
            ProjectRepository repositoryRepository,
            GitLabCalls gitlab,
            ScmWorkItemIndex index,
            GitLabProjectAdmission admission) {
        this.index = index;
        this.issueRepository = issueRepository;
        this.repositoryRepository = repositoryRepository;
        this.gitlab = gitlab;
        this.admission = admission;
    }

    /** Syncs the blocking and blocked-by relationships of every issue in {@code repository}. */
    public SyncResult syncDependenciesForRepository(Long scopeId, Project repository) {
        return admission
                .capture(scopeId, repository)
                .map(read -> syncDependenciesForRepository(scopeId, repository, read))
                .orElseGet(() -> SyncResult.completed(0));
    }

    public SyncResult syncDependenciesForRepository(
            Long scopeId, Project repository, GitLabProjectAdmission.ProjectRead read) {
        String safeProjectPath =
                Objects.requireNonNullElse(sanitizeForLog(repository.getPathWithNamespace()), "<unknown>");

        List<GitLabIssue> issuesToProcess = issueRepository.findLive(repository.getId()).stream()
                .filter(i -> i.getIid() > 0)
                .toList();
        if (issuesToProcess.isEmpty()) return SyncResult.completed(0);

        var access = GitLabReadTarget.access(gitlab, scopeId);
        long nativeId = repository.getNativeId();

        int totalDeps = 0;
        int unread = 0;
        var outage = new RepeatedOutage();

        for (GitLabIssue issue : RepeatedOutage.inRandomOrder(issuesToProcess)) {
            try {
                int deps = processIssueDependencies(access, nativeId, issue, repository, admission.renewed(read));
                totalDeps += deps;
                outage.answered();
            } catch (ProviderReply.ThrottleException limited) {
                log.info(
                        "GitLab dependency sync stopped at the rate limit: project={}, until={}",
                        safeProjectPath,
                        limited.until());
                return admission.current(read) ? SyncResult.abortedRateLimit(totalDeps) : SyncResult.completed(0);
            } catch (ConnectionEndedException ended) {
                log.info("GitLab dependency sync stopped, its connection ended: project={}", safeProjectPath);
                return admission.current(read) ? SyncResult.abortedError(totalDeps) : SyncResult.completed(0);
            } catch (SyncRunLostException lost) {
                throw lost;
            } catch (CancellationException cancelled) {
                throw cancelled;
            } catch (Exception e) {
                unread++;
                log.debug(
                        "Failed to fetch issue links for dependencies: project={}, issue=#{}",
                        safeProjectPath,
                        issue.getIid(),
                        e);
                outage.failed(e);
                if (outage.endsThePass()) {
                    log.warn(
                            "Stopped GitLab dependency sync: reason=twoFailedReadsInARow, project={}", safeProjectPath);
                    return admission.current(read) ? SyncResult.abortedError(totalDeps) : SyncResult.completed(0);
                }
            }
        }

        if (unread > 0) {
            log.warn(
                    "Incomplete GitLab dependency sync: project={}, issuesUnread={}, issuesProcessed={}",
                    safeProjectPath,
                    unread,
                    issuesToProcess.size());
        } else if (totalDeps > 0) {
            log.info(
                    "GitLab dependency sync: project={}, issuesProcessed={}, dependenciesProcessed={}",
                    safeProjectPath,
                    issuesToProcess.size(),
                    totalDeps);
        }

        if (!admission.current(read)) return SyncResult.completed(0);
        return unread > 0 ? SyncResult.completedWithWarnings(totalDeps) : SyncResult.completed(totalDeps);
    }

    private int processIssueDependencies(
            GitLabCalls.Access access,
            long projectId,
            GitLabIssue issue,
            Project repository,
            GitLabProjectAdmission.ProjectRead read) {
        List<Map<String, Object>> links = new ArrayList<>();
        var seen = new HashSet<String>();
        for (int page = 1; ; page++) {
            var answer = access.read(
                    REQUEST_TIMEOUT,
                    new ParameterizedTypeReference<List<Map<String, Object>>>() {},
                    "/projects/{project}/issues/{iid}/links?per_page=100&page={page}",
                    projectId,
                    issue.getIid(),
                    page);
            var body = answer.getBody();
            if (body == null) return 0;
            for (var link : body) {
                if (extractIid(link) == null || !(link.get("link_type") instanceof String)) return 0;
                if (!seen.add(link.get("project_id") + ":" + extractIid(link))) return 0;
                links.add(link);
            }
            String next = answer.getHeaders().getFirst("X-Next-Page");
            if (next == null ? body.size() < 100 : next.isBlank()) break;
            if (body.isEmpty() || (next != null && !next.equals(Integer.toString(page + 1)))) return 0;
        }

        return admission
                .write(
                        read,
                        () -> issueRepository
                                .lockById(issue.getId())
                                .map(current -> applyIssueDependencies(links, current, repository, read))
                                .orElse(0))
                .orElse(0);
    }

    private int applyIssueDependencies(
            List<Map<String, Object>> links,
            GitLabIssue issue,
            Project repository,
            GitLabProjectAdmission.ProjectRead read) {
        var blockedBy = new ArrayList<IssueLink>();
        var blocking = new ArrayList<IssueLink>();
        var related = new ArrayList<IssueLink>();
        for (var link : links) {
            var peer = findIssueByLink(link, Objects.requireNonNull(extractIid(link)), repository);
            if (peer == null || peer.isConfidential() || !admission.allowsReference(read, peer.getProject())) continue;
            var target = new IssueLink(peer.getProject().getId(), peer.getId(), peer.getUpdatedAt());
            if (!(link.get("link_type") instanceof String type)) return 0;
            switch (type) {
                case "is_blocked_by" -> blockedBy.add(target);
                case "blocks" -> blocking.add(target);
                case "relates_to" -> related.add(target);
                default -> {
                    return 0;
                }
            }
        }
        long workspace = read.connection().workspaceId();
        var root = new IssueLink(repository.getId(), issue.getId(), issue.getUpdatedAt());
        return index.dependencies(workspace, root, Inventory.BLOCKED_BY, blockedBy)
                + index.dependencies(workspace, root, Inventory.BLOCKING, blocking)
                + index.dependencies(workspace, root, Inventory.RELATED, related);
    }

    /**
     * Finds an issue from a link response by its project first: an IID is unique only within one project, so
     * another project's issue #5 must never resolve to this project's #5. A link without a project id names this
     * project; an unreadable project id names none.
     */
    @Nullable
    private GitLabIssue findIssueByLink(Map<String, Object> link, int linkedIid, Project repository) {
        Object projectId = link.get("project_id");
        Project linkedRepository;
        if (projectId == null
                || (projectId instanceof Number number && number.longValue() == repository.getNativeId())) {
            linkedRepository = repository;
        } else if (projectId instanceof Number other && other.longValue() > 0) {
            linkedRepository = repositoryRepository
                    .findByServerIdAndNativeId(repository.getServerId(), other.longValue())
                    .orElse(null);
        } else {
            linkedRepository = null;
        }
        if (linkedRepository == null) return null;
        return issueRepository
                .findByProject_IdAndIidAndDeletedAtIsNull(linkedRepository.getId(), linkedIid)
                .orElse(null);
    }

    @Nullable
    private static Integer extractIid(Map<String, Object> linkMap) {
        Object iid = linkMap.get("iid");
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
