package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.item;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures.NO_MESSAGE_USE;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures.TOKEN_REFUSED;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures.messageUse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThread;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadMessageRow;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.thread.SlackThreadProjector;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.json.JsonMapper;

class ThreadItemSourceTest extends BaseUnitTest {
    private final SlackThreadRepository threads = mock(SlackThreadRepository.class);
    private final SlackMessageRepository messages = mock(SlackMessageRepository.class);
    private final MessageTeams connections = mock(MessageTeams.class);
    private final GitProviderRegistry providers = mock(GitProviderRegistry.class);
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final ItemRef item = new ItemRef(7L, 41L, ThreadEvents.THREAD, 21L);
    private ThreadItemSource source;

    @BeforeEach
    void setUp() {
        lenient().when(threads.threadId(item)).thenReturn(19L);
        var projector = new SlackThreadProjector(
                threads,
                messages,
                mapper,
                mock(PersonDataCopyRecorder.class),
                connections,
                mock(AccountIdentityQuery.class),
                mock(People.class),
                providers,
                mock(SlackParticipantConsentGate.class));
        source = new ThreadItemSource(threads, messages, projector, providers, mapper, connections);
    }

    private static WorkspaceConnectionRef connection(String team, long id) {
        return new WorkspaceConnectionRef(IntegrationKind.SLACK, 7L, team, id);
    }

    private SlackThreadRepository.SettledCandidateRow readableThread() {
        allowCapture();
        var use = messageUse(connection("T1", 21L));
        lenient().when(connections.findActive(7L)).thenReturn(use.allowed());
        lenient().when(connections.findUse(7L, 21L)).thenReturn(use);
        var candidate = mock(SlackThreadRepository.SettledCandidateRow.class);
        lenient().when(candidate.getSlackChannelId()).thenReturn("C1");
        lenient().when(candidate.getConnectionId()).thenReturn(21L);
        lenient().when(candidate.getSlackTeamId()).thenReturn("T1");
        lenient().when(candidate.getSlackThreadTs()).thenReturn("1700000000.000000");
        lenient().when(threads.findConsentedCandidateRow(7L, 19L)).thenReturn(Optional.of(candidate));
        lenient()
                .when(messages.countLiveTurns(7L, "T1", "C1", "1700000000.000000"))
                .thenReturn(2L);
        lenient()
                .when(messages.countReadableTurns(7L, "T1", "C1", "1700000000.000000"))
                .thenReturn(2L);
        return candidate;
    }

    private void readyThread() {
        var candidate = readableThread();
        lenient().when(candidate.getLastTs()).thenReturn("1700000001.000000");
        lenient()
                .when(messages.findThreadMessages(anyLong(), any(), any(), any(), any()))
                .thenReturn(List.of(turn("First", "U1", 55L), turn("Second", "U1", 55L)));
        lenient().when(providers.findServerId("SLACK", "https://slack.com")).thenReturn(Optional.of(3L));
    }

    private void allowCapture() {
        var thread = new SlackThread();
        thread.setSlackTeamId("T1");
        thread.setConnectionId(21L);
        thread.setWorkspaceId(7L);
        thread.setSlackChannelId("C1");
        thread.setSlackThreadTs("1700000000.000000");
        thread.setLastTs("1700000001.000000");
        lenient().when(threads.findByWorkspaceIdAndId(7L, 19L)).thenReturn(Optional.of(thread));
    }

    @Test
    void shouldPinTheWholeMessageSetAndExactTeamWhenOneHumanAuthoredTheThread() {
        readyThread();
        allowCapture();
        var pinned = source.pin(item, null);
        assertThat(source.currentVersion(item)).contains(pinned.version());
        assertThat(pinned.item().itemId()).isEqualTo(41L);
        assertThat(Objects.requireNonNull(pinned.integration()).providerAccountId())
                .isEqualTo("T1");
        assertThat(Objects.requireNonNull(pinned.integration()).connectionId()).isEqualTo(21L);
        assertThat(pinned.roles()).singleElement().satisfies(role -> {
            assertThat(role.identity().subject()).isEqualTo("U1");
            assertThat(role.identity().teamId()).isEqualTo("T1");
        });
    }

