package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ConversationAuthorization;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ConversationAuthorization.OnBusy;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ConversationAuthorization.Recheck;
import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExportSources;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.NativeId;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class PersonalSessionOperationsTest {
    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");

    private final JsonMapper json = new JsonMapper();
    private final RuntimeClient runtime = mock(RuntimeClient.class);
    private final PersonalSessionAbsorption absorption = mock(PersonalSessionAbsorption.class);
    private final ConversationAuthorization authorization = mock(ConversationAuthorization.class);
    private final Removals removals = mock(Removals.class);
    private final SessionRecordRepository sessions = mock(SessionRecordRepository.class);
    private final PrivacyJournal journal = mock(PrivacyJournal.class);
    private final ExportSources exports = mock(ExportSources.class);
    private final OwnerScope owners = mock(OwnerScope.class);
    private final PersonalSessionOperations operations = new PersonalSessionOperations(
            absorption,
            runtime,
            authorization,
            removals,
            new TransactionTemplate(mock(PlatformTransactionManager.class)),
            mock(ConversationAdmission.class),
            sessions,
            journal,
            exports,
            owners,
            Clock.systemUTC(),
            json);

    @BeforeEach
    void thePersonLeft() {
        when(removals.holdForAccount(7, Removals.AccountWrite.CONTENT)).thenReturn(true);
        when(authorization.holdMember(eq(7L), eq(11L), any())).thenReturn(Recheck.STALE);
        when(runtime.post(any(), anyLong(), any(), any(), any(), any()))
                .thenReturn(json.readTree("{\"ok\":true,\"value\":{\"position\":4}}"));
    }

    private PersonalSessionOperations.ConversationPositionDTO edit(@Nullable String text) {
        return operations.submit(11, 7, "key", AT, operations.input("edited").put("text", text));
    }

    private static void refused(HttpStatus status, ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(status));
    }

    @Test
    void shouldTakeOnlyADeletionFromAPersonWhoLeft() {
        when(sessions.existsByWorkspaceIdAndAddress(11, "personal:11/7")).thenReturn(true);
        refused(HttpStatus.FORBIDDEN, () -> edit("New words"));
        verify(runtime, never()).post(any(), anyLong(), any(), any(), any(), any());
        assertThat(edit(null).position()).isEqualTo(4);
        verify(runtime).post(eq("event"), eq(11L), eq("session:personal:11/7"), eq("account:7"), eq("key"), any());
        verify(sessions, never()).record(any(), anyLong(), any(), any());
    }

    @Test
    void shouldStoreTheFactOfADeletionBeforeTheWordsGoAndEndTheReadyExportAfter() {
        when(authorization.holdMember(eq(7L), eq(11L), any())).thenReturn(Recheck.CURRENT);
        operations.submit(
                11,
                7,
                "key",
                AT,
                operations
                        .input("mark")
                        .put("conversation", "main")
                        .put("message", "m-1")
                        .put("op", "erase"));
        var order = inOrder(journal, runtime, owners, exports);
        order.verify(journal)
                .record(
                        PrivacyJournalKind.CONVERSATION_DELETED,
                        Map.of(
                                "workspaceId",
                                11L,
                                "accountId",
                                7L,
                                "through",
                                AT,
                                "conversation",
                                new NativeId("main"),
                                "message",
                                new NativeId("m-1")));
        order.verify(runtime).post(eq("event"), eq(11L), any(), any(), any(), any());
        // Without its owner, the change finds no export.
        order.verify(owners).ofJob(7);
        order.verify(exports).changed(7);

        operations.submit(
                11,
                7,
                "all",
                AT,
                operations.input("conversation").put("id", "main").put("op", "erase"));
        verify(journal)
                .record(
                        PrivacyJournalKind.CONVERSATION_DELETED,
                        Map.of(
                                "workspaceId",
                                11L,
                                "accountId",
                                7L,
                                "through",
                                AT,
                                "conversation",
                                new NativeId("main")));
    }

    @Test
    void shouldEndTheReadyExportWhenTheAnswerOfADeletionIsLost() {
        when(authorization.holdMember(eq(7L), eq(11L), any())).thenReturn(Recheck.CURRENT);
        when(runtime.post(any(), anyLong(), any(), any(), any(), any()))
                .thenReturn(json.readTree("{\"ok\":false,\"reason\":\"unavailable\"}"));

        refused(HttpStatus.SERVICE_UNAVAILABLE, () -> edit("New words"));

        verify(exports).changed(7);
    }

    @Test
    void shouldRefuseAChangeThatTheSessionRefusesAsStale() {
        when(authorization.holdMember(eq(7L), eq(11L), any())).thenReturn(Recheck.CURRENT);
        when(runtime.post(any(), anyLong(), any(), any(), any(), any()))
                .thenReturn(json.readTree("{\"ok\":false,\"reason\":\"conflict\"}"));

        refused(HttpStatus.CONFLICT, () -> edit("New words"));
    }

    @Test
    void shouldStoreNoFactOfAVoteAndEndTheExportAfterAnEdit() {
        when(authorization.holdMember(eq(7L), eq(11L), any())).thenReturn(Recheck.CURRENT);
        operations.submit(
                11,
                7,
                "key",
                AT,
                operations
                        .input("mark")
                        .put("conversation", "main")
                        .put("message", "m-1")
                        .put("op", "up"));
        verify(exports, never()).changed(anyLong());
        edit("New words");
        verify(exports).changed(7);
        operations.submit(
                11, 7, "key", AT, operations.input("note").put("id", "n-1").putNull("text"));
        verify(exports, times(2)).changed(7);
        verifyNoInteractions(journal);
    }

    @Test
    void shouldReadNothingWithoutACurrentMembership() {
        refused(HttpStatus.FORBIDDEN, () -> operations.inspect(11, 7, json.createObjectNode()));
        when(authorization.holdMember(eq(7L), eq(11L), any())).thenReturn(Recheck.BUSY);
        refused(HttpStatus.SERVICE_UNAVAILABLE, () -> operations.inspect(11, 7, json.createObjectNode()));
        verify(runtime, never()).post(any(), anyLong(), any(), any(), any(), any());
    }

    @Test
    void shouldShowNothingWhenTheMembershipEndsDuringTheRead() {
        when(authorization.holdMember(eq(7L), eq(11L), any())).thenReturn(Recheck.CURRENT, Recheck.STALE);
        refused(HttpStatus.FORBIDDEN, () -> operations.inspect(11, 7, json.createObjectNode()));
    }

    /** The person saves a setting in another tab, which holds their membership for a moment. */
    @Test
    void shouldCheckAgainWhileAnotherRequestHoldsTheMembership() {
        when(authorization.holdMember(7, 11, OnBusy.RETRY)).thenReturn(Recheck.BUSY, Recheck.BUSY, Recheck.CURRENT);
        assertThat(edit("New words").position()).isEqualTo(4);
        verify(sessions).record(any(), eq(11L), any(), any());
        verify(authorization, never()).holdMember(7, 11, OnBusy.FAIL_WORK);
    }

    /** A refusal before the send leaves no trace, so the same request can come again. */
    @Test
    void shouldRecordAndSendNothingWhileTheMembershipIsHeld() {
        when(authorization.holdMember(eq(7L), eq(11L), any())).thenReturn(Recheck.BUSY);
        refused(HttpStatus.SERVICE_UNAVAILABLE, () -> edit("New words"));
        verify(sessions, never()).record(any(), anyLong(), any(), any());
        verify(runtime, never()).post(any(), anyLong(), any(), any(), any(), any());
    }

    /** The session has the message, so a row that is held afterwards does not make it a failure. */
    @Test
    void shouldAnswerWithThePositionOfAMessageThatTheSessionTook() {
        when(authorization.holdMember(eq(7L), eq(11L), any())).thenReturn(Recheck.CURRENT, Recheck.BUSY);
        assertThat(edit("New words").position()).isEqualTo(4);
        verify(runtime).post(eq("event"), eq(11L), any(), any(), eq("key"), any());
    }

    @Test
    void shouldMakeNoSessionForADeletionAndWaitForAnAccountClaim() {
        assertThat(edit(null).position()).isZero();
        when(sessions.existsByWorkspaceIdAndAddress(11, "personal:11/7")).thenReturn(true);
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE))
                .when(absorption)
                .check(11, 7);
        refused(HttpStatus.SERVICE_UNAVAILABLE, () -> edit(null));
        verify(runtime, never()).post(any(), anyLong(), any(), any(), any(), any());
    }
}
