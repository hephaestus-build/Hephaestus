package de.tum.cit.aet.hephaestus.agentruns.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.authority.AuthorizationStamp;
import de.tum.cit.aet.hephaestus.accounts.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusal;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class AgentRunAuthorityTest extends BaseUnitTest {

    private static final AgentRunFence FENCE = new AgentRunFence(UUID.randomUUID(), 7, 2);
    private static final Members.Work WORK = new Members.Work(
            7, new Members.People(Set.of(3L)), ServingUse.PERSONAL_QUESTION, Instant.parse("2026-01-01T00:00:00Z"));
    private static final ServingAnswer LEFT = new ServingAnswer.Ended(ServingAnswer.EndReason.LEFT_SINCE);

    static Stream<Arguments> answers() {
        return Stream.of(
                Arguments.of(new ServingAnswer.Go(Set.of(DataHandlingTier.values())), null),
                Arguments.of(new ServingAnswer.Wait(ServingAnswer.WaitReason.BUSY), null),
                Arguments.of(
                        new ServingAnswer.Wait(ServingAnswer.WaitReason.PAUSED),
                        AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED),
                Arguments.of(LEFT, AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED),
                Arguments.of(
                        new ServingAnswer.Ended(ServingAnswer.EndReason.NOT_ACTIVE),
                        AuthorityRefusal.Reason.ACCOUNT_AUTHORITY_NARROWED));
    }

    @ParameterizedTest
    @MethodSource("answers")
    void shouldLetTheRunGoOnOnlyWhenItsWorkMayGoOn(ServingAnswer answer, AuthorityRefusal.@Nullable Reason refused) {
        var runs = mock(AgentRuns.class);
        var run = mock(AgentRun.class);
        when(run.getKind()).thenReturn(AgentRunKind.TURN);
        when(run.getAuthorizationStamp()).thenReturn(new AuthorizationStamp(0));
        when(runs.find(FENCE.run())).thenReturn(Optional.of(run));
        var members = mock(Members.class);
        when(members.mayServe(WORK)).thenReturn(answer);
        var handler = handler();
        var authority = new AgentRunAuthority(
                runs,
                members,
                mock(AccountGenerations.class),
                mock(TransactionTemplate.class),
                new SimpleMeterRegistry(),
                List.of(handler));

        if (refused == null)
            assertThatCode(() -> authority.check(FENCE, AuthorityBoundary.MODEL_DISPATCH))
                    .doesNotThrowAnyException();
        else
            assertThatThrownBy(() -> authority.check(FENCE, AuthorityBoundary.MODEL_DISPATCH))
                    .isInstanceOfSatisfying(
                            AuthorityRefusedException.class,
                            thrown -> assertThat(thrown.refusal().reason()).isEqualTo(refused));
    }

    private static WorkspaceRunHandler handler() {
        var handler = mock(WorkspaceRunHandler.class);
        when(handler.kind()).thenReturn(AgentRunKind.TURN);
        when(handler.work(FENCE.run())).thenReturn(Optional.of(WORK));
        return handler;
    }

    @Test
    void shouldRefuseANarrowedRunOnACheckWithoutEndingIt() {
        var runs = mock(AgentRuns.class);
        var run = mock(AgentRun.class);
        when(run.getKind()).thenReturn(AgentRunKind.TURN);
        when(run.getAuthorizationStamp()).thenReturn(new AuthorizationStamp(0));
        when(runs.find(FENCE.run())).thenReturn(Optional.of(run));
        var members = mock(Members.class);
        var accounts = mock(AccountGenerations.class);
        when(members.mayServe(WORK)).thenReturn(LEFT);
        var handler = handler();
        var transactions = mock(TransactionTemplate.class);
        var authority = new AgentRunAuthority(
                runs, members, accounts, transactions, new SimpleMeterRegistry(), List.of(handler));

        assertThatThrownBy(() -> authority.check(FENCE, AuthorityBoundary.CONTEXT_READ))
                .isInstanceOf(AuthorityRefusedException.class);
        verifyNoInteractions(transactions);
        verify(handler, never()).refused(any(), anyInt(), any());
        verify(runs, never()).end(any(), any());
    }

    @Test
    void shouldLeaveTheRefusalAsTheAnswerWhenAFurtherRecheckAlreadyEndedTheRun() {
        var runs = mock(AgentRuns.class);
        var run = mock(AgentRun.class);
        when(runs.find(FENCE.run())).thenReturn(Optional.of(run));
        // The evidence folder's recheck ended the run: this claim no longer holds it.
        when(runs.isCurrent(FENCE.run(), FENCE.epoch())).thenReturn(false);
        var members = mock(Members.class);
        var accounts = mock(AccountGenerations.class);
        var handler = mock(WorkspaceRunHandler.class);
        var transactions = mock(TransactionTemplate.class);
        var authority = new AgentRunAuthority(
                runs, members, accounts, transactions, new SimpleMeterRegistry(), List.of(handler));
        var refused = new AuthorityRefusedException(new AuthorityRefusal(
                AuthorityBoundary.CONTEXT_READ, AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED));

        assertThatCode(() -> authority.endRefused(FENCE, refused)).doesNotThrowAnyException();
        verifyNoInteractions(transactions, handler);
        verify(runs, never()).end(any(), any());
    }

    @Test
    void shouldLeaveTheDomainUnchangedWhenAParallelRefusalEndedTheRunWhileThisOneWaitedForTheLock() {
        var runs = mock(AgentRuns.class);
        var run = mock(AgentRun.class);
        when(run.getKind()).thenReturn(AgentRunKind.TURN);
        when(run.getAuthorizationStamp()).thenReturn(new AuthorizationStamp(0));
        when(runs.find(FENCE.run())).thenReturn(Optional.of(run));
        // Current before the lock, ended by the other refusal once this one holds it.
        when(runs.isCurrent(FENCE.run(), FENCE.epoch())).thenReturn(true, false);
        var members = mock(Members.class);
        var accounts = mock(AccountGenerations.class);
        when(members.mayServe(WORK)).thenReturn(LEFT);
        var handler = handler();
        var status = mock(TransactionStatus.class);
        var transactions = mock(TransactionTemplate.class);
        when(transactions.execute(any()))
                .thenAnswer(call -> call.<TransactionCallback<?>>getArgument(0).doInTransaction(status));
        var authority = new AgentRunAuthority(
                runs, members, accounts, transactions, new SimpleMeterRegistry(), List.of(handler));

        assertThatThrownBy(() -> authority.require(FENCE, AuthorityBoundary.CONTEXT_READ))
                .isInstanceOf(StaleRunException.class);
        verify(handler).lock(FENCE.run());
        verify(handler, never()).refused(any(), anyInt(), any());
        verify(runs, never()).end(any(), any());
        verify(status).setRollbackOnly();
    }
}