    @Test
    void shouldRefuseTheOldVersionWhenAProviderEditsTextWithoutChangingTheMessageCount() {
        readyThread();
        allowCapture();
        var pinned = source.pin(item, null);
        when(messages.findThreadMessages(anyLong(), any(), any(), any(), any()))
                .thenReturn(List.of(turn("Edited", "U1", 55L), turn("Second", "U1", 55L)));
        assertThatThrownBy(() -> source.pin(item, pinned.version())).isInstanceOf(ItemCaptureException.class);
    }

    @Test
    void shouldPreserveBothAuthorRolesWhenTheThreadHasTwoHumanAccounts() {
        readyThread();
        when(messages.findThreadMessages(anyLong(), any(), any(), any(), any()))
                .thenReturn(List.of(turn("First", "U1", 55L), turn("Second", "U2", 56L)));
        assertThat(source.pin(item, null).roles()).hasSize(2);
    }

    @Test
    void shouldLeaveAThreadToTheOtherPersonWhoWroteInItWhenOnePersonRefuses() {
        readyThread();
        when(messages.findThreadMessages(anyLong(), any(), any(), any(), any()))
                .thenReturn(List.of(turn("First", "U1", 55L), turn("Second", "U2", 56L)));
        assertThat(source.hasOtherWriters(source.pin(item, null), Set.of(slackPerson("U1"))))
                .isTrue();
    }

    @Test
    void shouldAnswerAsForConsentThatIsNotActiveWhenOnlyTheRefusingPersonWroteInTheThread() {
        readyThread();
        var pinned = source.pin(item, null);
        when(messages.countReadableTurns(7L, "T1", "C1", "1700000000.000000")).thenReturn(0L);
        var withoutConsent = catchThrowableOfType(ItemCaptureException.class, () -> source.pin(item, null));

        assertThat(catchThrowableOfType(
                        ItemCaptureException.class, () -> source.hasOtherWriters(pinned, Set.of(slackPerson("U1")))))
                .hasMessage(withoutConsent.getMessage())
                .returns(ItemCaptureCode.CONSENT_WITHHELD, ItemCaptureException::code)
                .returns(withoutConsent.code(), ItemCaptureException::code);
    }

    private static PersonIdentity slackPerson(String user) {
        return new PersonIdentity(3L, user, "T1");
    }

    @Test
    void aNativeBotDoesNotReceiveAnAuthorAccountRole() {
        readyThread();
        when(messages.findThreadMessages(anyLong(), any(), any(), any(), any()))
                .thenReturn(List.of(turn("First", "U1", 55L), turn("Bot reply", "B1", null)));
        assertThat(source.pin(item, null).roles())
                .singleElement()
                .satisfies(role -> assertThat(role.identity().subject()).isEqualTo("U1"));
    }

