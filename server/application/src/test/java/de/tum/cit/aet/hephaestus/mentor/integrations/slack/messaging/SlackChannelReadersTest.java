package de.tum.cit.aet.hephaestus.mentor.integrations.slack.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery.IdentityView;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageUse;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackThreadRepository.SettledCandidateRow;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.events.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.messaging.SlackMessageService.ChannelAccess;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.messaging.SlackMessageService.MemberPage;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

class SlackChannelReadersTest extends BaseUnitTest {
    private static final UUID EPOCH = UUID.randomUUID();
    private static final MessageGrant GRANT = new MessageGrant(7, 42, "T1", 1, ConnectionPurpose.WORK, "BOT");
    private static final MessageTeam TEAM =
            new MessageTeam(7, "T1", "BOT", new ConnectionFencingToken(42, IntegrationKind.SLACK, 1, 2), null);
    private final MessageTeams teams = mock(MessageTeams.class);
    private final MessageRequests requests = mock(MessageRequests.class);
    private final SlackThreadRepository threads = mock(SlackThreadRepository.class);
    private final GitProviderRegistry providers = mock(GitProviderRegistry.class);
    private final AccountIdentityQuery identities = mock(AccountIdentityQuery.class);
    private final AccountMembershipQuery memberships = mock(AccountMembershipQuery.class);
    private final SlackParticipantConsentGate consent = mock(SlackParticipantConsentGate.class);
    private final SlackMessageService slack = mock(SlackMessageService.class);
    private final SlackChannelReaders readers = new SlackChannelReaders(
            teams,
            requests,
            threads,
            providers,
            identities,
            memberships,
            consent,
            slack,
            TransactionOperations.withoutTransaction());

    private final SettledCandidateRow first = mock(SettledCandidateRow.class);

    @BeforeEach
    void prepareThread() {
        var row = first;
        lenient().when(row.getConsentId()).thenReturn(EPOCH);
        lenient().when(row.getIngestAfter()).thenReturn(Instant.EPOCH);
        lenient().when(memberships.isActiveMember(7L, 9L)).thenReturn(true);
        lenient().when(row.getWorkspaceId()).thenReturn(7L);
        lenient().when(row.getSlackChannelId()).thenReturn("C1");
        lenient().when(row.getThreadId()).thenReturn(8L);
        lenient().when(row.getSlackTeamId()).thenReturn("T1");
        lenient().when(row.getParticipantAccountIds()).thenReturn(new long[] {9});
        lenient().when(row.getConnectionId()).thenReturn(42L);
        lenient().when(teams.findUse(7L, 42L)).thenReturn(new MessageUse(TEAM, false));
        lenient().when(threads.findConsentedCandidates(eq(7L), anyCollection())).thenReturn(List.of(row));
        lenient()
                .when(requests.findWithBot(7L, 42L, "T1", ConnectionPurpose.WORK))
                .thenReturn(Optional.of(GRANT));
        lenient().when(providers.findProviderId("SLACK", "https://slack.com")).thenReturn(Optional.of(3L));
        lenient().when(identities.activeLinksForAccount(9L)).thenReturn(List.of(new IdentityView(1L, 3L, "U1", "T1")));
        lenient().when(identities.resolveActiveAccountId(3L, "U1", "T1")).thenReturn(Optional.of(9L));
        lenient().when(consent.ingestionAllowed(7L, "T1", "U1")).thenReturn(true);
    }

    private static SettledCandidateRow candidate(long thread, String channel) {
        var row = mock(SettledCandidateRow.class);
        when(row.getConsentId()).thenReturn(EPOCH);
        when(row.getIngestAfter()).thenReturn(Instant.EPOCH);
        when(row.getWorkspaceId()).thenReturn(7L);
        when(row.getSlackChannelId()).thenReturn(channel);
        when(row.getThreadId()).thenReturn(thread);
        when(row.getSlackTeamId()).thenReturn("T1");
        when(row.getParticipantAccountIds()).thenReturn(new long[] {9});
        when(row.getConnectionId()).thenReturn(42L);
        return row;
    }

