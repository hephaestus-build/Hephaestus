package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.thread;

import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures.NO_MESSAGE_USE;
import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures.messageTeam;
import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures.messageUse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadMessageRow;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadProjection;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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

    @Mock
    private People accounts;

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
                identities,
                accounts,
                providers,
                participantConsent);
        // Every developer has a Slack identity in the workspace's one Slack team unless a test says otherwise.
        var slack = new WorkspaceConnectionRef(IntegrationKind.SLACK, WORKSPACE, "T1", 21L);
        lenient().when(connections.findUse(anyLong())).thenReturn(messageUse(slack));
        lenient().when(connections.findWorkspaceId("T1")).thenReturn(Optional.of(WORKSPACE));
        lenient().when(connections.findActive(anyLong())).thenReturn(Optional.of(messageTeam("T1", null)));
        lenient().when(providers.findProviderId("SLACK", "https://slack.com")).thenReturn(Optional.of(3L));
        lenient()
                .when(participantConsent.ingestionAllowed(anyLong(), anyString(), anyString()))
                .thenReturn(true);
        lenient()
                .when(identities.activeLinksForAccount(anyLong()))
                .thenReturn(List.of(new AccountIdentityQuery.IdentityView(1L, 3L, "U1", "T1")));
        // Every thread is readable unless a test says otherwise: all its live turns pass the consent gate.
        lenient()
                .when(messageRepository.countLiveTurns(anyLong(), anyString(), anyString(), anyString()))
                .thenReturn(1L);
        lenient()
                .when(messageRepository.countReadableTurns(anyLong(), anyString(), anyString(), anyString()))
                .thenReturn(1L);
    }

    @Mock
    private MessageTeams connections;

    @Mock
    private AccountIdentityQuery identities;

    @Mock
    private GitProviderRegistry providers;

    @Mock
    private SlackParticipantConsentGate participantConsent;

    @Test
    void shouldSayTheConversationsAreUnknownWhenTheDeveloperOptedOutOfSlackIngestion() {
        when(participantConsent.ingestionAllowed(WORKSPACE, "T1", "U1")).thenReturn(false);

        JsonNode payload = projector.buildPayload(WORKSPACE, DEVELOPER, Set.of(5L));

        assertThat(payload.path("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(payload.path("reason").asString()).contains("does not read").contains("unknown");
        assertThat(payload.has("conversations")).isFalse();
    }

    @Test
    void shouldSayTheConversationsAreUnknownWhenTheAccountHasNoSlackIdentity() {
        when(identities.activeLinksForAccount(DEVELOPER))
                .thenReturn(List.of(new AccountIdentityQuery.IdentityView(1L, 3L, "U1", "T-other")));

        JsonNode payload = projector.buildPayload(WORKSPACE, DEVELOPER, Set.of(5L));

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

        JsonNode payload = projector.buildPayload(WORKSPACE, DEVELOPER, Set.of(5L));

        assertThat(payload.path("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(payload.path("reason").asString())
                .contains("no linked identity")
                .contains("unknown, not none");
        // The capture reads in a read-only transaction: it must not create the provider row.
        verify(providers, never()).resolveProviderId(anyString(), anyString());
    }

    @Test
    void shouldSayTheConversationsAreUnavailableWithoutAConnectedSlack() {
        when(connections.findUse(WORKSPACE)).thenReturn(NO_MESSAGE_USE);

        JsonNode payload = projector.buildPayload(WORKSPACE, DEVELOPER, Set.of(5L));

        assertThat(payload.path("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(payload.has("conversations")).isFalse();
    }

    @Test
    void shouldReadNoMessageWithoutAConnectedSlack() {
        when(connections.findActive(WORKSPACE)).thenReturn(Optional.empty());
        when(connections.findWorkspaceId("T1")).thenReturn(Optional.empty());

        assertThat(projector.isMessageReadable(WORKSPACE, "C1", "1760000000.000100"))
                .isFalse();
        assertThat(projector.threadReadability(WORKSPACE, "T1", "C1", "1760000000.000100"))
                .isEqualTo(ThreadProjection.ThreadReadability.CONSENT_NOT_ACTIVE);
        projector.forEachWorkspaceMessage(WORKSPACE, message -> fail("A message was read"));

        verify(messageRepository, never())
                .isMessageReadable(anyLong(), anyLong(), anyString(), anyString(), anyString());
        verify(messageRepository, never()).countReadableTurns(anyLong(), anyString(), anyString(), anyString());
        verify(messageRepository, never()).streamWorkspaceMessages(anyLong(), anyLong(), anyString());
    }

    @Test
    void shouldWithholdTheMessagesOfAThreadWhoseConsentIsNotActive() {
        threads(thread("C1", "1760000000.000100"));
        when(messageRepository.countReadableTurns(WORKSPACE, "T1", "C1", "1760000000.000100"))
                .thenReturn(0L);

        JsonNode conversation = projector
                .buildPayload(WORKSPACE, DEVELOPER, Set.of(5L))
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
                .thenReturn(List.of(
                        message("1760000000.000100", DEVELOPER, "Is the release out?"),
                        message("1760000060.000200", 56L, null)));

        JsonNode conversation = projector
                .buildPayload(WORKSPACE, DEVELOPER, Set.of(5L))
                .path("conversations")
                .get(0);

        assertThat(conversation.path("messageCount").asInt()).isEqualTo(2);
        assertThat(conversation.path("messages").get(0).path("text").asString()).isEqualTo("Is the release out?");
        assertThat(conversation.path("messages").get(1))
                .as("nothing that leads to the author")
                .isEqualTo(new ObjectMapper().createObjectNode().put("text", LeftOutWords.MARKER));
        verify(accounts).findAll(Set.of(DEVELOPER));
    }

    @Test
    void shouldMarkNoTurnWhenSlackDisconnectsWhileTheThreadIsRead() {
        when(connections.findWorkspaceId("T1"))
                .thenReturn(Optional.of(WORKSPACE))
                .thenReturn(Optional.empty());
        lenient()
                .when(messageRepository.findThreadMessages(
                        WORKSPACE, "T1", "C1", "1760000000.000100", Pageable.unpaged()))
                .thenReturn(List.of(message("1760000000.000100", DEVELOPER, null)));

        assertThat(projector
                        .threadPayload(WORKSPACE, "T1", "C1", "1760000000.000100")
                        .path("messages"))
                .as("no marker, which would name an author's choice as the reason")
                .isEmpty();
    }

    @Test
    void shouldWithholdTheThreadWhenMoreThanAnAiChoiceHidesATurn() {
        turnsLiveReadableVisible(3L, 1L, 2L);

        assertThat(projector.threadReadability(WORKSPACE, "T1", "C1", "1760000000.000100"))
                .isEqualTo(ThreadProjection.ThreadReadability.CONSENT_NOT_ACTIVE);
        assertThat(projector
                        .threadPayload(WORKSPACE, "T1", "C1", "1760000000.000100")
                        .path("messages"))
                .isEmpty();
    }

    @Test
    void shouldWithholdAThreadWhoseAuthorsAllChoseNoAi() {
        turnsLiveReadableVisible(2L, 0L, 2L);

        assertThat(projector.threadReadability(WORKSPACE, "T1", "C1", "1760000000.000100"))
                .isEqualTo(ThreadProjection.ThreadReadability.CONSENT_NOT_ACTIVE);
    }

    private void turnsLiveReadableVisible(long live, long readable, long visible) {
        when(messageRepository.countLiveTurns(WORKSPACE, "T1", "C1", "1760000000.000100"))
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
        when(messageRepository.countWordlessTurns(WORKSPACE, "T1", "C1", "1760000000.000100"))
                .thenReturn(1L);

        assertThat(projector.threadReadability(WORKSPACE, "T1", "C1", "1760000000.000100"))
                .isEqualTo(ThreadProjection.ThreadReadability.WORDS_ERASED);
        JsonNode conversation = projector
                .buildPayload(WORKSPACE, DEVELOPER, Set.of(5L))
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

        JsonNode payload = projector.buildPayload(WORKSPACE, DEVELOPER, Set.of(5L));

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
                .buildPayload(WORKSPACE, DEVELOPER, Set.of(5L))
                .path("conversations")
                .get(0);

        assertThat(conversation.path("messages")).hasSize(SlackThreadProjector.MAX_MESSAGES_PER_THREAD);
        assertThat(conversation.path("messages").get(0).path("text").asString()).isEqualTo("message 5");
        verify(personCopies, atLeastOnce())
                .recordWriter(new PersonCopyIdentity("SLACK", "https://slack.com", "U9", "T1"));
        verifyNoMoreInteractions(personCopies);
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

        JsonNode payload = projector.buildPayload(WORKSPACE, DEVELOPER, Set.of(5L));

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

        JsonNode payload = projector.buildPayload(WORKSPACE, DEVELOPER, Set.of(5L));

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

        JsonNode payload = projector.buildPayload(WORKSPACE, DEVELOPER, Set.of(5L));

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

        JsonNode payload = projector.buildPayload(WORKSPACE, DEVELOPER, Set.of(5L));

        assertThat(new ObjectMapper().writeValueAsString(payload))
                .hasSizeLessThanOrEqualTo(SlackThreadProjector.MAX_PAYLOAD_CHARS);
        JsonNode message = payload.path("conversations").get(0).path("messages").get(0);
        assertThat(message.path("textShortened").asBoolean()).isTrue();
        assertThat(message.path("textChars").asInt()).isEqualTo(huge.length());
        assertThat(payload.path("truncated").asBoolean()).isTrue();
    }

    private void threads(Object[]... rows) {
        when(threadRepository.findParticipatingThreadRows(
                        WORKSPACE, 21L, "T1", DEVELOPER, SlackThreadProjector.MAX_THREADS + 1))
                .thenReturn(List.of(rows));
    }

    private static Object[] thread(String channel, String threadTs) {
        return new Object[] {channel, "general", threadTs, 1L, 5L};
    }

    private static SlackThreadMessageRow message(String ts, @Nullable Long authorAccountId, @Nullable String text) {
        return new SlackThreadMessageRow(1L, ts, "T1", "U" + authorAccountId, authorAccountId, text, null);
    }
}
