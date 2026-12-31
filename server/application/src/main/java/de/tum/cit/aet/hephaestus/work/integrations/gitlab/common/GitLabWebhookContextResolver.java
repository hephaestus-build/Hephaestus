package de.tum.cit.aet.hephaestus.work.integrations.gitlab.common;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabEventPreparation;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabRouteWrites;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Shared context resolver for GitLab webhook handlers. A delivery acts only on the route admission confirmed: for that
 * connection's workspace, never for whichever workspace a payload path happens to match, and only on a project of that
 * connection's GitLab instance that admission confirmed with GitLab. Without an admitted route it resolves nothing.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabWebhookContextResolver {

    private static final Logger log = LoggerFactory.getLogger(GitLabWebhookContextResolver.class);

    private final RepositoryRepository repositoryRepository;
    private final ProjectRepository projects;
    private final GitLabRouteWrites routeWrites;
    private final GitLabProjectAdmission admission;

    GitLabWebhookContextResolver(
            RepositoryRepository repositoryRepository,
            ProjectRepository projects,
            GitLabRouteWrites routeWrites,
            GitLabProjectAdmission admission) {
        this.repositoryRepository = repositoryRepository;
        this.projects = projects;
        this.routeWrites = routeWrites;
        this.admission = admission;
    }

    /**
     * The context for a delivery about the project at {@code pathWithNamespace}.
     *
     * @param action     the action that the delivery names
     * @param eventLabel what the delivery is about, for the log
     * @return empty without an admitted route, or when the route does not admit the project
     */
    public Optional<ProcessingContext> contextFor(String pathWithNamespace, String action, String eventLabel) {
        String safePath = sanitizeForLog(pathWithNamespace);
        var route = GitLabEventPreparation.current().orElse(null);
        if (route == null) {
            log.warn("Skipped {} event: reason=noAdmittedRoute, projectPath={}", eventLabel, safePath);
            return Optional.empty();
        }
        Project project = projects.findByProviderIdAndPathWithNamespace(route.providerId(), pathWithNamespace)
                .orElse(null);
        if (project == null) {
            log.debug("Skipped {} event: reason=projectNotFound, projectPath={}", eventLabel, safePath);
            return Optional.empty();
        }
        if (!routeWrites.admitProject(route, project)) return Optional.empty();
        return Optional.of(ProcessingContext.forWebhook(route.workspaceId(), project, action));
    }

    public Optional<GitLabProjectAdmission.ProjectRead> capture(ProcessingContext context) {
        return admission.capture(context.workspaceId(), context.project());
    }

    /**
     * Whether the delivery may still write, asked in a later transaction than {@link #contextFor}, with GitLab read in
     * between. It holds the connection until the transaction ends and judges the project as stored now. So a project
     * that was stopped or that left the group meanwhile takes nothing from the read.
     */
    public boolean mayStillWrite(ProcessingContext context, GitLabProjectAdmission.ProjectRead read) {
        var route = GitLabEventPreparation.current().orElse(null);
        return route != null
                && context.workspaceId() == route.workspaceId()
                && routeWrites.holdActive(route)
                && admission.hold(read)
                && projects.findById(context.project().getId())
                        .filter(current -> routeWrites.admitProject(route, current))
                        .isPresent();
    }

    // The three methods below serve handlers that still read the shared repositories. They go with the last one.

    /**
     * Resolves a context for the given repository path and action.
     *
     * @param pathWithNamespace the GitLab project path (e.g., "group/project")
     * @param action            the webhook action string
     * @param eventLabel        a label for log messages (e.g., "issue", "merge request")
     * @return the resolved context, or null without an admitted route or when the repository is not admitted
     */
    public de.tum.cit.aet.hephaestus.work.scm.domain.common.@Nullable ProcessingContext resolve(
            String pathWithNamespace, String action, String eventLabel) {
        String safePath = sanitizeForLog(pathWithNamespace);
        Optional<GitLabEventPreparation.AdmittedRoute> route = GitLabEventPreparation.current();
        if (route.isEmpty()) {
            log.warn("Skipped {} event: reason=noAdmittedRoute, repoName={}", eventLabel, safePath);
            return null;
        }
        Repository repository = repositoryRepository
                .findByNameWithOwnerAndProviderId(pathWithNamespace, route.get().providerId())
                .orElse(null);
        if (repository == null) {
            log.debug("Skipped {} event: reason=repositoryNotFound, repoName={}", eventLabel, safePath);
            return null;
        }
        if (!routeWrites.admitRepository(route.get(), repository)) {
            return null;
        }
        return de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext.forWebhook(
                route.get().workspaceId(), repository, action, IdentityProviderType.GITLAB);
    }

    /**
     * For a write transaction after the one {@link #resolve} ran in, with GitLab read in between: whether the delivery
     * may still write to the repository {@code context} was resolved for, judged on that repository as stored now. The
     * connection is held active until the transaction ends, and only then is the repository loaded and admitted again
     * ({@link GitLabRouteWrites#admitRepository}), so a project the workspace stopped monitoring, or that moved out
     * of the group, meanwhile takes nothing from the read.
     */
    public Optional<GitLabProjectAdmission.ProjectRead> capture(
            de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext context) {
        Long scopeId = context.scopeId();
        Repository repository = context.repository();
        return scopeId != null && repository != null ? admission.capture(scopeId, repository) : Optional.empty();
    }

    public boolean mayStillWrite(
            de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext context,
            GitLabProjectAdmission.ProjectRead read) {
        Repository resolved = context.repository();
        Optional<GitLabEventPreparation.AdmittedRoute> route = GitLabEventPreparation.current();
        if (resolved == null || route.isEmpty()) {
            return false;
        }
        return Objects.equals(context.scopeId(), route.get().workspaceId())
                && routeWrites.holdActive(route.get())
                && admission.hold(read)
                && repositoryRepository
                        .findById(resolved.getId())
                        .filter(current -> routeWrites.admitRepository(route.get(), current))
                        .isPresent();
    }
}