    @Test
    void shouldReadEveryPublicChannelAndLimitPrivateMembershipPagesAcrossTheBatch() {
        var rows = new ArrayList<SettledCandidateRow>();
        var ids = new ArrayList<Long>();
        var publicThreads = new ArrayList<Long>();
        for (long id = 1; id <= 23; id++) {
            String channel = "C" + id;
            ids.add(id);
            rows.add(candidate(id, channel));
            boolean isPublic = id > 11;
            if (isPublic) publicThreads.add(id);
            when(slack.channelAccess(GRANT, channel, "U1"))
                    .thenReturn(isPublic ? ChannelAccess.PUBLIC : ChannelAccess.PRIVATE);
        }
        when(threads.findConsentedCandidates(eq(7L), anyCollection())).thenReturn(rows);
        when(slack.memberPageOnce(eq(GRANT), anyString(), isNull(), eq(200)))
                .thenReturn(new MemberPage(List.of("U1"), null));
        var page = readers.checkBatch(7, 9, ids).orElseThrow();
        assertThat(page.recheck().keySet()).containsAll(publicThreads).hasSize(22);
        verify(slack, times(10)).memberPageOnce(eq(GRANT), anyString(), isNull(), eq(200));
    }

    @Test
    void shouldCheckMembershipOncePerChannelButRecheckParticipationPerThread() {
        var row = candidate(10L, "C1");
        when(threads.findConsentedCandidates(eq(7L), anyCollection())).thenReturn(List.of(first, row));
        when(slack.channelAccess(GRANT, "C1", "U1")).thenReturn(ChannelAccess.PRIVATE);
        when(slack.memberPageOnce(GRANT, "C1", null, 200)).thenReturn(new MemberPage(List.of("U1"), null));
        var page = readers.checkBatch(7, 9, List.of(8L, 10L)).orElseThrow();
        assertThat(page.recheck()).containsOnlyKeys(8L, 10L);
        verify(slack).memberPageOnce(GRANT, "C1", null, 200);
        when(row.getParticipantAccountIds()).thenReturn(new long[] {});
        assertThat(page.recheck()).containsOnlyKeys(8L);
        verify(threads, times(3)).findConsentedCandidates(eq(7L), anyCollection());
        verify(teams, times(3)).findUse(7L, 42L);
        verify(identities, times(3)).activeLinksForAccount(9L);
    }

    @Test
    void shouldWithholdWhenTheReaderLeavesTheWorkspaceDuringTheSlackCall() {
        when(slack.channelAccess(GRANT, "C1", "U1")).thenReturn(ChannelAccess.PUBLIC);
        var proof = readers.check(7, 9, 8).orElseThrow();
        when(memberships.isActiveMember(7L, 9L)).thenReturn(false);
        assertThat(proof.permits(9, TEAM, "C1")).isFalse();
        assertThat(readers.check(7, 9, 8)).isEmpty();
        verify(slack).channelAccess(GRANT, "C1", "U1");
    }

    @Test
    void shouldBindPublicAccessToTheSameReaderLinkGrantAndChannel() {
        when(slack.channelAccess(GRANT, "C1", "U1")).thenReturn(ChannelAccess.PUBLIC);
        var proof = readers.check(7, 9, 8).orElseThrow();
        assertThat(proof.permits(9, TEAM, "C1")).isTrue();
        assertThat(proof.permits(10, TEAM, "C1")).isFalse();
        assertThat(proof.permits(9, TEAM, "C2")).isFalse();
        assertThat(proof.permits(9, new MessageTeam(8, "T1", "BOT", TEAM.connection(), null), "C1"))
                .isFalse();
        assertThat(proof.permits(
                        9,
                        new MessageTeam(
                                7, "T1", "BOT", new ConnectionFencingToken(42, IntegrationKind.SLACK, 1, 3), null),
                        "C1"))
                .isFalse();
        when(identities.activeLinksForAccount(9L)).thenReturn(List.of());
        assertThat(proof.permits(9, TEAM, "C1")).isFalse();
    }

