package de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuedependency;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabReadTarget;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.common.RepeatedOutage;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import java.time.Duration;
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
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;

/**
 * Syncs issue dependency (blocking) relationships for GitLab issues.
 * <p>
 * Uses the GitLab REST API {@code GET /projects/:id/issues/:iid/links}
 * to fetch linked issues. Maps {@code blocks} and {@code is_blocked_by}
 * link types to the {@code issue_blocking} join table.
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

    private final ItemIndexService items;
    private final GitLabIssueRepository issueRepository;
    private final ProjectRepository repositoryRepository;
    private final GitLabCalls gitlab;
    private final GitLabProjectAdmission admission;

    public GitLabIssueDependencySyncService(
            ItemIndexService items,
            GitLabIssueRepository issueRepository,
            ProjectRepository repositoryRepository,
            GitLabCalls gitlab,
            GitLabProjectAdmission admission) {
        this.items = items;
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
        List<Map<String, Object>> links = access.read(
                        REQUEST_TIMEOUT,
                        new ParameterizedTypeReference<List<Map<String, Object>>>() {},
                        "/projects/{project}/issues/{iid}/links",
                        projectId,
                        issue.getIid())
                .getBody();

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
            @Nullable List<Map<String, Object>> links,
            GitLabIssue issue,
            Project repository,
            GitLabProjectAdmission.ProjectRead read) {
        // A response without a body says nothing about this issue's links, so no stored edge is removed.
        if (links == null) return 0;
        if (links.isEmpty()) {
            // No links — clear the stale blockedBy entries this read may change
            clearBlockersInScope(issue, read);
            return 0;
        }

        Set<Long> currentBlockerIds = new HashSet<>();

        int depsFound = 0;

        for (Map<String, Object> link : links) {
            String linkType = (String) link.get("link_type");
            if (linkType == null) continue;

            Integer linkedIid = extractIid(link);
            if (linkedIid == null) continue;

            if ("is_blocked_by".equals(linkType)) {
                // The linked issue blocks this issue
                GitLabIssue blocker = findIssueByLink(link, linkedIid, repository);
                Project referenced = blocker != null ? blocker.getProject() : null;
                if (blocker != null && referenced != null && admission.allowsReference(read, referenced)) {
                    currentBlockerIds.add(blocker.getId());
                    if (!issue.getBlockedBy().contains(blocker)) {
                        issue.getBlockedBy().add(blocker);
                        depsFound++;
                    }
                }
            } else if ("blocks".equals(linkType)) {
                // This issue blocks the linked issue
                GitLabIssue blocked = findIssueByLink(link, linkedIid, repository);
                Project referenced = blocked != null ? blocked.getProject() : null;
                if (blocked != null && referenced != null && admission.allowsReference(read, referenced)) {
                    GitLabIssue blockedWithDeps =
                            issueRepository.lockById(blocked.getId()).orElse(null);
                    if (blockedWithDeps == null) continue;
                    if (!blockedWithDeps.getBlockedBy().contains(issue)) {
                        blockedWithDeps.getBlockedBy().add(issue);
                        issueRepository.saveAndFlush(blockedWithDeps);
                        items.refresh(blockedWithDeps.itemKind(), List.of(blockedWithDeps.getId()));
                        depsFound++;
                    }
                }
            }
        }

        // Remove stale blockers: issues that no longer block this issue
        issue.getBlockedBy()
                .removeIf(blocker -> !currentBlockerIds.contains(blocker.getId()) && mayChange(read, blocker));

        issueRepository.saveAndFlush(issue);
        items.refresh(issue.itemKind(), List.of(issue.getId()));
        return depsFound;
    }

    /**
     * Clears the blockers this read may change for an issue that has no links in GitLab.
     */
    private void clearBlockersInScope(GitLabIssue issue, GitLabProjectAdmission.ProjectRead read) {

        if (issue.getBlockedBy().removeIf(blocker -> mayChange(read, blocker))) {
            issueRepository.saveAndFlush(issue);
            items.refresh(issue.itemKind(), List.of(issue.getId()));
        }
    }

    /**
     * Whether this read may change an edge to {@code blocker}. An edge to a project the workspace may not refer to
     * may be used by another workspace. A refusal to read that project does not establish deletion of the edge.
     */
    private boolean mayChange(GitLabProjectAdmission.ProjectRead read, GitLabIssue blocker) {
        Project referenced = blocker.getProject();
        return referenced != null && admission.allowsReference(read, referenced);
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
                    .findByProviderIdAndNativeId(repository.getProviderId(), other.longValue())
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
