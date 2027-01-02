package de.tum.cit.aet.hephaestus.context.integrations.slack.access.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery.IdentityView;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageUse;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ThreadDiscussion;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.item.ChannelReaders;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.ChannelAccess;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.MemberPage;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.Standing;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository.SettledCandidateRow;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class SlackChannelReadersTest extends BaseUnitTest {
    private static final UUID EPOCH = UUID.randomUUID();
    private static final MessageGrant GRANT = new MessageGrant(7, 42, "T1", 1, ConnectionPurpose.WORK, "BOT");
    private static final MessageTeam TEAM =
            new MessageTeam(7, "T1", "BOT", new ConnectionFencingToken(42, IntegrationKind.SLACK, 1, 2), null);
    private final MessageTeams teams = mock(MessageTeams.class);
    private final MessageRequests requests = mock(MessageRequests.class);
    private final SlackThreadRepository threads = mock(SlackThreadRepository.class);
    private final SlackMonitoredChannelRepository channels = mock(SlackMonitoredChannelRepository.class);
    private final GitProviderRegistry providers = mock(GitProviderRegistry.class);
    private final AccountIdentityQuery identities = mock(AccountIdentityQuery.class);
    private final AccountMembershipQuery memberships = mock(AccountMembershipQuery.class);
    private final SlackParticipantConsentGate consent = mock(SlackParticipantConsentGate.class);
    private final SlackMessageService slack = mock(SlackMessageService.class);
    private final AtomicLong now = new AtomicLong();

    private final SlackChannelReaders readers = new SlackChannelReaders(
            teams,
            requests,
            threads,
            channels,
            providers,
            identities,
            memberships,
            consent,
            slack,
            TransactionOperations.withoutTransaction(),
            new SimpleAsyncTaskExecutor(),
            () -> now.get());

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
        lenient().when(providers.findServerId("SLACK", "https://slack.com")).thenReturn(Optional.of(3L));
        lenient().when(identities.activeLinksForAccount(9L)).thenReturn(List.of(new IdentityView(1L, 3L, "U1", "T1")));
        lenient().when(identities.resolveActiveAccountId(3L, "U1", "T1")).thenReturn(Optional.of(9L));
        lenient().when(consent.ingestionAllowed(7L, "T1", "U1")).thenReturn(true);
        lenient().when(slack.standing(GRANT, "U1")).thenReturn(Standing.MEMBER);
    }

    @Test
    void shouldConfirmPlainTextWithoutFileOrReactionAccessAndRefuseAnEdit() {
        String ts = "1700000000.000001";
        var turn = new ThreadDiscussion.Message(
                ts, Instant.ofEpochSecond(1700000000, 1000), false, false, "U1", "yes", null, null, null);
        var discussion = new ThreadDiscussion.Discussion(ts, List.of(turn), false);
        var row = new Message();
        row.setTs(ts);
        row.setUser("U1");
        row.setText("yes");
        when(slack.currentPage(GRANT, "C1", ts, ts, ts))
                .thenReturn(Optional.of(new SlackMessageService.HistoryPage(List.of(row), null)));

        assertThat(readers.confirm(TEAM, "C1", discussion)).containsOnlyKeys(ts);
        row.setText("no");
        assertThat(readers.confirm(TEAM, "C1", discussion)).isEmpty();
        row.setText("yes");
        row.setChannel("C2");
        assertThat(readers.confirm(TEAM, "C1", discussion)).isEmpty();
    }

    @Test
    void shouldCheckTheDisplayedRepliesEvenWhenTheOpeningMessageIsMuchOlder() {
        String root = "1700000000.000001";
        String ts = "1700000200.000002";
        var first = new ThreadDiscussion.Message(
                root, Instant.ofEpochSecond(1700000000, 1000), false, false, "U1", "why?", null, null, null);
        var reply = new ThreadDiscussion.Message(
                ts, Instant.ofEpochSecond(1700000200, 2000), true, false, "U2", "because", null, null, null);
        var discussion = new ThreadDiscussion.Discussion(root, List.of(first, reply), true);
        var row = new Message();
        row.setTs(ts);
        row.setThreadTs(root);
        row.setUser("U2");
        row.setText("because");
        when(slack.currentPage(GRANT, "C1", root, ts, ts))
                .thenReturn(Optional.of(new SlackMessageService.HistoryPage(List.of(row), null)));
        assertThat(readers.confirm(TEAM, "C1", discussion)).containsOnlyKeys(ts);
        row.setThreadTs("1700000000.000003");
        assertThat(readers.confirm(TEAM, "C1", discussion)).isEmpty();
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
    void shouldAnswerForEveryChannelAfterOneQuestionAboutThePerson() {
        var rows = new ArrayList<SettledCandidateRow>();
        var ids = new ArrayList<Long>();
        for (long id = 1; id <= 23; id++) {
            String channel = "C" + id;
            ids.add(id);
            rows.add(candidate(id, channel));
            when(slack.channelAccess(GRANT, channel))
                    .thenReturn(id > 11 ? ChannelAccess.PUBLIC : ChannelAccess.PRIVATE);
        }
        when(threads.findConsentedCandidates(eq(7L), anyCollection())).thenReturn(rows);
        when(slack.memberPageOnce(eq(GRANT), anyString(), isNull(), eq(200)))
                .thenReturn(new MemberPage(List.of("U1"), null));
        assertThat(readers.checkBatch(7, 9, ids).orElseThrow().recheck()).containsOnlyKeys(ids);
        verify(slack).standing(GRANT, "U1");
        verify(slack, times(11)).memberPageOnce(eq(GRANT), anyString(), isNull(), eq(200));
    }

    @Test
    void shouldOpenAPublicChannelToAMemberWhoNeverWroteOnlyAfterTheChannelWasTold() {
        when(first.getParticipantAccountIds()).thenReturn(new long[] {});
        assertThat(readers.check(7, 9, 8)).isEmpty();
        verifyNoInteractions(slack);
        when(first.getReadersNoticeAt()).thenReturn(Instant.EPOCH);
        when(slack.channelAccess(GRANT, "C1")).thenReturn(ChannelAccess.PUBLIC);
        assertThat(readers.check(7, 9, 8).orElseThrow().permits(9, TEAM, "C1")).isTrue();
        verify(slack, never()).memberPageOnce(any(), anyString(), any(), anyInt());
    }

    @ParameterizedTest
    @CsvSource({
        "MEMBER,PRIVATE,U1,true",
        "MEMBER,PRIVATE,U2,false",
        "GUEST,PUBLIC,U1,true",
        "GUEST,PUBLIC,U2,false",
        "GUEST,PRIVATE,U2,false",
        "UNAVAILABLE,PUBLIC,U1,false"
    })
    void shouldAskForTheMembershipOfAGuestAndOfAPrivateChannel(
            Standing standing, ChannelAccess access, String member, boolean opens) {
        when(first.getReadersNoticeAt()).thenReturn(Instant.EPOCH);
        when(slack.standing(GRANT, "U1")).thenReturn(standing);
        lenient().when(slack.channelAccess(GRANT, "C1")).thenReturn(access);
        lenient().when(slack.memberPageOnce(GRANT, "C1", null, 200)).thenReturn(new MemberPage(List.of(member), null));
        assertThat(readers.check(7, 9, 8).isPresent()).isEqualTo(opens);
    }

    @Test
    void shouldWithholdOnlyTheChannelsWhoseAnswerFailsOrComesTooLate() {
        var ready = channel("C1");
        var failed = channel("C2");
        var late = channel("C3");
        when(channels.findByWorkspaceIdAndConsentState(7L, ConsentState.ACTIVE))
                .thenReturn(List.of(ready, failed, late));
        when(slack.channelAccess(GRANT, "C1")).thenReturn(ChannelAccess.PUBLIC);
        when(slack.channelAccess(GRANT, "C2")).thenThrow(new IllegalStateException("fixture"));
        when(slack.channelAccess(GRANT, "C3")).thenAnswer(call -> {
            new CountDownLatch(1).await();
            return ChannelAccess.PUBLIC;
        });
        var open = readers.open(7, 9);
        assertThat(open.channels()).containsExactly(new ChannelReaders.Channel(42, "T1", "C1", false));
        assertThat(open.unanswered()).containsExactly(42L);
        assertThat(open.recheck(List.of(8L))).containsOnlyKeys(8L);
        when(first.getSlackChannelId()).thenReturn("C2");
        assertThat(open.recheck(List.of(8L))).isEmpty();
    }

    @Test
    void shouldCountARefusalAsACompleteAnswer() {
        when(channels.findByWorkspaceIdAndConsentState(7L, ConsentState.ACTIVE))
                .thenReturn(List.of(channel("C1"), channel("C2")));
        when(slack.channelAccess(GRANT, "C1")).thenReturn(ChannelAccess.CLOSED);
        when(slack.channelAccess(GRANT, "C2")).thenReturn(ChannelAccess.PRIVATE);
        when(slack.memberPageOnce(GRANT, "C2", null, 200)).thenReturn(new MemberPage(List.of("U2"), null));
        var open = readers.open(7, 9);
        assertThat(open.channels()).isEmpty();
        assertThat(open.unanswered()).isEmpty();
    }

    private static SlackMonitoredChannel channel(String id) {
        var channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(7L);
        channel.setConnectionId(42L);
        channel.setSlackTeamId("T1");
        channel.setSlackChannelId(id);
        channel.setConsentAnnouncementId(EPOCH);
        channel.setIngestAfter(Instant.EPOCH);
        return channel;
    }

    @Test
    void shouldAskAgainInARequestThatWaitedLongerThanAnAnswerIsKept() {
        when(slack.channelAccess(GRANT, "C1")).thenReturn(ChannelAccess.PUBLIC);
        try {
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
            assertThat(readers.check(7, 9, 8)).isPresent();
            // Slack closes the channel to the person while the request waits for other work.
            when(slack.channelAccess(GRANT, "C1")).thenReturn(ChannelAccess.CLOSED);
            now.addAndGet(Duration.ofSeconds(5).toNanos());
            assertThat(readers.check(7, 9, 8)).isPresent();
            now.incrementAndGet();
            assertThat(readers.check(7, 9, 8)).isEmpty();

            when(slack.channelAccess(GRANT, "C1")).thenReturn(ChannelAccess.PUBLIC);
            now.addAndGet(Duration.ofSeconds(6).toNanos());
            assertThat(readers.check(7, 9, 8)).isPresent();
            // An earlier yes opens nothing when Slack does not answer the next question.
            when(slack.channelAccess(GRANT, "C1")).thenThrow(new IllegalStateException("fixture"));
            now.addAndGet(Duration.ofSeconds(6).toNanos());
            assertThat(readers.check(7, 9, 8)).isEmpty();
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    @Test
    void shouldAskAboutAChannelOnceInARequestAndAgainInTheNextOne() {
        when(channels.findByWorkspaceIdAndConsentState(7L, ConsentState.ACTIVE)).thenReturn(List.of(channel("C1")));
        when(slack.channelAccess(GRANT, "C1")).thenReturn(ChannelAccess.PUBLIC);
        try {
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
            assertThat(readers.open(7, 9).channels()).hasSize(1);
            assertThat(readers.open(7, 9).channels()).hasSize(1);
            assertThat(readers.check(7, 9, 8)).isPresent();
            verify(slack).channelAccess(GRANT, "C1");
            // The stored rows still decide at each read.
            when(memberships.isActiveMember(7L, 9L)).thenReturn(false);
            assertThat(readers.open(7, 9).channels()).isEmpty();
            when(memberships.isActiveMember(7L, 9L)).thenReturn(true);

            when(slack.channelAccess(GRANT, "C1")).thenReturn(ChannelAccess.CLOSED);
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
            assertThat(readers.open(7, 9).channels()).isEmpty();
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
        clearInvocations(slack);
        assertThat(readers.open(7, 9).channels()).isEmpty();
        assertThat(readers.open(7, 9).channels()).isEmpty();
        verify(slack, times(2)).channelAccess(GRANT, "C1");
    }

    @Test
    void shouldCheckMembershipOncePerChannelButRecheckParticipationPerThread() {
        var row = candidate(10L, "C1");
        when(threads.findConsentedCandidates(eq(7L), anyCollection())).thenReturn(List.of(first, row));
        when(slack.channelAccess(GRANT, "C1")).thenReturn(ChannelAccess.PRIVATE);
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
        when(slack.channelAccess(GRANT, "C1")).thenReturn(ChannelAccess.PUBLIC);
        var proof = readers.check(7, 9, 8).orElseThrow();
        when(memberships.isActiveMember(7L, 9L)).thenReturn(false);
        assertThat(proof.permits(9, TEAM, "C1")).isFalse();
        assertThat(readers.check(7, 9, 8)).isEmpty();
        verify(slack).channelAccess(GRANT, "C1");
    }

    @Test
    void shouldBindPublicAccessToTheSameReaderLinkGrantAndChannel() {
        when(slack.channelAccess(GRANT, "C1")).thenReturn(ChannelAccess.PUBLIC);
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
        when(slack.channelAccess(GRANT, "C1")).thenReturn(ChannelAccess.PRIVATE);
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
        when(slack.channelAccess(GRANT, "C1")).thenReturn(ChannelAccess.PRIVATE);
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
        when(slack.channelAccess(GRANT, "C1")).thenReturn(ChannelAccess.PRIVATE);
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
        when(slack.channelAccess(GRANT, "C1")).thenReturn(ChannelAccess.UNAVAILABLE, ChannelAccess.PRIVATE);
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
