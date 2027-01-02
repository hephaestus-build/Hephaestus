package de.tum.cit.aet.hephaestus.mentoring.conversations.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.accounts.account.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.mentoring.conversations.metrics.ConversationMetrics;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.Audience;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ConversationAuthorization.Capture;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ConversationAuthorization.OnBusy;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ConversationAuthorization.Recheck;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.Transport;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authority.spi.AuthorityGenerations;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The bounded reads of a held authority guard and what they count. */
@Tag("unit")
class LocalConversationAuthorizationTest {
    private static final long ACCOUNT = 11;
    private static final long WORKSPACE = 21;
    private static final Audience APP = new Audience(Transport.APP, null, "thread-1", null);
    private static final ScopeStamp PERSONAL =
            new ScopeStamp(ACCOUNT, 3, ScopeStamp.NO_READER_POLICY, ScopeStamp.NO_GRANT, new AuthorityScope.Personal());

    private final AccountGenerations accounts = mock(AccountGenerations.class);
    private final AuthorityGenerations workspaces = mock(AuthorityGenerations.class);
    private final Members members = mock(Members.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final LocalConversationAuthorization authorization =
            new LocalConversationAuthorization(accounts, workspaces, members, meters);

    @Test
    void shouldCountARecoveryWhenALaterReadFindsTheGuardFree() {
        when(accounts.holdActive(ACCOUNT)).thenReturn(new Hold.Busy<>()).thenReturn(new Hold.Held<>(3L));

        assertThat(authorization.recheck(PERSONAL, APP)).isEqualTo(Recheck.CURRENT);
        verify(accounts, times(2)).holdActive(ACCOUNT);
        assertThat(count("account", "recovered")).isEqualTo(1);
        assertThat(count("account", "busy")).isZero();
    }

    @Test
    void shouldAnswerBusyAfterEveryReadFindsTheGuardHeld() {
        when(accounts.holdActive(ACCOUNT)).thenReturn(new Hold.Busy<>());

        assertThat(authorization.recheck(PERSONAL, APP)).isEqualTo(Recheck.BUSY);
        verify(accounts, times(LocalConversationAuthorization.READS)).holdActive(ACCOUNT);
        assertThat(count("account", "busy")).isEqualTo(1);
        assertThat(count("account", "recovered")).isZero();
    }

    /** A caller that retries within its own limit failed no work: its busy answer counts as retried, not busy. */
    @Test
    void shouldCountRetriedNotBusyWhenTheCallerTriesAgainWithinItsLimit() {
        when(accounts.holdActive(ACCOUNT)).thenReturn(new Hold.Busy<>());

        assertThat(authorization.recheck(PERSONAL, APP, OnBusy.RETRY)).isEqualTo(Recheck.BUSY);
        assertThat(authorization.captureApp(ACCOUNT, APP, WORKSPACE, OnBusy.RETRY))
                .isEqualTo(new Capture.Busy());
        assertThat(count("account", "retried")).isEqualTo(2);
        assertThat(count("account", "busy")).isZero();

        assertThat(authorization.recheck(PERSONAL, APP, OnBusy.FAIL_WORK)).isEqualTo(Recheck.BUSY);
        assertThat(count("account", "busy")).isEqualTo(1);
    }

    /** A busy guard ends the capture before the next guard: the guards keep their order. */
    @Test
    void shouldAnswerBusyAtCaptureAndReadNoLaterGuard() {
        when(accounts.holdActive(ACCOUNT)).thenReturn(new Hold.Busy<>());

        assertThat(authorization.captureApp(ACCOUNT, APP, WORKSPACE)).isEqualTo(new Capture.Busy());
        verify(workspaces, never()).holdMember(WORKSPACE, ACCOUNT);
    }

    @Test
    void shouldRefuseWithoutRetryingWhenTheGuardIsMissing() {
        when(accounts.holdActive(ACCOUNT)).thenReturn(Hold.missing());

        assertThat(authorization.captureApp(ACCOUNT, APP, null)).isEqualTo(new Capture.Refused());
        assertThat(authorization.recheck(PERSONAL, APP)).isEqualTo(Recheck.STALE);
        verify(accounts, times(2)).holdActive(ACCOUNT);
        assertThat(count("account", "recovered") + count("account", "busy")).isZero();
    }

    @Test
    void shouldReadAHeldMembershipAgainAndCountItApartFromTheWorkspace() {
        when(accounts.holdActive(ACCOUNT)).thenReturn(new Hold.Held<>(3L));
        when(members.tryHold(WORKSPACE, ACCOUNT))
                .thenReturn(WorkspaceLocks.Hold.BUSY, WorkspaceLocks.Hold.ACTIVE)
                .thenReturn(WorkspaceLocks.Hold.INACTIVE)
                .thenReturn(WorkspaceLocks.Hold.BUSY);

        assertThat(authorization.holdMember(ACCOUNT, WORKSPACE, OnBusy.FAIL_WORK))
                .isEqualTo(Recheck.CURRENT);
        assertThat(count("membership", "recovered")).isEqualTo(1);
        assertThat(authorization.holdMember(ACCOUNT, WORKSPACE, OnBusy.FAIL_WORK))
                .isEqualTo(Recheck.STALE);
        assertThat(authorization.holdMember(ACCOUNT, WORKSPACE, OnBusy.FAIL_WORK))
                .isEqualTo(Recheck.BUSY);
        verify(members, times(3 + LocalConversationAuthorization.READS)).tryHold(WORKSPACE, ACCOUNT);
        assertThat(count("membership", "busy")).isEqualTo(1);
        assertThat(count("workspace", "busy")).isZero();
    }

    /** An app stamp never names a grant: one that does is refused. */
    @Test
    void shouldRefuseAnAppStampThatNamesAGrant() {
        assertThat(authorization.recheck(
                        new ScopeStamp(ACCOUNT, 3, ScopeStamp.NO_READER_POLICY, 17, new AuthorityScope.Personal()),
                        APP))
                .isEqualTo(Recheck.STALE);
    }

    private double count(String guard, String outcome) {
        return meters.get(ConversationMetrics.AUTHORITY_BUSY)
                .tag("guard", guard)
                .tag("outcome", outcome)
                .counter()
                .count();
    }
}
