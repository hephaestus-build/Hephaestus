package de.tum.cit.aet.hephaestus.mentor.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization.Capture;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization.OnBusy;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization.Recheck;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.mentor.spi.VerifiedActor;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.AuthorityGenerations;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.BindingGenerations;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.PersonalContextGrants;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The bounded reads of a held guard, and what they count, and the Slack personal context grant on the capture and
 * recheck side (the grant cases of BL-SLACK-INTAKE, numbered as there). The database cases, with a row lock on a
 * separate transaction, are in {@link LocalMentorAuthorizationIntegrationTest} and
 * {@link LocalMentorAuthorizationSlackIntegrationTest}.
 */
@Tag("unit")
class LocalMentorAuthorizationTest {
    private static final long ACCOUNT = 11;
    private static final long WORKSPACE = 21;
    private static final Audience APP = new Audience(Transport.APP, null, "thread-1", null);
    private static final ScopeStamp PERSONAL =
            new ScopeStamp(ACCOUNT, 3, ScopeStamp.NO_READER_POLICY, ScopeStamp.NO_GRANT, new AuthorityScope.Personal());

    private static final long CONNECTION = 31;
    private static final long PROVIDER = 41;
    private static final long BINDING_GENERATION = 5;
    private static final String TEAM = "T1";
    private static final String SLACK_USER = "U1";
    private static final Audience DM = new Audience(Transport.SLACK, CONNECTION, "D1", null);
    private static final Audience CHANNEL = new Audience(Transport.SLACK, CONNECTION, "C1", null);
    private static final Binding BINDING = new Binding(WORKSPACE, CONNECTION, TEAM);
    private static final VerifiedActor ACTOR = new VerifiedActor(SLACK_USER, ACCOUNT);

