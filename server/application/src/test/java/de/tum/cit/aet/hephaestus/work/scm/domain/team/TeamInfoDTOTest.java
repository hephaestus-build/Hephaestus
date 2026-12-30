package de.tum.cit.aet.hephaestus.work.scm.domain.team;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubManifest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabManifest;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamInheritedMember;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A team's count on the wire counts only the members it lists, so no unnamed person comes back by subtraction. */
class TeamInfoDTOTest extends BaseUnitTest {

    private static final long HIDDEN = 3L;

    @Test
    void shouldCountOnlyTheListedMembersWhenOneIsHiddenAndOneIsABot() {
        var team = new Team();
        team.setId(1L);
        team.setProviderId(1L);
        team.setName("Core");
        team.setNativeId(88L);
        team.setSlug("core");
        team.setParentId(5L);
        var org = new Organization();
        org.setLogin("atlas");
        team.setOrganization(org);
        var page = Mockito.mock(ScmReferences.Page.class);
        var origin = ProviderReference.Origin.connection(10L, IntegrationKind.GITHUB, "https://github.com");
        Mockito.when(page.sources())
                .thenReturn(Map.of(
                        1L,
                        new ScmReferences.Source(
                                10L, IntegrationKind.GITHUB, origin, "https://github.com", new GitHubManifest())));
        member(team, 1L, User.Type.USER);
        member(team, 2L, User.Type.USER);
        member(team, HIDDEN, User.Type.USER);
        member(team, 4L, User.Type.BOT);

        JsonNode sent = new JsonMapper()
                .valueToTree(TeamInfoDTO.fromTeamWithScopeSettings(
                        team, false, Set.of(), new TeamInfoDTO.Scope(Set.of(), Set.of(), Set.of(HIDDEN)), page));

        assertThat(sent.path("kind").asString()).isEqualTo("GITHUB_CHILD_TEAM");
        assertThat(sent.path("membershipUrl").asString()).isEqualTo("https://github.com/orgs/atlas/teams/core/members");
        assertThat(sent.path("roster").size()).isEqualTo(2);
        for (var member : sent.path("roster")) {
            assertThat(member.path("nativeRole").isNull()
                            || member.path("nativeRole").isMissingNode())
                    .isTrue();
            assertThat(member.path("origin").isNull() || member.path("origin").isMissingNode())
                    .isTrue();
        }
        assertThat(sent.path("members").size()).isEqualTo(2);
        assertThat(sent.path("membershipCount").asInt()).isEqualTo(2);
    }

    @Test
    void shouldLeaveLegacyRolesUnknownWhenTheConnectedGroupIsItselfASubgroup() {
        var group = new Organization();
        group.setNativeId(5L);
        group.setLogin("studio/mobile");
        var team = new Team();
        team.setId(8L);
        team.setNativeId(5L);
        team.setProviderId(1L);
        team.setOrganization(group);
        team.setSlug("mobile");
        team.setName("Mobile");
        member(team, 1L, User.Type.USER);
        member(team, 2L, User.Type.USER);
        team.getMemberships().iterator().next().setRole(TeamMembership.Role.MAINTAINER);
        var page = Mockito.mock(ScmReferences.Page.class);
        var origin = ProviderReference.Origin.connection(20L, IntegrationKind.GITLAB, "https://git.example");
        Mockito.when(page.sources())
                .thenReturn(Map.of(
                        1L,
                        new ScmReferences.Source(
                                20L, IntegrationKind.GITLAB, origin, "https://git.example", new GitLabManifest())));

        var node = TeamInfoDTO.fromTeamWithScopeSettings(
                team, false, Set.of(), new TeamInfoDTO.Scope(Set.of(), Set.of(), Set.of()), page);

        assertThat(node.kind()).isEqualTo("GITLAB_SUBGROUP");
        assertThat(node.path()).isEqualTo("studio/mobile");
        assertThat(node.roster()).hasSize(2).allSatisfy(member -> {
            assertThat(member.nativeRole()).isNull();
            assertThat(member.origin()).isNull();
        });
        var direct = team.getMemberships().iterator().next();
        direct.setNativeRole("GUEST");
        direct.setMembershipOrigin("DIRECT");
        var inherited = Mockito.mock(TeamInheritedMember.class);
        Mockito.when(inherited.getUser()).thenReturn(direct.getUser());
        Mockito.when(inherited.getNativeRole()).thenReturn("MAINTAINER");
        team.getInheritedMembers().add(inherited);
        var effective = TeamInfoDTO.fromTeamWithScopeSettings(
                team, false, Set.of(), new TeamInfoDTO.Scope(Set.of(), Set.of(), Set.of()), page);
        assertThat(effective.roster()).hasSize(2).anySatisfy(entry -> {
            assertThat(entry.nativeRole()).isEqualTo("MAINTAINER");
            assertThat(entry.origin()).isEqualTo("INHERITED");
        });
        assertThat(direct.getNativeRole()).isEqualTo("GUEST");
    }

    private static void member(Team team, long id, User.Type type) {
        var user = new User();
        user.setId(id);
        user.setNativeId(id + 100);
        user.setProviderId(1L);
        user.setLogin("user-" + id);
        user.setType(type);
        team.addMembership(new TeamMembership(team, user, TeamMembership.Role.MEMBER));
    }
}
