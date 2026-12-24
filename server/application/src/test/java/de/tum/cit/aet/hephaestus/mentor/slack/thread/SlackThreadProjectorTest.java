package de.tum.cit.aet.hephaestus.mentor.slack.thread;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConnections;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadMessageRow;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadProjection;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.data.domain.Pageable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class SlackThreadProjectorTest extends BaseUnitTest {

    private static final long WORKSPACE = 1L;
    private static final long DEVELOPER = 7L;

    @Mock
    private SlackThreadRepository threadRepository;

    @Mock
    private SlackMessageRepository messageRepository;

    @Mock
    private PersonDataCopyRecorder personCopies;

    private SlackThreadProjector projector;

    // The default of the live turns reads the stubbed messages on the mock.
    @SuppressWarnings("DirectInvocationOnMock")
    @BeforeEach
    void setUp() {
        projector = new SlackThreadProjector(
                threadRepository,
                messageRepository,
                new ObjectMapper(),
                personCopies,
                connections,
                activeConnections,
                identities,
                providers,
                participantConsent);
        // Every developer has a Slack identity in the workspace's one Slack team unless a test says otherwise.
        var slack = new WorkspaceConnectionRef(IntegrationKind.SLACK, WORKSPACE, "T1", 21L);
        lenient()
                .when(activeConnections.findActiveRefs(anyLong(), eq(IntegrationKind.SLACK)))
                .thenReturn(List.of(slack));
        lenient().when(connections.findActiveTeamId(anyLong())).thenReturn(Optional.of("T1"));
        lenient().when(providers.findProviderId("SLACK", "https://slack.com")).thenReturn(Optional.of(3L));
        lenient()
                .when(participantConsent.ingestionAllowed(anyLong(), anyString(), anyString()))
                .thenReturn(true);
        lenient()
                .when(identities.activeLinksForAccount(anyLong()))
                .thenReturn(List.of(new AccountIdentityQuery.IdentityView(1L, 3L, "U1", "T1")));
        // Every thread is readable unless a test says otherwise: all its live turns pass the consent gate.
        lenient()
                .when(messageRepository.countLiveTurns(anyLong(), anyString(), anyString()))
                .thenReturn(1L);
        lenient()
                .when(messageRepository.countReadableTurns(anyLong(), anyString(), anyString(), anyString()))
                .thenReturn(1L);
        // The live turns are the messages that a test stubs, unless it says otherwise.
        lenient()
                .when(messageRepository.findLiveTurnTimestamps(anyLong(), anyString(), anyString()))
                .thenAnswer(call -> messageRepository
                        .findThreadMessages(
                                call.<Long>getArgument(0),
                                "T1",
                                call.getArgument(1),
                                call.getArgument(2),
                                Pageable.unpaged())
                        .stream()
                        .map(SlackThreadMessageRow::slackTs)
                        .toList());
    }

    @Mock
    private SlackConnections connections;

    @Mock
    private ConnectionQueries activeConnections;

    @Mock
    private AccountIdentityQuery identities;

    @Mock
    private GitProviderRegistry providers;

    @Mock
    private SlackParticipantConsentGate participantConsent;

    @Test
    void shouldSayTheConversationsAreUnknownWhenTheDeveloperOptedOutOfSlackIngestion() {
        when(participantConsent.ingestionAllowed(WORKSPACE, "T1", "U1")).thenReturn(false);

        JsonNode payload = projector.buildPayload(WORKSPACE, DEVELOPER);

        assertThat(payload.path("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(payload.path("reason").asString()).contains("opted out").contains("unknown, not none");
        assertThat(payload.has("conversations")).isFalse();
    }

    @Test
    void shouldSayTheConversationsAreUnknownWhenTheAccountHasNoSlackIdentity() {
        when(identities.activeLinksForAccount(DEVELOPER))
                .thenReturn(List.of(new AccountIdentityQuery.IdentityView(1L, 3L, "U1", "T-other")));

        JsonNode payload = projector.buildPayload(WORKSPACE, DEVELOPER);

        assertThat(payload.path("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(payload.path("reason").asString())
                .contains("no linked identity")
                .contains("unknown, not none");
        assertThat(payload.has("conversations")).isFalse();
        assertThat(payload.has("totalThreads")).isFalse();
    }

    @Test
    void shouldSayTheConversationsAreUnknownAndRegisterNoProviderWhenNoSlackProviderExists() {
        when(providers.findProviderId("SLACK", "https://slack.com")).thenReturn(Optional.empty());

        JsonNode payload = projector.buildPayload(WORKSPACE, DEVELOPER);

        assertThat(payload.path("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(payload.path("reason").asString())
                .contains("no linked identity")
                .contains("unknown, not none");
        // The capture reads in a read-only transaction: it must not create the provider row.
        verify(providers, never()).resolveProviderId(anyString(), anyString());
    }

    @Test
    void shouldSayTheConversationsAreUnavailableWithoutAConnectedSlack() {
        when(activeConnections.findActiveRefs(WORKSPACE, IntegrationKind.SLACK)).thenReturn(List.of());

        JsonNode payload = projector.buildPayload(WORKSPACE, DEVELOPER);

        assertThat(payload.path("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(payload.has("conversations")).isFalse();
    }

    @Test
    void shouldReadNoMessageWithoutAConnectedSlack() {
        when(connections.findActiveTeamId(WORKSPACE)).thenReturn(Optional.empty());

        assertThat(projector.isMessageReadable(WORKSPACE, "C1", "1760000000.000100"))
                .isFalse();
        assertThat(projector.threadReadability(WORKSPACE, "C1", "1760000000.000100"))
                .isEqualTo(ThreadProjection.ThreadReadability.CONSENT_NOT_ACTIVE);
        projector.forEachWorkspaceMessage(WORKSPACE, message -> fail("A message was read"));

        verify(messageRepository, never()).isMessageReadable(anyLong(), anyString(), anyString(), anyString());
        verify(messageRepository, never()).countReadableTurns(anyLong(), anyString(), anyString(), anyString());
        verify(messageRepository, never()).streamWorkspaceMessages(anyLong(), anyString());
    }

    @Test
    void shouldWithholdTheMessagesOfAThreadWhoseConsentIsNotActive() {
        threads(thread("C1", "1760000000.000100"));
        when(messageRepository.countReadableTurns(WORKSPACE, "T1", "C1", "1760000000.000100"))
                .thenReturn(0L);

        JsonNode conversation = projector
                .buildPayload(WORKSPACE, DEVELOPER)
                .path("conversations")
                .get(0);

        assertThat(conversation.path("messages")).isEmpty();
        assertThat(conversation.path("truncated").asBoolean()).isTrue();
    }

    @Test
    void shouldMarkOnlyTheTurnOfAnAuthorWhoChoseNoAi() {
        threads(thread("C1", "1760000000.000100"));
        turnsLiveReadableVisible(2L, 1L, 2L);
        when(messageRepository.findThreadMessages(WORKSPACE, "T1", "C1", "1760000000.000100", Pageable.unpaged()))
                .thenReturn(List.of(message("1760000000.000100", DEVELOPER, "Is the release out?")));
        // Not when(): that would run the default answer, which calls the same mock.
        doReturn(List.of("1760000000.000100", "1760000060.000200"))
                .when(messageRepository)
                .findLiveTurnTimestamps(WORKSPACE, "C1", "1760000000.000100");

        JsonNode conversation = projector
                .buildPayload(WORKSPACE, DEVELOPER)
                .path("conversations")
                .get(0);

        assertThat(conversation.path("messageCount").asInt()).isEqualTo(2);
        assertThat(conversation.path("messages").get(0).path("text").asString()).isEqualTo("Is the release out?");
        assertThat(conversation.path("messages").get(1))
                .as("nothing that leads to the author")
                .isEqualTo(new ObjectMapper().createObjectNode().put("text", LeftOutWords.MARKER));
    }

    @Test
    void shouldMarkNoTurnWhenSlackDisconnectsWhileTheThreadIsRead() {
        when(connections.findActiveTeamId(WORKSPACE))
                .thenReturn(Optional.of("T1"))
                .thenReturn(Optional.empty());
        lenient()
                .doReturn(List.of("1760000000.000100"))
                .when(messageRepository)
                .findLiveTurnTimestamps(WORKSPACE, "C1", "1760000000.000100");

        assertThat(projector.threadPayload(WORKSPACE, "C1", "1760000000.000100").path("messages"))
                .as("no marker, which would name an author's choice as the reason")
                .isEmpty();
    }

    @Test
    void shouldWithholdTheThreadWhenMoreThanAnAiChoiceHidesATurn() {
        turnsLiveReadableVisible(3L, 1L, 2L);

        assertThat(projector.threadReadability(WORKSPACE, "C1", "1760000000.000100"))
                .isEqualTo(ThreadProjection.ThreadReadability.CONSENT_NOT_ACTIVE);
        assertThat(projector.threadPayload(WORKSPACE, "C1", "1760000000.000100").path("messages"))
                .isEmpty();
    }

    @Test
    void shouldWithholdAThreadWhoseAuthorsAllChoseNoAi() {
        turnsLiveReadableVisible(2L, 0L, 2L);

        assertThat(projector.threadReadability(WORKSPACE, "C1", "1760000000.000100"))
                .isEqualTo(ThreadProjection.ThreadReadability.CONSENT_NOT_ACTIVE);
    }

    private void turnsLiveReadableVisible(long live, long readable, long visible) {
        when(messageRepository.countLiveTurns(WORKSPACE, "C1", "1760000000.000100"))
                .thenReturn(live);
        when(messageRepository.countReadableTurns(WORKSPACE, "T1", "C1", "1760000000.000100"))
                .thenReturn(readable);
        lenient()
                .when(messageRepository.countVisibleTurns(WORKSPACE, "T1", "C1", "1760000000.000100"))
                .thenReturn(visible);
    }

    @Test
    void shouldWithholdAThreadWithATurnWhoseWordsARestoreErasedUntilItsWordsAreStoredAgain() {
        threads(thread("C1", "1760000000.000100"));
        when(messageRepository.countWordlessTurns(WORKSPACE, "C1", "1760000000.000100"))
                .thenReturn(1L);

        assertThat(projector.threadReadability(WORKSPACE, "C1", "1760000000.000100"))
                .isEqualTo(ThreadProjection.ThreadReadability.WORDS_ERASED);
        JsonNode conversation = projector
                .buildPayload(WORKSPACE, DEVELOPER)
                .path("conversations")
                .get(0);
        assertThat(conversation.path("messages")).as("never an empty reply").isEmpty();
        assertThat(conversation.path("truncated").asBoolean()).isTrue();
    }

    @Test
    void shouldMarkTheDevelopersOwnMessagesAndDateEachOne() {
        threads(thread("C1", "1760000000.000100"));
        when(messageRepository.findThreadMessages(WORKSPACE, "T1", "C1", "1760000000.000100", Pageable.unpaged()))
                .thenReturn(List.of(
                        message("1760000000.000100", 9L, "Is the release out?"),
                        message("1760000060.000200", DEVELOPER, "Tomorrow morning.")));

        JsonNode payload = projector.buildPayload(WORKSPACE, DEVELOPER);

        JsonNode conversation = payload.path("conversations").get(0);
        assertThat(conversation
                        .path("messages")
                        .valueStream()
                        .map(m -> m.path("text").asString() + " "
                                + m.path("byYou").asBoolean()))
                .containsExactly("Is the release out? false", "Tomorrow morning. true");
        assertThat(conversation.path("messages").get(1).path("sentAt").asString())
                .isEqualTo(Instant.ofEpochSecond(1_760_000_060L, 200_000L).toString());
        assertThat(conversation.path("truncated").asBoolean()).isFalse();
        assertThat(payload.path("truncated").asBoolean()).isFalse();
        assertThat(payload.path("omittedThreads").asInt()).isZero();
    }

    @Test
    void shouldKeepTheNewestMessagesOfALongThreadAndSayItWasCut() {
        threads(thread("C1", "1760000000.000000"));
        List<SlackThreadMessageRow> rows = new ArrayList<>();
        for (int i = 0; i < SlackThreadProjector.MAX_MESSAGES_PER_THREAD + 5; i++) {
            rows.add(message("17600000%02d.000000".formatted(i), 9L, "message " + i));
        }
        when(messageRepository.findThreadMessages(eq(WORKSPACE), eq("T1"), eq("C1"), anyString(), any(Pageable.class)))
                .thenReturn(rows);

        JsonNode conversation = projector
                .buildPayload(WORKSPACE, DEVELOPER)
                .path("conversations")
                .get(0);

        assertThat(conversation.path("messages")).hasSize(SlackThreadProjector.MAX_MESSAGES_PER_THREAD);
        assertThat(conversation.path("messages").get(0).path("text").asString()).isEqualTo("message 5");
        assertThat(conversation.path("messageCount").asInt())
                .isEqualTo(SlackThreadProjector.MAX_MESSAGES_PER_THREAD + 5);
        assertThat(conversation.path("truncated").asBoolean()).isTrue();
    }

    @Test
    void shouldSayThatOlderThreadsWereLeftOutWhenThereAreMoreThanTheCap() {
        threads(IntStream.rangeClosed(0, SlackThreadProjector.MAX_THREADS)
                .mapToObj(index -> thread("C" + index, (1760000000 + index) + ".000000"))
                .toArray(Object[][]::new));
        when(messageRepository.findThreadMessages(
                        eq(WORKSPACE), eq("T1"), anyString(), anyString(), any(Pageable.class)))
                .thenAnswer(call -> List.of(message(call.getArgument(2), 9L, "Short note.")));

        JsonNode payload = projector.buildPayload(WORKSPACE, DEVELOPER);

        assertThat(payload.path("conversations")).hasSize(SlackThreadProjector.MAX_THREADS);
        assertThat(payload.path("truncated").asBoolean()).isTrue();
    }

    @Test
    void shouldLeaveOutTheOldestWholeThreadsWhenTheFileIsTooLargeAndCountThem() {
        threads(
                thread("C1", "1760000300.000000"),
                thread("C2", "1760000200.000000"),
                thread("C3", "1760000100.000000"));
        String longText = "x".repeat(SlackThreadProjector.MAX_PAYLOAD_CHARS / 2);
        when(messageRepository.findThreadMessages(
                        eq(WORKSPACE), eq("T1"), anyString(), anyString(), any(Pageable.class)))
                .thenAnswer(call -> List.of(message(call.getArgument(2), 9L, longText)));

        JsonNode payload = projector.buildPayload(WORKSPACE, DEVELOPER);

        assertThat(payload.path("conversations")
                        .valueStream()
                        .map(c -> c.path("channel").asString()))
                .containsExactly("C1");
        assertThat(payload.path("omittedThreads").asInt()).isEqualTo(2);
        assertThat(payload.path("truncated").asBoolean()).isTrue();
    }

    @Test
    void shouldFitOneThreadTooLargeForTheFileByLeavingOutItsOldestMessagesCounted() {
        threads(thread("C1", "1760000000.000000"));
        List<SlackThreadMessageRow> rows = new ArrayList<>();
        for (int i = 0; i < SlackThreadProjector.MAX_MESSAGES_PER_THREAD; i++) {
            rows.add(message("17600000%02d.000000".formatted(i), 9L, i + " " + "x".repeat(6_000)));
        }
        when(messageRepository.findThreadMessages(eq(WORKSPACE), eq("T1"), eq("C1"), anyString(), any(Pageable.class)))
                .thenReturn(rows);

        JsonNode payload = projector.buildPayload(WORKSPACE, DEVELOPER);

        assertThat(new ObjectMapper().writeValueAsString(payload))
                .hasSizeLessThanOrEqualTo(SlackThreadProjector.MAX_PAYLOAD_CHARS);
        JsonNode thread = payload.path("conversations").get(0);
        assertThat(thread.path("omittedMessages").asInt()
                        + thread.path("messages").size())
                .isEqualTo(SlackThreadProjector.MAX_MESSAGES_PER_THREAD);
        assertThat(thread.path("messages")
                        .get(thread.path("messages").size() - 1)
                        .path("text")
                        .asString())
                .as("the newest messages stay")
                .startsWith((SlackThreadProjector.MAX_MESSAGES_PER_THREAD - 1) + " ");
        assertThat(payload.path("truncated").asBoolean()).isTrue();
    }

    @Test
    void shouldShortenTheOneMessageLeftWhenItAloneIsTooLargeAndSaySo() {
        threads(thread("C1", "1760000000.000000"));
        String huge = "y".repeat(SlackThreadProjector.MAX_PAYLOAD_CHARS * 2);
        when(messageRepository.findThreadMessages(eq(WORKSPACE), eq("T1"), eq("C1"), anyString(), any(Pageable.class)))
                .thenReturn(List.of(message("1760000000.000000", 9L, huge)));

        JsonNode payload = projector.buildPayload(WORKSPACE, DEVELOPER);

        assertThat(new ObjectMapper().writeValueAsString(payload))
                .hasSizeLessThanOrEqualTo(SlackThreadProjector.MAX_PAYLOAD_CHARS);
        JsonNode message = payload.path("conversations").get(0).path("messages").get(0);
        assertThat(message.path("textShortened").asBoolean()).isTrue();
        assertThat(message.path("textChars").asInt()).isEqualTo(huge.length());
        assertThat(payload.path("truncated").asBoolean()).isTrue();
    }

    private void threads(Object[]... rows) {
        when(threadRepository.findParticipatingThreadRows(
                        WORKSPACE, "T1", DEVELOPER, SlackThreadProjector.MAX_THREADS + 1))
                .thenReturn(List.of(rows));
    }

    private static Object[] thread(String channel, String threadTs) {
        return new Object[] {channel, "general", threadTs, 1L};
    }

    private static SlackThreadMessageRow message(String ts, @Nullable Long authorAccountId, String text) {
        return new SlackThreadMessageRow(ts, "T1", "U" + authorAccountId, authorAccountId, null, null, text, null);
    }
}
