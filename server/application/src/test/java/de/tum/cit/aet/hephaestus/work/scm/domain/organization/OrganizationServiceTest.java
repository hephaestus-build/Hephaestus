package de.tum.cit.aet.hephaestus.work.scm.domain.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class OrganizationServiceTest extends BaseUnitTest {

    private static final long PROVIDER_ID = 1L;
    private static final long GROUP_ID = 42L;

    @Mock
    private OrganizationRepository organizations;

    @Mock
    private TeamRepository teams;

    private OrganizationService service;
    private Organization group;

    @BeforeEach
    void setUp() {
        service = new OrganizationService(organizations, teams);
        lenient().doCallRealMethod().when(teams).moveAllForWrite(anyString(), anyString(), anyLong());
        lenient().doCallRealMethod().when(teams).moveForWrite(any(), anyLong(), anyString(), any());
        lenient().doCallRealMethod().when(teams).releaseSlug(anyLong(), anyLong(), anyString(), anyString());
        group = organization(5L, GROUP_ID, "course/intro");
        lenient()
                .when(organizations.findByNativeIdAndProviderId(GROUP_ID, PROVIDER_ID))
                .thenReturn(Optional.of(group));
    }

    @Test
    void shouldGiveTheTeamsTheNewLoginOfTheirOrganization() {
        Team alpha = team(100L, "course/intro", "alpha");
        when(teams.findAllByOrganizationIgnoreCaseAndProviderId("course/intro", PROVIDER_ID))
                .thenReturn(List.of(alpha));

        service.upsertIdentity(GROUP_ID, "course/renamed", PROVIDER_ID);

        assertThat(group.getLogin()).isEqualTo("course/renamed");
        assertThat(alpha.getOrganization()).isEqualTo("course/renamed");
        assertThat(alpha.getSlug()).isEqualTo("alpha");
    }

    @Test
    void shouldTakeTheLoginAndItsTeamsFromTheOrganizationThatHadItBefore() {
        Organization before = organization(6L, 43L, "course/renamed");
        Team theirs = team(101L, "course/renamed", "alpha");
        when(organizations.findByLoginIgnoreCaseAndProviderId("course/renamed", PROVIDER_ID))
                .thenReturn(Optional.of(before));
        when(teams.findAllByOrganizationIgnoreCaseAndProviderId("course/renamed", PROVIDER_ID))
                .thenReturn(List.of(theirs));

        service.upsertIdentity(GROUP_ID, "course/renamed", PROVIDER_ID);

        assertThat(before.getLogin()).isEqualTo("RENAMED_6");
        assertThat(theirs.getOrganization()).isEqualTo("RENAMED_6");
        assertThat(theirs.getSlug()).isEqualTo("alpha");
        assertThat(group.getLogin()).isEqualTo("course/renamed");
        // The database refuses the login while the other row has it.
        var order = inOrder(organizations);
        order.verify(organizations).saveAndFlush(before);
        order.verify(organizations).insertIfAbsent(GROUP_ID, PROVIDER_ID, "course/renamed");
        order.verify(organizations).saveAndFlush(group);
    }

    @Test
    void shouldReleaseTheSlugThatAnotherTeamHasBelowTheNewLogin() {
        Team alpha = team(100L, "course/intro", "alpha");
        Team left = team(101L, "course/renamed", "alpha");
        left.setId(7L);
        when(teams.findAllByOrganizationIgnoreCaseAndProviderId("course/intro", PROVIDER_ID))
                .thenReturn(List.of(alpha));
        when(teams.findByOrganizationAndSlugAndProviderId("course/renamed", "alpha", PROVIDER_ID))
                .thenReturn(Optional.of(left));

        service.upsertIdentity(GROUP_ID, "course/renamed", PROVIDER_ID);

        assertThat(alpha.getSlug()).isEqualTo("alpha");
        assertThat(left.getSlug()).isEqualTo("RENAMED_7");
        verify(teams).saveAndFlush(left);
    }

    @Test
    void shouldMoveTheTeamsThatStillHaveALoginOfNoOrganization() {
        group.setLogin("course/renamed");
        Team alpha = team(100L, "course/intro", "alpha");
        when(teams.findAllByOrganizationIgnoreCaseAndProviderId("course/intro", PROVIDER_ID))
                .thenReturn(List.of(alpha));

        service.follow(GROUP_ID, "course/intro", "course/renamed", PROVIDER_ID);

        assertThat(alpha.getOrganization()).isEqualTo("course/renamed");
    }

    @Test
    void shouldKeepTheTeamsOfAnotherOrganizationThatHasTheEarlierLoginNow() {
        group.setLogin("course/renamed");
        Team theirs = team(101L, "course/intro", "alpha");
        lenient()
                .when(teams.findAllByOrganizationIgnoreCaseAndProviderId("course/intro", PROVIDER_ID))
                .thenReturn(List.of(theirs));
        when(organizations.findByLoginIgnoreCaseAndProviderId("course/renamed", PROVIDER_ID))
                .thenReturn(Optional.of(group));
        when(organizations.findByLoginIgnoreCaseAndProviderId("course/intro", PROVIDER_ID))
                .thenReturn(Optional.of(organization(6L, 43L, "course/intro")));

        service.follow(GROUP_ID, "course/intro", "course/renamed", PROVIDER_ID);

        assertThat(theirs.getOrganization()).isEqualTo("course/intro");
        assertThat(group.getLogin()).isEqualTo("course/renamed");
    }

    private static Organization organization(long id, long nativeId, String login) {
        Organization organization = new Organization();
        organization.setId(id);
        organization.setNativeId(nativeId);
        organization.setProviderId(PROVIDER_ID);
        organization.setLogin(login);
        return organization;
    }

    private static Team team(long nativeId, String organization, String slug) {
        Team team = new Team();
        team.setNativeId(nativeId);
        team.setProviderId(PROVIDER_ID);
        team.setOrganization(organization);
        team.setSlug(slug);
        return team;
    }
}
