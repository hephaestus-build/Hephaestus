package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.repository;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.commit.GitLabCommitMergeRequestLinker;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.repository.dto.GitLabPushEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabEventHandling;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabEventPreparation;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabRouteWrites;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Handles GitLab push webhook events.
 * <p>
 * Stores the pushed commits of a project that admission stored before.
 * <p>
 * When local git checkout is enabled ({@code hephaestus.git.enabled=true}), pushes to the
 * default branch trigger a local clone/fetch and JGit commit walk, providing line-level
 * diff statistics (additions/deletions per file). Falls back to webhook-only processing
 * on error or for non-default branches.
 * <p>
 * Only a delivery admitted on its connection's route is handled, for the project admission stored.
 * {@link GitLabPushCommits} writes the commits.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabPushEventHandler extends GitLabEventHandling<GitLabPushEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitLabPushEventHandler.class);

    private final ProjectRepository projects;
    private final GitRepositoryManager gitRepositoryManager;
    private final SyncTargetProvider syncTargetProvider;
    private final GitLabCommitMergeRequestLinker commitMergeRequestLinker;
    private final GitLabRouteWrites routeWrites;
    private final GitLabPushCommits pushCommits;

    private final TransactionTemplate transactions;
    private final GitLabProjectAdmission admission;

    GitLabPushEventHandler(
            ProjectRepository projects,
            GitRepositoryManager gitRepositoryManager,
            SyncTargetProvider syncTargetProvider,
            GitLabCommitMergeRequestLinker commitMergeRequestLinker,
            GitLabRouteWrites routeWrites,
            GitLabPushCommits pushCommits,
            TransactionTemplate transactionTemplate,
            GitLabProjectAdmission admission) {
        this.projects = projects;
        this.gitRepositoryManager = gitRepositoryManager;
        this.syncTargetProvider = syncTargetProvider;
        this.commitMergeRequestLinker = commitMergeRequestLinker;
        this.routeWrites = routeWrites;
        this.pushCommits = pushCommits;
        this.transactions = transactionTemplate;
        this.admission = admission;
    }

    @Override
    public String tool() {
        return "gitlab";
    }

    @Override
    public String eventName() {
        return "push";
    }

    @Override
    protected Class<GitLabPushEventDTO> payloadType() {
        return GitLabPushEventDTO.class;
    }

    @Override
    protected void handlePayload(Event delivery, GitLabPushEventDTO event, EventSteps attempt) {
        if (event.project() == null) {
            log.warn("Received push event with missing project data");
            return;
        }

        String projectPath = event.project().pathWithNamespace();
        if (projectPath == null) {
            log.warn("Received push event with missing project path");
            return;
        }
        String safeProjectPath = Objects.requireNonNullElse(sanitizeForLog(projectPath), "<unknown>");

        String safeRef = sanitizeForLog(event.ref());
        log.debug(
                "Received push event: projectPath={}, ref={}, commits={}",
                safeProjectPath,
                safeRef,
                event.totalCommitsCount());

        Optional<GitLabEventPreparation.AdmittedRoute> route = GitLabEventPreparation.current();
        if (route.isEmpty()) {
            log.warn("Skipped push event: reason=noAdmittedRoute, projectPath={}", safeProjectPath);
            return;
        }
        if (!route.get().contains(projectPath)) {
            log.warn("Skipped push event: reason=outsideConnectedGroup, projectPath={}", safeProjectPath);
            return;
        }

        // Admission already stored the project as GitLab reports it; the payload's copy of its metadata is not written
        // over that.
        GitLabEventPreparation.AdmittedRoute admitted = route.get();
        var preparedPush = transactions.execute(status -> projects.findByServerIdAndPathWithNamespace(
                        admitted.serverId(), projectPath)
                .filter(stored -> routeWrites.admitProject(admitted, stored))
                .flatMap(stored ->
                        admission.capture(admitted.workspaceId(), stored).map(read -> new PreparedPush(stored, read)))
                .orElse(null));

        if (preparedPush != null) {
            Project project = preparedPush.project();
            GitLabProjectAdmission.ProjectRead read = preparedPush.read();
            log.debug("Upserted project from push event: projectPath={}, repoId={}", safeProjectPath, project.getId());

            if (event.isBranchDeletion()) return;

            long scopeId = read.connection().workspaceId();

            // Only a default-branch push is walked for line-level statistics; every other push
            // still
            // fetches so practice reviews see fresh refs.
            if (event.isDefaultBranch() && gitRepositoryManager.isEnabled()) {
                boolean scopeActive = syncTargetProvider.isScopeActiveForSync(scopeId, IntegrationKind.GITLAB);

                if (scopeActive) {
                    pushCommits.processCommitsViaLocalGit(event, project, scopeId, read, attempt);
                } else {
                    log.debug("Skipped local git: reason=scopeNotActive, scopeId={}", scopeId);
                    pushCommits.processCommitsViaWebhook(event, project, false, read, attempt);
                }
            } else {
                if (gitRepositoryManager.isEnabled()) pushCommits.fetchForNonDefaultBranch(event, project, read);
                pushCommits.processCommitsViaWebhook(event, project, false, read, attempt);
            }

            linkCommitsToMergeRequests(scopeId, project, read);
        } else {
            log.warn("Failed to upsert project from push event: projectPath={}", safeProjectPath);
        }
    }

    /** One GraphQL round trip links every MR updated in the push window, rather than one call per commit. */
    private record PreparedPush(Project project, GitLabProjectAdmission.ProjectRead read) {}

    private void linkCommitsToMergeRequests(long scopeId, Project project, GitLabProjectAdmission.ProjectRead read) {
        try {
            commitMergeRequestLinker.linkCommits(
                    scopeId, project, OffsetDateTime.now(ZoneOffset.UTC).minusHours(1), read);
        } catch (DataAccessException | TransactionException e) {
            log.debug(
                    "Push-time commit→MR link failed: repoId={}, error={}",
                    project.getId(),
                    e.getClass().getSimpleName());
        }
    }
}
