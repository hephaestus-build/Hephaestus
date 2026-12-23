package de.tum.cit.aet.hephaestus.work.scm.gitlab.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabDescendantGroupResponse;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabGroupResponse;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class GitLabTeamProcessorTest extends BaseUnitTest {

    private static final long PROVIDER_ID = 10L;
    private static final long TEAM_ID = 41L;

    @Mock
    private TeamRepository teams;

    @Mock
    private OrganizationRepository organizations;

    private GitLabTeamProcessor processor;

    @BeforeEach
    void setUp() {
        processor = new GitLabTeamProcessor(teams, organizations);
        lenient().when(teams.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        for (String path : List.of("course/renamed", "course/intro", "renamed/intro")) {
            lenient()
                    .when(organizations.findByLoginIgnoreCaseAndProviderId(path, PROVIDER_ID))
                    .thenReturn(Optional.of(new Organization()));
        }
        lenient().doCallRealMethod().when(teams).findOrCreateForWrite(anyLong(), anyLong(), anyString(), any());
        lenient().doCallRealMethod().when(teams).moveForWrite(any(), anyLong(), anyString(), anyString());
        lenient().doCallRealMethod().when(teams).releaseSlug(anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void shouldStoreAndMoveNoTeamBeforeTheOrganizationOfTheGroupIsStored() {
        Team team = stored(TEAM_ID, "course/intro", "alpha");

        assertThat(processor.process(reported("course/new/alpha"), "course/new", PROVIDER_ID))
                .isNull();
        assertThat(processor.processRoot(
                        new GitLabGroupResponse(
                                "gid://gitlab/Group/" + TEAM_ID,
                                "course/new",
                                "New",
                                null,
                                "https://gitlab.example.com/course/new",
                                null,
                                "private",
                                null),
                        "course/new",
                        PROVIDER_ID))
                .isNull();

        assertThat(team.getOrganization()).isEqualTo("course/intro");
        verify(teams, never()).save(any());
        verify(teams, never()).insertIfAbsent(anyLong(), anyLong(), anyString());
    }

    @Test
    void shouldMoveATeamFromAPathThatNoGroupHasNow() {
        Team team = stored(TEAM_ID, "course/before", "alpha");

        processor.process(reported("course/renamed/alpha"), "course/renamed", PROVIDER_ID);

        assertThat(team.getOrganization()).isEqualTo("course/renamed");
        assertThat(team.getSlug()).isEqualTo("alpha");
    }

    @Test
    void shouldReleaseTheSlugOfAnotherTeamAtThePresentPath() {
        Team team = stored(TEAM_ID, "course/before", "alpha");
        Team other = stored(42L, "course/renamed", "alpha");
        other.setId(7L);
        when(teams.findByOrganizationAndSlugAndProviderId("course/renamed", "alpha", PROVIDER_ID))
                .thenReturn(Optional.of(other));

        processor.process(reported("course/renamed/alpha"), "course/renamed", PROVIDER_ID);

        assertThat(team.getOrganization()).isEqualTo("course/renamed");
        assertThat(other.getSlug()).isEqualTo("RENAMED_7");
        verify(teams).saveAndFlush(other);
    }

    @Test
    void shouldLeaveATeamToTheOtherGroupWhosePathItHas() {
        Team team = stored(TEAM_ID, "course", "intro/alpha");
        when(organizations.findByLoginIgnoreCaseAndProviderId("course", PROVIDER_ID))
                .thenReturn(Optional.of(new Organization()));

        // The other group has another path now too, and no sync has read it yet.
        processor.process(reported("renamed/intro/alpha"), "renamed/intro", PROVIDER_ID);

        assertThat(team.getOrganization()).isEqualTo("course");
    }

    @Test
    void shouldKeepATeamBelowAnotherConnectedGroupThatStillContainsIt() {
        Team team = stored(TEAM_ID, "course", "alpha");

        processor.process(reported("course/intro/alpha"), "course/intro", PROVIDER_ID);

        assertThat(team.getOrganization()).isEqualTo("course");
    }

    private Team stored(long nativeId, String organization, String slug) {
        Team team = new Team();
        team.setNativeId(nativeId);
        team.setProviderId(PROVIDER_ID);
        team.setOrganization(organization);
        team.setSlug(slug);
        lenient().when(teams.findByNativeIdAndProviderId(nativeId, PROVIDER_ID)).thenReturn(Optional.of(team));
        return team;
    }

    private static GitLabDescendantGroupResponse reported(String path) {
        return new GitLabDescendantGroupResponse(
                "gid://gitlab/Group/" + TEAM_ID,
                path,
                "Alpha",
                null,
                "https://gitlab.example.com/" + path,
                "private",
                null);
    }

    @Test
    void rootSlug_usesLastSegment() {
        assertThat(GitLabTeamProcessor.rootSlug("training.fixture.invalid/program/RUN01/Workshop.fixture.invalid"))
                .isEqualTo("Workshop.fixture.invalid");
        assertThat(GitLabTeamProcessor.rootSlug("workshop.fixture.invalid")).isEqualTo("workshop.fixture.invalid");
    }

    @Test
    @DisplayName("rootSlug tolerates null and blank input")
    void rootSlug_handlesEdgeCases() {
        assertThat(GitLabTeamProcessor.rootSlug(null)).isEmpty();
        assertThat(GitLabTeamProcessor.rootSlug("")).isEmpty();
    }

    @Test
    void computeRelativePath_stripsRootPrefix() {
        String root = "training.fixture.invalid/workshop";
        assertThat(GitLabTeamProcessor.computeRelativePath(root + "/alpha", root))
                .isEqualTo("alpha");
        assertThat(GitLabTeamProcessor.computeRelativePath(root + "/group1/alpha", root))
                .isEqualTo("group1/alpha");
    }
}
