package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabEventPreparation;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabRouteTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabRouteWrites;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A delivery resolves only on the route admission confirmed, and rechecks, before its second write, the project as
 * stored now against that route. Without an admitted route it resolves nothing and writes nothing.
 */
@Tag("unit")
class GitLabWebhookContextResolverTest {

    private static final long PROJECT_ID = 7L;
    private static final long WORKSPACE_ID = 3L;
    private static final long PROVIDER_ID = 2L;
    private static final String PATH = "course/project";
    private static final GitLabEventPreparation.AdmittedRoute ROUTE = new GitLabEventPreparation.AdmittedRoute(
            1L, WORKSPACE_ID, PROVIDER_ID, 42L, "course", new Event.Connection() {});

    private final GitLabProjectAdmission projectAdmission = mock(GitLabProjectAdmission.class);
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final GitLabRouteWrites routeWrites = mock(GitLabRouteWrites.class);
    private final GitLabWebhookContextResolver resolver =
            new GitLabWebhookContextResolver(projects, routeWrites, projectAdmission);

    private final ProcessingContext resolved = ProcessingContext.forWebhook(WORKSPACE_ID, project(PATH), "update");

    private GitLabProjectAdmission.ProjectRead originalPermit;

    @BeforeEach
    void storeTheProjectAsResolved() {
        originalPermit = GitLabAdmissionTestFixtures.permit(projectAdmission, WORKSPACE_ID, project(PATH), 11L);
        when(projects.findByServerIdAndPathWithNamespace(PROVIDER_ID, PATH)).thenReturn(Optional.of(project(PATH)));
        when(projects.findById(PROJECT_ID)).thenReturn(Optional.of(project(PATH)));
        when(routeWrites.holdActive(ROUTE)).thenReturn(true);
        when(routeWrites.admitProject(eq(ROUTE), any()))
                .thenAnswer(invocation ->
                        PATH.equals(invocation.<Project>getArgument(1).getPathWithNamespace()));
    }

    @Test
    void shouldResolveTheAdmittedRoutesWorkspace() {
        var context = onRoute(() -> resolver.contextFor(PATH, "update", "issue"));

        assertThat(context).isNotNull().map(ProcessingContext::workspaceId).contains(WORKSPACE_ID);
    }

    @Test
    void shouldResolveNothingWithoutAnAdmittedRoute() {
        assertThat(resolver.contextFor(PATH, "update", "issue")).isEmpty();
        assertThat(resolver.mayStillWrite(resolved, originalPermit)).isFalse();
    }

    @Test
    void shouldLetTheDeliveryWriteWhileItsProjectIsStillAdmitted() {
        assertThat(onRoute(() -> resolver.mayStillWrite(resolved, originalPermit)))
                .isTrue();
    }

    @Test
    void shouldNotLetTheDeliveryWriteOnceItsProjectIsGone() {
        when(projects.findById(PROJECT_ID)).thenReturn(Optional.empty());

        assertThat(onRoute(() -> resolver.mayStillWrite(resolved, originalPermit)))
                .isFalse();
    }

    @Test
    void shouldNotLetTheDeliveryWriteOnceItsProjectMovedOutOfTheGroup() {
        when(projects.findById(PROJECT_ID)).thenReturn(Optional.of(project("elsewhere/project")));

        assertThat(onRoute(() -> resolver.mayStillWrite(resolved, originalPermit)))
                .isFalse();
    }

    @Test
    void shouldNotLetTheDeliveryWriteOnceTheConnectionIsNoLongerActive() {
        when(routeWrites.holdActive(ROUTE)).thenReturn(false);

        assertThat(onRoute(() -> resolver.mayStillWrite(resolved, originalPermit)))
                .isFalse();
    }

    private static <T> @Nullable T onRoute(Supplier<@Nullable T> call) {
        AtomicReference<@Nullable T> result = new AtomicReference<>();
        GitLabRouteTestFixtures.handle(ROUTE, Map.of(), null, () -> result.set(call.get()));
        return result.get();
    }

    private static Project project(String path) {
        Project project = new Project();
        project.setId(PROJECT_ID);
        project.setNativeId(70L);
        project.setServerId(PROVIDER_ID);
        project.setPathWithNamespace(path);
        return project;
    }
}
