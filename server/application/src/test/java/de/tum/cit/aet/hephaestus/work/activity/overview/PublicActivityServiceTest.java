package de.tum.cit.aet.hephaestus.work.activity.overview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PublicActivityPersonDetailDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PublicActivityWorkDTO;
import de.tum.cit.aet.hephaestus.workspaces.contract.PublicActivity;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.net.URI;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class PublicActivityServiceTest extends BaseUnitTest {
    private static final ActivityPeopleRangeParams RANGE = new ActivityPeopleRangeParams(null, null, null);
    private static final ActivityWorkFilterParams PAGE = new ActivityWorkFilterParams(null, null, null);

    @Mock
    WorkspaceQueries workspaces;

    @Mock
    PublicActivity publicActivity;

    @Mock
    ActivityPeopleService people;

    PublicActivityService service;

    @BeforeEach
    void configureAnOptedInWorkspaceWithConflictingProviders() {
        when(publicActivity.published("public"))
                .thenReturn(Optional.of(new PublicActivity.Published(7L, "Public", true, false)));
        lenient()
                .when(workspaces.scmProviderType(7L))
                .thenThrow(new IllegalStateException("Workspace has multiple active SCM providers."));
        service = new PublicActivityService(workspaces, publicActivity, people);
    }

    @Test
    void shouldKeepTheUniformNotFoundResponseWhenPublicationIsOffAndProvidersConflict() {
        when(publicActivity.published("public")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.page("public", RANGE, Set.of()))
                .isInstanceOfSatisfying(ResponseStatusException.class, unavailable -> {
                    assertThat(unavailable.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(unavailable.getBody().getInstance()).isEqualTo(URI.create("/public/activity"));
                });
    }

    @Test
    void shouldReturnThePersonWhenProvidersConflict() {
        var person = mock(PublicActivityPersonDetailDTO.class);
        when(people.publicPerson(7L, "ada", RANGE, Set.of(), true)).thenReturn(person);
        var result = service.person("public", "ada", RANGE, Set.of());
        assertThat(result.body()).isSameAs(person);
        assertThat(result.allowSearchEngines()).isFalse();
    }

    @Test
    void shouldReturnThePersonsWorkWhenProvidersConflict() {
        CursorPageDTO<PublicActivityWorkDTO> work = CursorPageDTO.empty();
        when(people.publicPersonWork(7L, "ada", RANGE, Set.of(), PAGE, true)).thenReturn(work);
        var result = service.work("public", "ada", RANGE, Set.of(), PAGE);
        assertThat(result.body()).isEqualTo(work);
        assertThat(result.allowSearchEngines()).isFalse();
    }

    @Test
    void shouldStillResolveTheProviderForThePublishedPage() {
        assertThatThrownBy(() -> service.page("public", RANGE, Set.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Workspace has multiple active SCM providers.");
    }
}
