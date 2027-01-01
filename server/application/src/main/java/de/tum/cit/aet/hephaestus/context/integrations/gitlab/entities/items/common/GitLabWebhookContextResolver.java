package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabEventPreparation;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabRouteWrites;
import java.util.Optional;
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

    private final ProjectRepository projects;
    private final GitLabRouteWrites routeWrites;
    private final GitLabProjectAdmission admission;

    GitLabWebhookContextResolver(
            ProjectRepository projects, GitLabRouteWrites routeWrites, GitLabProjectAdmission admission) {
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
        Project project = projects.findByServerIdAndPathWithNamespace(route.serverId(), pathWithNamespace)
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
}
