package de.tum.cit.aet.hephaestus.work.integrations.gitlab.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabDescendantGroupResponse;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;

class GitLabTeamProcessorTest extends BaseUnitTest {

    private static final long PROVIDER_ID = 10L;
    private static final long TEAM_ID = 41L;

    @Mock
    private TeamRepository teams;

    private GitLabTeamProcessor processor;

    @BeforeEach
    void setUp() {
        processor = new GitLabTeamProcessor(teams);
        lenient().when(teams.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().doCallRealMethod().when(teams).findOrCreateForWrite(anyLong(), any(), any());
    }

    @Test
    void shouldGiveATeamItsPresentLabelWhenItsGroupWasRenamed() {
        Organization course = organization(1L, "course/renamed");
        Team team = stored(TEAM_ID, course, "former");

        processor.process(reported("course/renamed/alpha"), course, null);

        assertThat(team.getOrganization()).isSameAs(course);
        assertThat(team.getSlug()).isEqualTo("alpha");
    }

    @Test
    void shouldReleaseTheSlugThatAnotherTeamOfTheOrganizationStillHas() {
        Organization course = organization(1L, "course");
        Team team = stored(TEAM_ID, course, "beta");
        Team other = stored(42L, course, "alpha");
        other.setId(7L);
        when(teams.findByOrganizationIdAndSlugAndProviderId(1L, "alpha", PROVIDER_ID))
                .thenReturn(Optional.of(other));

        processor.process(reported("course/alpha"), course, null);

        assertThat(team.getSlug()).isEqualTo("alpha");
        assertThat(other.getSlug()).isEqualTo("RENAMED_7");
        verify(teams).saveAndFlush(other);
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "null",
            value = {"null,2,intro/alpha", "3,2,intro/alpha", "2,1,alpha"})
    void shouldMoveATeamOnlyFromTheOrganizationThatItLeft(
            @Nullable Long left, long expectedOrganization, String expectedSlug) {
        Team team = stored(TEAM_ID, organization(2L, "course"), "former");

        processor.process(reported("course/intro/alpha"), organization(1L, "course/intro"), left);

        assertThat(Objects.requireNonNull(team.getOrganization()).getId()).isEqualTo(expectedOrganization);
        assertThat(team.getSlug()).isEqualTo(expectedSlug);
    }

    @Test
    void shouldGiveATeamThatNoOrganizationHoldsToTheOneThatListsIt() {
        Organization course = organization(1L, "course");
        Team team = stored(TEAM_ID, null, "former");
        team.setOrganizationMissingSince(Instant.now());

        processor.process(reported("course/alpha"), course, null);

        assertThat(team.getOrganization()).isSameAs(course);
        assertThat(team.getOrganizationMissingSince()).isNull();
        assertThat(team.getSlug()).isEqualTo("alpha");
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "null",
            value = {"course/alpha,7", "course,null"})
    void shouldForgetTheParentOnlyOfATopLevelGroupWhenGitLabNamesNone(String path, @Nullable Long expectedParent) {
        Organization course = organization(1L, "course");
        Team team = stored(TEAM_ID, course, "alpha");
        team.setParentId(7L);

        processor.process(reported(path), course, null);

        assertThat(team.getParentId()).isEqualTo(expectedParent);
    }

    /** A path that does not lie in the stored group says that one of the two is out of date, not what the label is. */
    @Test
    void shouldKeepTheLabelWhenThePathLiesOutsideTheStoredGroup() {
        Organization course = organization(1L, "course/former");
        Team team = stored(TEAM_ID, course, "alpha");

        processor.process(reported("course/renamed/beta"), course, null);

        assertThat(team.getSlug()).isEqualTo("alpha");
    }

    private static Organization organization(long id, String login) {
        Organization organization = new Organization();
        organization.setId(id);
        organization.setProviderId(PROVIDER_ID);
        organization.setLogin(login);
        return organization;
    }

    private Team stored(long nativeId, @Nullable Organization organization, String slug) {
        Team team = new Team();
        team.setNativeId(nativeId);
        team.setProviderId(PROVIDER_ID);
        if (organization != null) team.setOrganization(organization);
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

    @ParameterizedTest
    @CsvSource(
            nullValues = "null",
            value = {
                "workshop,workshop,workshop",
                "program/workshop,program/workshop,workshop",
                "program/Workshop,program/workshop/alpha,alpha",
                "program/workshop,program/workshop/group1/alpha,group1/alpha",
                "program/workshop,program/workshop-2,null"
            })
    void shouldLabelATeamByItsPathInTheGroup(String groupPath, String fullPath, @Nullable String label) {
        assertThat(GitLabTeamProcessor.slugIn(groupPath, fullPath)).isEqualTo(label);
    }
}