    private final AccountGenerations accounts = mock(AccountGenerations.class);
    private final AuthorityGenerations workspaces = mock(AuthorityGenerations.class);
    private final BindingGenerations bindings = mock(BindingGenerations.class);
    private final PersonalContextGrants grants = mock(PersonalContextGrants.class);
    private final GitProviderRegistry providers = mock(GitProviderRegistry.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final LocalMentorAuthorization authorization =
            new LocalMentorAuthorization(accounts, workspaces, bindings, grants, providers, meters);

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
        verify(accounts, times(LocalMentorAuthorization.READS)).holdActive(ACCOUNT);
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

    /** Cases 1 and 21: an active grant in a DM puts its generation in the stamp, read last, after the binding. */
    @Test
    void shouldPutTheGrantGenerationInTheConsentEpochOfADirectMessage() {
        slackGuardsHold();
        when(grants.holdActive(ACCOUNT, WORKSPACE, CONNECTION, TEAM, SLACK_USER))
                .thenReturn(new Hold.Held<>(17L));

        ScopeStamp stamp = stamp(authorization.captureSlack(ACTOR, BINDING, DM));

        assertThat(stamp.consentEpoch()).isEqualTo(17);
        assertThat(stamp.authority())
                .isEqualTo(new AuthorityScope.Slack(WORKSPACE, CONNECTION, BINDING_GENERATION, SLACK_USER));
        var order = inOrder(accounts, workspaces, bindings, grants);
        order.verify(accounts).holdLinked(ACCOUNT, PROVIDER, SLACK_USER, TEAM);
        order.verify(workspaces).holdMember(WORKSPACE, ACCOUNT);
        order.verify(bindings).holdActive(WORKSPACE, CONNECTION);
        order.verify(grants).holdActive(ACCOUNT, WORKSPACE, CONNECTION, TEAM, SLACK_USER);
    }

    /** Case 22: without a grant the request opens on the default closed list, not refused. */
    @Test
    void shouldAdmitOnTheDefaultListWithoutAGrant() {
        slackGuardsHold();
        when(grants.holdActive(ACCOUNT, WORKSPACE, CONNECTION, TEAM, SLACK_USER))
                .thenReturn(Hold.missing());

        assertThat(stamp(authorization.captureSlack(ACTOR, BINDING, DM)).consentEpoch())
                .isEqualTo(ScopeStamp.NO_GRANT);
    }

    /** ADR 0161 decision 7: a channel never receives a personal grant, so capture does not read one there. */
    @Test
    void shouldReadNoGrantOutsideADirectMessage() {
        slackGuardsHold();
        when(grants.holdActive(ACCOUNT, WORKSPACE, CONNECTION, TEAM, SLACK_USER))
                .thenReturn(new Hold.Held<>(17L));

        assertThat(stamp(authorization.captureSlack(ACTOR, BINDING, CHANNEL)).consentEpoch())
                .isEqualTo(ScopeStamp.NO_GRANT);
        verify(grants, never()).holdActive(anyLong(), anyLong(), anyLong(), anyString(), anyString());
    }

    /** Case 8 at capture: a revocation that holds the grant makes the capture busy, never a stamp without it. */
    @Test
    void shouldAnswerBusyAtCaptureWhileARevocationHoldsTheGrant() {
        slackGuardsHold();
        when(grants.holdActive(ACCOUNT, WORKSPACE, CONNECTION, TEAM, SLACK_USER))
                .thenReturn(new Hold.Busy<>());

        assertThat(authorization.captureSlack(ACTOR, BINDING, DM)).isEqualTo(new Capture.Busy());
        verify(grants, times(LocalMentorAuthorization.READS))
                .holdActive(ACCOUNT, WORKSPACE, CONNECTION, TEAM, SLACK_USER);
        assertThat(count("grant", "busy")).isEqualTo(1);
    }

    /** Case 7 on the recheck side: the grant at the stamped generation keeps the stamp current, read last. */
    @Test
    void shouldKeepAStampCurrentWhileItsGrantHoldsAtTheSameGeneration() {
        slackGuardsHold();
        when(grants.holdActive(ACCOUNT, WORKSPACE, CONNECTION, TEAM, SLACK_USER))
                .thenReturn(new Hold.Held<>(17L));

        assertThat(authorization.recheck(granted(17), DM)).isEqualTo(Recheck.CURRENT);
        var order = inOrder(accounts, workspaces, bindings, grants);
        order.verify(accounts).holdActive(ACCOUNT);
        order.verify(workspaces).holdMember(WORKSPACE, ACCOUNT);
        order.verify(bindings).holdActive(WORKSPACE, CONNECTION);
        order.verify(grants).holdActive(ACCOUNT, WORKSPACE, CONNECTION, TEAM, SLACK_USER);
    }

    /** Case 6: a revoked grant ends the grant, not the request. */
    @Test
    void shouldEndTheGrantNotTheRequestWhenTheGrantIsRevoked() {
        slackGuardsHold();
        when(grants.holdActive(ACCOUNT, WORKSPACE, CONNECTION, TEAM, SLACK_USER))
                .thenReturn(Hold.missing());

        assertThat(authorization.recheck(granted(17), DM)).isEqualTo(Recheck.GRANT_ENDED);
    }

    /** Case 9: a grant given again has a higher generation; the old stamp's grant ended, and a new capture has it. */
    @Test
    void shouldEndTheOldGrantAndStampTheNewGenerationAfterAGrantAgain() {
        slackGuardsHold();
        when(grants.holdActive(ACCOUNT, WORKSPACE, CONNECTION, TEAM, SLACK_USER))
                .thenReturn(new Hold.Held<>(23L));

        assertThat(authorization.recheck(granted(17), DM)).isEqualTo(Recheck.GRANT_ENDED);
        assertThat(stamp(authorization.captureSlack(ACTOR, BINDING, DM)).consentEpoch())
                .isEqualTo(23);
    }

    /** Case 8 on the recheck side: an uncommitted revocation answers busy, never the old generation. */
    @Test
    void shouldAnswerBusyAtRecheckWhileARevocationHoldsTheGrant() {
        slackGuardsHold();
        when(grants.holdActive(ACCOUNT, WORKSPACE, CONNECTION, TEAM, SLACK_USER))
                .thenReturn(new Hold.Busy<>());

        assertThat(authorization.recheck(granted(17), DM)).isEqualTo(Recheck.BUSY);
        assertThat(count("grant", "busy")).isEqualTo(1);
    }

    /**
     * Case 14: a leaver is refused by the membership guard before the grant is read. After a rejoin, the grant stays
     * revoked, so the new request opens on the default list.
     */
    @Test
    void shouldRefuseALeaverBeforeTheGrantAndOpenTheDefaultListAfterARejoin() {
        slackGuardsHold();
        when(workspaces.holdMember(WORKSPACE, ACCOUNT)).thenReturn(Hold.missing());

        assertThat(authorization.recheck(granted(17), DM)).isEqualTo(Recheck.STALE);
        assertThat(authorization.captureSlack(ACTOR, BINDING, DM)).isEqualTo(new Capture.Refused());
        verify(grants, never()).holdActive(anyLong(), anyLong(), anyLong(), anyString(), anyString());

        when(workspaces.holdMember(WORKSPACE, ACCOUNT)).thenReturn(new Hold.Held<>(9L));
        when(grants.holdActive(ACCOUNT, WORKSPACE, CONNECTION, TEAM, SLACK_USER))
                .thenReturn(Hold.missing());
        assertThat(stamp(authorization.captureSlack(ACTOR, BINDING, DM)).consentEpoch())
                .isEqualTo(ScopeStamp.NO_GRANT);
    }

    /**
     * Case 15: an unlink raises the account generation, so the stamp is stale before the grant is read. After a relink,
     * the grant stays revoked, so the new request opens on the default list.
     */
    @Test
    void shouldRefuseAnUnlinkedAskerBeforeTheGrantAndOpenTheDefaultListAfterARelink() {
        slackGuardsHold();
        when(accounts.holdActive(ACCOUNT)).thenReturn(new Hold.Held<>(4L));

        assertThat(authorization.recheck(granted(17), DM)).isEqualTo(Recheck.STALE);
        verify(grants, never()).holdActive(anyLong(), anyLong(), anyLong(), anyString(), anyString());

        when(accounts.holdLinked(ACCOUNT, PROVIDER, SLACK_USER, TEAM)).thenReturn(new Hold.Held<>(4L));
        when(grants.holdActive(ACCOUNT, WORKSPACE, CONNECTION, TEAM, SLACK_USER))
                .thenReturn(Hold.missing());
        ScopeStamp relinked = stamp(authorization.captureSlack(ACTOR, BINDING, DM));
        assertThat(relinked.accountGeneration()).isEqualTo(4);
        assertThat(relinked.consentEpoch()).isEqualTo(ScopeStamp.NO_GRANT);
    }

    /** A stamp without a grant reads none, and a stale binding refuses before the grant is read. */
    @Test
    void shouldReadTheGrantOnlyForAStampThatNamesOneAndOnlyAfterTheBindingHolds() {
        slackGuardsHold();

        assertThat(authorization.recheck(granted(ScopeStamp.NO_GRANT), DM)).isEqualTo(Recheck.CURRENT);
        when(bindings.holdActive(WORKSPACE, CONNECTION))
                .thenReturn(new Hold.Held<>(new BindingGenerations.ActiveBinding(TEAM, BINDING_GENERATION + 1)));
        assertThat(authorization.recheck(granted(17), DM)).isEqualTo(Recheck.STALE);
        verify(grants, never()).holdActive(anyLong(), anyLong(), anyLong(), anyString(), anyString());
    }

    /** An app stamp never names a grant: one that does is refused. */
    @Test
    void shouldRefuseAnAppStampThatNamesAGrant() {
        when(accounts.holdActive(ACCOUNT)).thenReturn(new Hold.Held<>(3L));

        assertThat(authorization.recheck(
                        new ScopeStamp(ACCOUNT, 3, ScopeStamp.NO_READER_POLICY, 17, new AuthorityScope.Personal()),
                        APP))
                .isEqualTo(Recheck.STALE);
    }

    /** Every Slack guard but the grant holds, at the generations of {@link #granted}. */
    private void slackGuardsHold() {
        when(providers.findProviderId(eq("SLACK"), anyString())).thenReturn(Optional.of(PROVIDER));
        when(accounts.holdLinked(ACCOUNT, PROVIDER, SLACK_USER, TEAM)).thenReturn(new Hold.Held<>(3L));
        when(accounts.holdActive(ACCOUNT)).thenReturn(new Hold.Held<>(3L));
        when(workspaces.holdMember(WORKSPACE, ACCOUNT)).thenReturn(new Hold.Held<>(9L));
        when(bindings.holdActive(WORKSPACE, CONNECTION))
                .thenReturn(new Hold.Held<>(new BindingGenerations.ActiveBinding(TEAM, BINDING_GENERATION)));
    }

    private static ScopeStamp granted(long consentEpoch) {
        return new ScopeStamp(
                ACCOUNT,
                3,
                ScopeStamp.NO_READER_POLICY,
                consentEpoch,
                new AuthorityScope.Slack(WORKSPACE, CONNECTION, BINDING_GENERATION, SLACK_USER));
    }

    private static ScopeStamp stamp(Capture capture) {
        return capture.stamped().orElseThrow(() -> new AssertionError("not stamped: " + capture));
    }

    private double count(String guard, String outcome) {
        return meters.get(MentorMetrics.AUTHORITY_BUSY)
                .tag("guard", guard)
                .tag("outcome", outcome)
                .counter()
                .count();
    }
}
