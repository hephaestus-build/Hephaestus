package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallFence.Sent;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallSource;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.ConversationSandboxRevocations;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.ConversationSandboxRevocations.ModelCallAdmission;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationScopeFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TurnAttemptCallsTest extends BaseUnitTest {
    private static final long WORKSPACE = 7L;
    private static final UUID TURN = UUID.randomUUID();
    private static final UUID RUN = UUID.randomUUID();

    private final ConversationTurnAccess turns = mock(ConversationTurnAccess.class);
    private final ConversationScopeFence scopes = mock(ConversationScopeFence.class);
    private final ConversationSandboxRevocations revocations = mock(ConversationSandboxRevocations.class);
    private final TurnAttemptCalls calls =
            new TurnAttemptCalls(turns, scopes, revocations, mock(AgentRuns.class), mock(RunModelRoutes.class));

    /** A revocation that only holds its lock must not end the turn, and a revoked sandbox must not call. */
    @ParameterizedTest
    @CsvSource({"ADMITTED, true, SENT, 1", "ADMITTED, false, ENDED, 0", "ENDED, true, ENDED, 0", "BUSY, true, BUSY, 0"})
    void shouldSendOnlyWhileTheSandboxServesTheTurnAndItsLeaseHolds(
            ModelCallAdmission admission, boolean lease, Sent expected, int requests) {
        var scope = new ConversationScopeFence.Scope(WORKSPACE, 3L, 1L);
        when(turns.runningScope(WORKSPACE, TURN, 2, RUN)).thenReturn(Optional.of(scope));
        when(turns.hasLiveLease(WORKSPACE, TURN, 2, RUN)).thenReturn(lease);
        when(revocations.admitModelCall(WORKSPACE, RUN)).thenReturn(admission);
        when(scopes.admit(eq(scope), any(), any())).thenAnswer(call -> {
            if (!call.<BooleanSupplier>getArgument(1).getAsBoolean()) return false;
            call.<Runnable>getArgument(2).run();
            return true;
        });
        var sent = new AtomicInteger();

        assertThat(calls.send(
                        new CallAttempt(CallSource.TURN, TURN, 2, RUN, WORKSPACE),
                        new ModelTarget(UsageFundingSource.WORKSPACE, 11L, 12L, WORKSPACE),
                        sent::incrementAndGet))
                .isEqualTo(expected);
        assertThat(sent).hasValue(requests);
    }
}