    @Test
    void shouldSayAThreadFromAnotherWorkspaceIsNotVisibleThere() {
        readyThread();
        assertCode(new ItemRef(8L, 41L, ThreadEvents.THREAD, 21L), ItemCaptureCode.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldSayAThreadOfADisconnectedTeamIsNotVisible() {
        readyThread();
        when(connections.findUse(7L, 21L)).thenReturn(NO_MESSAGE_USE);
        assertCode(item, ItemCaptureCode.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldSayAThreadIsNotReadyWhileSlackRefusesTheToken() {
        readyThread();
        when(connections.findUse(7L, 21L)).thenReturn(TOKEN_REFUSED);
        assertCode(item, ItemCaptureCode.SOURCE_NOT_READY);
        assertThat(source.refusedForNow(item)).isTrue();
    }

    @Test
    void shouldNotWaitForAThreadThatNoAcceptedTokenShowsAgain() {
        readyThread();
        assertThat(source.refusedForNow(item)).isFalse();
        when(connections.findUse(7L, 21L)).thenReturn(TOKEN_REFUSED);
        when(threads.findConsentedCandidateRow(7L, 19L)).thenReturn(Optional.empty());
        assertThat(source.refusedForNow(item)).isFalse();
    }

    @Test
    void shouldSayAThreadWhoseChannelConsentEndedIsWithheldNotRemoved() {
        readyThread();
        when(threads.findConsentedCandidateRow(7L, 19L)).thenReturn(Optional.empty());
        assertCode(item, ItemCaptureCode.CONSENT_WITHHELD);
    }

    @Test
    void shouldSayAThreadIsNotReadyWhenATurnsWordsWereErasedAgain() {
        readyThread();
        when(messages.countWordlessTurns(7L, "T1", "C1", "1700000000.000000")).thenReturn(1L);
        assertCode(item, ItemCaptureCode.SOURCE_NOT_READY);
    }

    @Test
    void shouldSayAThreadWithAWithheldParticipantIsWithheld() {
        readyThread();
        when(messages.countReadableTurns(7L, "T1", "C1", "1700000000.000000")).thenReturn(1L);
        assertCode(item, ItemCaptureCode.CONSENT_WITHHELD);
    }

    @Test
    void shouldSayAThreadWithNoLiveMessageIsRemoved() {
        readyThread();
        when(messages.countLiveTurns(7L, "T1", "C1", "1700000000.000000")).thenReturn(0L);
        assertCode(item, ItemCaptureCode.ITEM_REMOVED);
    }

    @Test
    void shouldSayAThreadNoLongerStoredIsNotVisibleNotRemoved() {
        readyThread();
        when(threads.findByWorkspaceIdAndId(7L, 19L)).thenReturn(Optional.empty());
        assertCode(item, ItemCaptureCode.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldSayAThreadWhoseMessagesWereAllErasedIsNotVisible() {
        readyThread();
        var erased = new SlackThread();
        erased.setWorkspaceId(7L);
        erased.setSlackChannelId("C1");
        erased.setSlackThreadTs("1700000000.000000");
        when(threads.findByWorkspaceIdAndId(7L, 19L)).thenReturn(Optional.of(erased));
        assertCode(item, ItemCaptureCode.ITEM_NOT_VISIBLE);
    }

    private void assertCode(ItemRef ref, ItemCaptureCode code) {
        assertThatThrownBy(() -> source.pin(ref, null))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(code));
    }

    @Test
    void shouldPinTheActiveConnection() {
        readyThread();
        allowCapture();
        assertThat(source.permits(item, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
        var pinned = source.pin(item, null);
        assertThat(Objects.requireNonNull(pinned.integration()).providerAccountId())
                .isEqualTo("T1");
        assertThat(Objects.requireNonNull(pinned.integration()).connectionId()).isEqualTo(21L);
    }

    @Test
    void shouldNotCreateAnIdentityNamespaceWhilePinningAThread() {
        readableThread();
        when(providers.findServerId("SLACK", "https://slack.com")).thenReturn(Optional.empty());
        assertCode(item, ItemCaptureCode.ITEM_NOT_VISIBLE);
        verify(providers, never()).resolveServerId("SLACK", "https://slack.com");
        verify(messages, never()).findThreadMessages(anyLong(), any(), any(), any(), any());
    }

    @Test
    void shouldAdvertiseOnlyPrivateDestinations() {
        var descriptor = new ThreadItemDescriptor();
        assertThat(descriptor.copyCapabilities())
                .containsExactlyInAnyOrder(CopyCapability.CONVERSATION, CopyCapability.PRACTICE_PAGE);
    }

    private static SlackThreadMessageRow turn(String text, String author, @Nullable Long accountId) {
        return new SlackThreadMessageRow(
                1L,
                Set.of("Second", "Bot reply").contains(text) ? "1700000001.000000" : "1700000000.000000",
                "T1",
                author,
                accountId,
                text,
                null);
    }

    @ParameterizedTest
    @EnumSource(SourceUsePurpose.class)
    void shouldPermitCurrentThreadAccessWithoutLoadingAnyMessageText(SourceUsePurpose purpose) {
        readableThread();
        assertThat(source.kinds()).containsExactly(ThreadEvents.THREAD);
        assertThat(source.permits(item, purpose)).isTrue();
        verify(messages, never()).findThreadMessages(anyLong(), any(), any(), any(), any());
    }

    @Test
    void shouldRefuseThreadAccessWhenAnyNativeParticipantIsNoLongerReadable() {
        readableThread();
        when(messages.countReadableTurns(7L, "T1", "C1", "1700000000.000000")).thenReturn(1L);
        assertThat(source.permits(item, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
        when(messages.countReadableTurns(7L, "T1", "C1", "1700000000.000000")).thenReturn(2L);
        assertThat(source.permits(item, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
        when(connections.findUse(7L, 21L)).thenReturn(NO_MESSAGE_USE);
        assertThat(source.permits(item, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
        assertThat(source.permits(
                        new ItemRef(8L, 41L, ThreadEvents.THREAD, 21L), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
    }

    @Test
    void shouldReadAThreadWhenOnlyAnAuthorsAiChoiceHidesATurn() {
        readableThread();
        var human = SourceReadAudience.HUMAN_RECORDED_STANDING;
        // One author chose No AI: every AI read sees one of two live turns, the human standing sees both.
        when(messages.countReadableTurns(7L, "T1", "C1", "1700000000.000000")).thenReturn(1L);
        when(messages.countVisibleTurns(7L, "T1", "C1", "1700000000.000000")).thenReturn(2L);
        for (var purpose : SourceUsePurpose.values()) {
            assertThat(source.permits(item, purpose)).isTrue();
            assertThat(source.permits(item, purpose, SourceReadAudience.PROCESSING))
                    .isTrue();
        }
        // Both authors chose No AI: nothing is left to process, and the human standing stays.
        when(messages.countReadableTurns(7L, "T1", "C1", "1700000000.000000")).thenReturn(0L);
        for (var purpose : SourceUsePurpose.values())
            assertThat(source.permits(item, purpose)).isFalse();
        assertThat(source.permits(item, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, human))
                .isTrue();
        verify(messages, never()).findThreadMessages(anyLong(), any(), any(), any(), any());

        // A turn that visibility hides (opt-out, tombstone, erasure, paused channel) hides the thread here too.
        when(messages.countVisibleTurns(7L, "T1", "C1", "1700000000.000000")).thenReturn(1L);
        assertThat(source.permits(item, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, human))
                .isFalse();
        when(messages.countVisibleTurns(7L, "T1", "C1", "1700000000.000000")).thenReturn(2L);
        when(messages.countLiveTurns(7L, "T1", "C1", "1700000000.000000")).thenReturn(0L);
        when(messages.countVisibleTurns(7L, "T1", "C1", "1700000000.000000")).thenReturn(0L);
        assertThat(source.permits(item, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, human))
                .isFalse();
        when(messages.countLiveTurns(7L, "T1", "C1", "1700000000.000000")).thenReturn(2L);
        when(messages.countVisibleTurns(7L, "T1", "C1", "1700000000.000000")).thenReturn(2L);
        when(connections.findUse(7L, 21L)).thenReturn(NO_MESSAGE_USE);
        assertThat(source.permits(item, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, human))
                .isFalse();
        when(connections.findUse(7L, 21L)).thenReturn(messageUse(connection("T1", 21L)));
        when(threads.findConsentedCandidateRow(7L, 19L)).thenReturn(Optional.empty());
        assertThat(source.permits(item, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, human))
                .isFalse();
        assertThat(source.permits(
                        new ItemRef(8L, 41L, ThreadEvents.THREAD, 21L),
                        SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY,
                        human))
                .isFalse();
    }

    @Test
    void shouldRejectAnUnboundThreadAndAnotherImportOfTheSameTeam() {
        var candidate = readableThread();
        var unbound = new ItemRef(7L, 41L, ThreadEvents.THREAD, null);
        assertCode(unbound, ItemCaptureCode.ITEM_NOT_VISIBLE);
        when(candidate.getConnectionId()).thenReturn(22L);
        assertCode(item, ItemCaptureCode.ITEM_NOT_VISIBLE);
        verifyNoInteractions(messages);
    }

    @Test
    void shouldRefuseThreadAccessWhenTheOwningTeamDiffersFromTheActiveConnection() {
        when(connections.findUse(7L, 21L)).thenReturn(messageUse(connection("T1", 21L)));
        var candidate = mock(SlackThreadRepository.SettledCandidateRow.class);
        when(candidate.getConnectionId()).thenReturn(21L);
        when(candidate.getSlackTeamId()).thenReturn("T2");
        when(threads.findConsentedCandidateRow(7L, 19L)).thenReturn(Optional.of(candidate));
        assertThat(source.permits(item, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();
        verifyNoInteractions(messages);
    }
}