    @Test
    void shouldRefuseMissingOrOtherTeamLinksAndNonparticipantsBeforeContactingSlack() {
        when(identities.activeLinksForAccount(9L))
                .thenReturn(List.of())
                .thenReturn(List.of(new IdentityView(1L, 3L, "U1", "T2")));
        assertThat(readers.check(7, 9, 8)).isEmpty();
        assertThat(readers.check(7, 9, 8)).isEmpty();
        assertThat(readers.check(7, 10, 8)).isEmpty();
        verifyNoInteractions(slack);
    }

    @Test
    void shouldCheckAgainAfterAPrivateChannelDepartureAndRememberOnlyRefusals() {
        when(slack.channelAccess(GRANT, "C1", "U1")).thenReturn(ChannelAccess.PRIVATE);
        when(slack.memberPageOnce(GRANT, "C1", null, 200))
                .thenReturn(new MemberPage(List.of("U2"), "next"))
                .thenReturn(new MemberPage(List.of("U2"), null));
        when(slack.memberPageOnce(GRANT, "C1", "next", 200)).thenReturn(new MemberPage(List.of("U1"), null));
        assertThat(readers.check(7, 9, 8)).isPresent();
        assertThat(readers.check(7, 9, 8)).isEmpty();
        assertThat(readers.check(7, 9, 8)).isEmpty();
        verify(slack, times(2)).memberPageOnce(GRANT, "C1", null, 200);
    }

    @Test
    void shouldWithholdWhenSlackKeepsReturningMorePages() {
        when(slack.channelAccess(GRANT, "C1", "U1")).thenReturn(ChannelAccess.PRIVATE);
        String cursor = null;
        for (int page = 0; page < 10; page++) {
            String next = "more-" + page;
            when(slack.memberPageOnce(GRANT, "C1", cursor, 200)).thenReturn(new MemberPage(List.of("U2"), next));
            cursor = next;
        }
        assertThat(readers.check(7, 9, 8)).isEmpty();
    }

    @Test
    void shouldFindAMemberBeyondTheFifthPage() {
        when(slack.channelAccess(GRANT, "C1", "U1")).thenReturn(ChannelAccess.PRIVATE);
        String cursor = null;
        for (int page = 1; page <= 5; page++) {
            var next = "page-" + (page + 1);
            when(slack.memberPageOnce(GRANT, "C1", cursor, 200)).thenReturn(new MemberPage(List.of("U2"), next));
            cursor = next;
        }
        when(slack.memberPageOnce(GRANT, "C1", cursor, 200)).thenReturn(new MemberPage(List.of("U1"), null));
        assertThat(readers.check(7, 9, 8)).isPresent();
    }

    @Test
    void shouldWithholdTextWhenTheReaderCheckFailsOrTheCursorRepeats() {
        when(slack.channelAccess(GRANT, "C1", "U1")).thenReturn(ChannelAccess.UNAVAILABLE, ChannelAccess.PRIVATE);
        when(slack.memberPageOnce(GRANT, "C1", null, 200))
                .thenThrow(new SlackSendException(7, "C1", "ratelimited"))
                .thenReturn(new MemberPage(List.of("U2"), "next"));
        when(slack.memberPageOnce(GRANT, "C1", "next", 200)).thenReturn(new MemberPage(List.of("U2"), "next"));
        assertThat(readers.check(7, 9, 8)).isEmpty();
        assertThat(readers.check(7, 9, 8)).isEmpty();
        assertThat(readers.check(7, 9, 8)).isEmpty();
        verify(slack).memberPageOnce(GRANT, "C1", "next", 200);
    }
}
