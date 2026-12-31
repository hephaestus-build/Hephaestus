package de.tum.cit.aet.hephaestus.work.integrations.gitlab.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabGroupResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore.Kind;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore.Observation;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReadersRead;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

@Tag("unit")
class GitLabProjectProcessorTest {
    private static final ReadersRead UNMONITORED = new ReadersRead(1L, null, 123L, 2L, -1L, Instant.EPOCH);

    @ParameterizedTest
    @CsvSource({"public,METADATA,", "private,PRIVATE,PRIVATE", "internal,PRIVATE,INTERNAL", "unknown,PRIVATE,UNKNOWN"})
    void submitsTheProviderFieldsWithTheOriginalRead(
            String visibility, Kind kind, Repository.@Nullable Visibility expectedVisibility) {
        var store = mock(RepositoryObservationStore.class);
        var processor = new GitLabProjectProcessor(store);
        var project = new GitLabProjectResponse(
                "gid://gitlab/Project/123",
                "course/project",
                "project",
                "https://gitlab.com/course/project",
                "summary",
                visibility,
                true,
                "2024-01-15T10:30:00Z",
                "2024-06-20T14:00:00Z",
                null,
                new GitLabProjectResponse.RepositoryInfo("develop"));

        processor.processGraphQlResponse(project, null, 2L, UNMONITORED);

        var observation = ArgumentCaptor.forClass(Observation.class);
        verify(store).observe(eq(UNMONITORED), observation.capture());
        assertThat(observation.getValue().kind()).isEqualTo(kind);
        assertThat(observation.getValue().visibility()).isEqualTo(expectedVisibility);
        assertThat(observation.getValue().patch())
                .containsEntry("name_with_owner", "course/project")
                .containsEntry("description", "summary")
                .containsEntry("default_branch", "develop")
                .containsEntry("created_at", "2024-01-15T10:30:00Z")
                .containsEntry("pushed_at", "2024-06-20T14:00:00Z")
                .containsEntry("is_archived", true);
    }

    /** A listing of a group can leave the group of a project out. Then nobody knows who owns the project. */
    @ParameterizedTest
    @CsvSource(
            nullValues = "-",
            value = {"true,7,false", "false,-,true", "false,7,-"})
    void saysWhoOwnsTheProject(boolean group, @Nullable Long organization, @Nullable Boolean ownedByPerson) {
        var store = mock(RepositoryObservationStore.class);
        var project = new GitLabProjectResponse(
                "gid://gitlab/Project/123",
                "course/project",
                "project",
                "https://gitlab.com/course/project",
                null,
                "private",
                false,
                null,
                null,
                group ? mock(GitLabGroupResponse.class) : null,
                null);

        new GitLabProjectProcessor(store).processGraphQlResponse(project, organization, 2L, UNMONITORED);

        var observation = ArgumentCaptor.forClass(Observation.class);
        verify(store).observe(eq(UNMONITORED), observation.capture());
        assertThat(Objects.requireNonNull(observation.getValue().patch()).get("owned_by_person"))
                .isEqualTo(ownedByPerson);
    }

    @Test
    void rejectsMissingProjectAndMismatchedProvider() {
        var store = mock(RepositoryObservationStore.class);
        var processor = new GitLabProjectProcessor(store);
        var project = new GitLabProjectResponse(
                "gid://gitlab/Project/123",
                "course/project",
                "project",
                "https://gitlab.com/course/project",
                null,
                "public",
                false,
                null,
                null,
                null,
                null);

        assertThat(processor.processGraphQlResponse(null, null, 3L, UNMONITORED))
                .isNull();
        assertThat(processor.processGraphQlResponse(project, null, 3L, UNMONITORED))
                .isNull();
        verifyNoInteractions(store);
    }
}
