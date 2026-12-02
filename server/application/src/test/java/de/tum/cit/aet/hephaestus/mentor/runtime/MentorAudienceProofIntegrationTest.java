package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Each mentor read proves its concrete audience (#4906). A reader outside the audience is refused at capture, so no
 * request opens and no attempt reaches a model. A stamp captured before the reader left the audience fails the recheck
 * that the dispatch fence runs before every model call, so the old admission reaches no provider input either.
 */
class MentorAudienceProofIntegrationTest extends BaseIntegrationTest {
    private static final Audience APP = new Audience(Transport.APP, null, "thread-1", null);

    @Autowired
    private MentorAuthorization authorization;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipService memberships;

    private long account;
    private Workspace home;
    private Workspace other;

    @BeforeEach
    void setUp() {
        account = account("Mentor asker", Account.AppRole.USER);
        home = workspace("home");
        other = workspace("other");
        memberships.createMembership(home, account, WorkspaceRole.MEMBER);
    }

    /** Another workspace: the person is no member there, and a stamp cannot be carried over to it. */
    @Test
    void shouldRefuseAReaderInAnotherWorkspace() {
        ScopeStamp atHome = capture(account, id(home)).orElseThrow();
        long otherGeneration = workspaces.findAuthorityGeneration(id(other)).orElseThrow();
        var carried = new ScopeStamp(
                atHome.accountId(),
                atHome.accountGeneration(),
                atHome.readerEpoch(),
                atHome.consentEpoch(),
                new AuthorityScope.Workspace(id(other), otherGeneration));

        assertThat(capture(account, id(other))).isEmpty();
        assertThat(current(carried)).isFalse();
        assertThat(current(atHome)).isTrue();
    }

    /** A membership that ended: capture refuses, the earlier stamp fails, and a rejoin does not revive it. */
    @Test
    void shouldRefuseAReaderWhoseMembershipIsStale() {
        ScopeStamp before = capture(account, id(home)).orElseThrow();

        memberships.leave(id(home), account);

        assertThat(capture(account, id(home))).isEmpty();
        assertThat(current(before)).isFalse();

        memberships.createMembership(workspaces.findById(id(home)).orElseThrow(), account, WorkspaceRole.MEMBER);
        assertThat(current(before)).as("a rejoin does not revive it").isFalse();
        assertThat(current(capture(account, id(home)).orElseThrow())).isTrue();
    }

    /**
     * A guest: an instance admin opens any active workspace by elevation, without a membership. Elevation is not part
     * of the audience, so it neither captures nor keeps a stamp from an earlier membership.
     */
    @Test
    void shouldRefuseAGuestWhoReachesTheWorkspaceOnlyByElevation() {
        long guest = account("Instance admin", Account.AppRole.APP_ADMIN);
        long former = account("Former member", Account.AppRole.APP_ADMIN);
        memberships.createMembership(home, former, WorkspaceRole.ADMIN);
        ScopeStamp asMember = capture(former, id(home)).orElseThrow();

        memberships.leave(id(home), former);

        assertThat(capture(guest, id(home))).isEmpty();
        assertThat(capture(former, id(home))).isEmpty();
        assertThat(current(asMember)).isFalse();
    }

    /** No local reader policy exists, so a stamp that names an unknown reader set is not current. */
    @Test
    void shouldHoldBackAStampWithAnUnknownReaderSet() {
        ScopeStamp stamp = capture(account, id(home)).orElseThrow();
        var unknown = new ScopeStamp(
                stamp.accountId(), stamp.accountGeneration(), 1, stamp.consentEpoch(), stamp.authority());

        assertThat(stamp.readerEpoch()).isEqualTo(ScopeStamp.NO_READER_POLICY);
        assertThat(current(unknown)).isFalse();
    }

    private Optional<ScopeStamp> capture(long who, long workspace) {
        return inTransaction(() -> authorization.captureApp(who, APP, workspace));
    }

    private boolean current(ScopeStamp stamp) {
        return inTransaction(() -> authorization.isCurrent(stamp, APP));
    }

    private <T> T inTransaction(Supplier<T> work) {
        return Objects.requireNonNull(transactions.execute(status -> work.get()));
    }

    private long account(String name, Account.AppRole role) {
        var created = new Account(name);
        created.setAppRole(role);
        return Objects.requireNonNull(accounts.saveAndFlush(created).getId());
    }

    private Workspace workspace(String name) {
        return workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                name + "-" + UUID.randomUUID().toString().substring(0, 8)));
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }
}
