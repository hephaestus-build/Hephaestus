package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExportSources;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.NativeId;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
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
class MentorOperationsTest {
    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");

    private final JsonMapper json = new JsonMapper();
    private final RuntimeClient runtime = mock(RuntimeClient.class);
    private final MentorAbsorption absorption = mock(MentorAbsorption.class);
    private final AccountGenerations accounts = mock(AccountGenerations.class);
    private final Members members = mock(Members.class);
    private final Removals removals = mock(Removals.class);
    private final SessionRecordRepository sessions = mock(SessionRecordRepository.class);
    private final PrivacyJournal journal = mock(PrivacyJournal.class);
    private final ExportSources exports = mock(ExportSources.class);
    private final MentorOperations operations = new MentorOperations(
            absorption,
            runtime,
            accounts,
            members,
            removals,
            new TransactionTemplate(mock(PlatformTransactionManager.class)),
            mock(ConversationAdmission.class),
            sessions,
            journal,
            exports,
            mock(OwnerScope.class),
            Clock.systemUTC(),
            json);

    @BeforeEach
    void thePersonLeft() {
        when(removals.holdForAccount(7, Removals.AccountWrite.CONTENT)).thenReturn(true);
        when(accounts.holdActive(7)).thenReturn(new Hold.Held<>(1L));
        when(members.tryHold(11, 7)).thenReturn(WorkspaceLocks.Hold.INACTIVE);
        when(runtime.post(any(), anyLong(), any(), any(), any(), any()))
                .thenReturn(json.readTree("{\"ok\":true,\"value\":{\"position\":4}}"));
    }

    private MentorOperations.MentorPositionDTO edit(@Nullable String text) {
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
        when(sessions.existsByWorkspaceIdAndAddress(11, "mentor:11/7")).thenReturn(true);
        refused(HttpStatus.FORBIDDEN, () -> edit("New words"));
        verify(runtime, never()).post(any(), anyLong(), any(), any(), any(), any());
        assertThat(edit(null).position()).isEqualTo(4);
        verify(runtime).post(eq("event"), eq(11L), eq("session:mentor:11/7"), eq("account:7"), eq("key"), any());
        verify(sessions, never()).record(any(), anyLong(), any(), any());
    }

    @Test
    void shouldStoreTheFactOfADeletionBeforeTheWordsGoAndEndTheReadyExportAfter() {
        when(members.tryHold(11, 7)).thenReturn(WorkspaceLocks.Hold.ACTIVE);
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
        var order = inOrder(journal, runtime, exports);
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
    void shouldStoreNoFactOfAVoteAndEndTheExportAfterAnEdit() {
        when(members.tryHold(11, 7)).thenReturn(WorkspaceLocks.Hold.ACTIVE);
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
        verifyNoInteractions(journal);
    }

    @Test
    void shouldReadNothingForABlockedAccount() {
        when(members.tryHold(11, 7)).thenReturn(WorkspaceLocks.Hold.ACTIVE);
        when(accounts.holdActive(7)).thenReturn(Hold.missing());
        refused(HttpStatus.FORBIDDEN, () -> operations.inspect(11, 7, json.createObjectNode()));
        when(accounts.holdActive(7)).thenReturn(new Hold.Busy<>());
        refused(HttpStatus.SERVICE_UNAVAILABLE, () -> operations.inspect(11, 7, json.createObjectNode()));
        verify(runtime, never()).post(any(), anyLong(), any(), any(), any(), any());
    }

    @Test
    void shouldMakeNoSessionForADeletionAndWaitForAnAccountClaim() {
        assertThat(edit(null).position()).isZero();
        when(sessions.existsByWorkspaceIdAndAddress(11, "mentor:11/7")).thenReturn(true);
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE))
                .when(absorption)
                .check(11, 7);
        refused(HttpStatus.SERVICE_UNAVAILABLE, () -> edit(null));
        verify(runtime, never()).post(any(), anyLong(), any(), any(), any(), any());
    }
}
