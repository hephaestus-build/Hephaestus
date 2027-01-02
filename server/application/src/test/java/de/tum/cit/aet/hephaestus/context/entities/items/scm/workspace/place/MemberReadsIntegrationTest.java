package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.place;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.place.StoredAccountRepository.Peer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipSearch;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipSearch.Filter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import java.util.List;
import java.util.Objects;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

/**
 * Who counts as a member of a workspace, in the three reads that other rules trust. Each one runs as the application
 * role. A member of another workspace of the organization, and a person who left, are never in the answer.
 */
class MemberReadsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private MembershipSearch search;

    @Autowired
    private StoredAccountRepository accounts;

    private Workspace workspace;
    private ProviderUser owner;
    private ProviderUser member;
    /** The second account of the member, on another server. */
    private ProviderUser second;

    private ProviderUser left;
    private ProviderUser elsewhere;
    /** Another person, whose key in a team is the key of the member. */
    private ProviderUser sameKeyInATeam;

    @BeforeEach
    void twoWorkspaces() {
        owner = persistUserWithAccount("reads-owner");
        workspace = createWorkspace("reads-one", "One", "reads-one", AccountType.ORG, owner);
        connectActivitySource(workspace, ensureGitHubProvider());
        member = persistUserWithAccount("reads-member");
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        second = persistUser("reads-member-second");
        second.setServerId(Objects.requireNonNull(ensureGitLabProvider().getId()));
        second = userRepository.saveAndFlush(second);
        link(accountId(member), second);

        left = persistUserWithAccount("reads-left");
        var ended = ensureMembership(workspace, left, Membership.WorkspaceRole.MEMBER);
        ended.setLeftAt(ended.getJoinedAt());
        workspaceMembershipRepository.saveAndFlush(ended);

        elsewhere = persistUserWithAccount("reads-elsewhere");
        var other = createWorkspace("reads-two", "Two", "reads-two", AccountType.ORG, persistUser("reads-other"));
        ensureMembership(other, elsewhere, Membership.WorkspaceRole.MEMBER);

        sameKeyInATeam = TestUserFactory.createUser(member.getNativeId(), "reads-team", ensureGitHubProvider());
        sameKeyInATeam.setProviderTeamId("team");
        sameKeyInATeam = userRepository.saveAndFlush(sameKeyInATeam);
    }

    @Test
    void shouldFindOnlyTheCurrentMembersOfTheWorkspace() {
        assertThat(found(null)).containsExactlyInAnyOrder(accountId(owner), accountId(member));

        assertThat(found("reads-member")).containsExactly(accountId(member));
        assertThat(found("reads-left")).isEmpty();
        assertThat(found("reads-elsewhere")).isEmpty();
        assertThat(found("reads-team")).isEmpty();
    }

    @Test
    void shouldNameAsPeersOnlyTheCurrentMembersWithEachAccountThatTheyLinked() {
        assertThat(accounts.peers(id(workspace), everybody()))
                .extracting(Peer::getAccountId, Peer::getUserId)
                .containsExactlyInAnyOrder(
                        tuple(accountId(owner), owner.getId()),
                        tuple(accountId(member), member.getId()),
                        tuple(accountId(member), second.getId()));
    }

    @Test
    void shouldGiveTheLinkedAccountsOnlyOfTheCurrentMembers() {
        var everyAccount =
                Stream.of(owner, member, left, elsewhere).map(this::accountId).toArray(Long[]::new);

        assertThat(accounts.linked(id(workspace), everyAccount))
                .containsExactlyInAnyOrder(id(owner), id(member), id(second));
    }

    private List<Long> found(@Nullable String query) {
        return search.findMembers(new Filter(id(workspace), query, null, true), List.of(), PageRequest.of(0, 20))
                .getContent();
    }

    private Long[] everybody() {
        return LongStream.of(id(owner), id(member), id(second), id(left), id(elsewhere), id(sameKeyInATeam))
                .boxed()
                .toArray(Long[]::new);
    }

    private void link(long accountId, ProviderUser user) {
        var identity = new Identity();
        identity.setAccount(accountRepository.findById(accountId).orElseThrow());
        identity.setServerId(user.getServerId());
        identity.setProviderUserKey(user.getNativeId().toString());
        fixtureIdentities.saveAndFlush(identity);
    }

    private static long id(ProviderUser user) {
        return Objects.requireNonNull(user.getId());
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }
}
