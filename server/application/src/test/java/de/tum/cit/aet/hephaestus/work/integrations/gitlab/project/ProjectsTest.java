package de.tum.cit.aet.hephaestus.work.integrations.gitlab.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabGroupResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.group.Group;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.group.Groups;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectObservationStore.Kind;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectObservationStore.Observation;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReaders.ReadersRead;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

@Tag("unit")
class ProjectsTest {
    private static final ReadersRead UNMONITORED = new ReadersRead(1L, null, 123L, 2L, -1L, Instant.EPOCH);
    private static final GitLabGroupResponse GROUP = new GitLabGroupResponse(
            "gid://gitlab/Group/42", "course", "Course", null, "https://gitlab.com/course", null, "private", null);

    private final ProjectObservationStore store = mock(ProjectObservationStore.class);
    private final Groups groups = mock(Groups.class);
    private final Projects projects = new Projects(store, groups);

    @ParameterizedTest
    @CsvSource({"public,METADATA,", "private,PRIVATE,PRIVATE", "internal,PRIVATE,INTERNAL", "unknown,PRIVATE,UNKNOWN"})
    void shouldStoreWhatGitLabSaysAboutTheProject(
            String visibility, Kind kind, @Nullable ProjectVisibility expectedVisibility) {
        projects.store(project(visibility, null), 2L, UNMONITORED);

        var observation = observed();
        assertThat(observation.kind()).isEqualTo(kind);
        assertThat(observation.visibility()).isEqualTo(expectedVisibility);
        assertThat(observation.patch())
                .containsEntry("path_with_namespace", "course/project")
                .containsEntry("description", "summary")
                .containsEntry("default_branch", "develop")
                .containsEntry("created_at", "2024-01-15T10:30:00Z")
                .containsEntry("updated_at", "2024-06-20T14:00:00Z")
                .containsEntry("archived", true);
    }

    @Test
    void shouldStoreTheProjectBelowTheGroupThatHoldsIt() {
        knowTheGroup();

        projects.storeListed(project("private", GROUP), 2L, 7L, UNMONITORED);

        assertThat(patch()).containsEntry("group_id", 8L).containsEntry("owned_by_person", false);
    }

    @Test
    void shouldStoreAPersonAsTheOwnerWhenGitLabNamesNoGroupForTheProject() {
        projects.store(project("private", null), 2L, UNMONITORED);

        assertThat(patch()).containsEntry("group_id", null).containsEntry("owned_by_person", true);
    }

    @Test
    void shouldChangeNoOwnerWhenAListLeavesTheGroupOut() {
        projects.storeListed(project("private", null), 2L, null, UNMONITORED);

        assertThat(patch()).doesNotContainKeys("group_id", "owned_by_person");
    }

    @Test
    void shouldStoreTheListedGroupAsTheHolderOfItsOwnProjects() {
        projects.storeListed(project("private", null), 2L, 7L, UNMONITORED);

        assertThat(patch()).containsEntry("group_id", 7L).containsEntry("owned_by_person", false);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStoreNothingWhenTheAnswerCannotBelongToTheRead(boolean missing) {
        assertThat(projects.store(missing ? null : project("public", null), missing ? 2L : 3L, UNMONITORED))
                .isNull();
        verifyNoInteractions(store);
    }

    @Test
    void shouldStoreNothingWhenTheGroupOfTheProjectIsUnreadable() {
        var unreadable = new GitLabGroupResponse("gid://gitlab/Group/42", null, null, null, null, null, null, null);

        assertThat(projects.store(project("private", unreadable), 2L, UNMONITORED))
                .isNull();
        verifyNoInteractions(store, groups);
    }

    private void knowTheGroup() {
        var group = new Group();
        group.setId(8L);
        lenient().when(groups.store(eq(2L), any())).thenReturn(group);
    }

    private static GitLabProjectResponse project(String visibility, @Nullable GitLabGroupResponse group) {
        return new GitLabProjectResponse(
                "gid://gitlab/Project/123",
                "course/project",
                "project",
                "https://gitlab.com/course/project",
                "summary",
                visibility,
                true,
                "2024-01-15T10:30:00Z",
                "2024-06-20T14:00:00Z",
                group,
                new GitLabProjectResponse.RepositoryInfo("develop"));
    }

    private Map<String, @Nullable Object> patch() {
        return Objects.requireNonNull(observed().patch());
    }

    private Observation observed() {
        var observation = ArgumentCaptor.forClass(Observation.class);
        verify(store).observe(eq(UNMONITORED), observation.capture());
        return observation.getValue();
    }
}
