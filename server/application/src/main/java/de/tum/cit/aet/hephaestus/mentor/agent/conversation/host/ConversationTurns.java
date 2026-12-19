package de.tum.cit.aet.hephaestus.mentor.agent.conversation.host;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.sandbox.TurnAttempt;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.turn.TurnRunsAdapter;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationAccess;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;
import java.io.Serial;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;

/** Reads the turn held by a sandbox's current run. No turn state lives in the gateway replica. */
@RequiredArgsConstructor
public class ConversationTurns {
    static final String COULD_NOT_FINISH = "Hephaestus could not finish this reply. Try again.";
    static final String MODEL_STOPPED_ANSWERING =
            "Hephaestus's AI model stopped responding, so Hephaestus could not finish this reply. Try again in a moment.";

    public enum Stop {
        DEVELOPER,
        DEADLINE
    }

    public static final class StopException extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        private final Stop reason;

        StopException(Stop reason) {
            super("The turn attempt must stop: " + reason.name().toLowerCase(Locale.ROOT), null, false, false);
            this.reason = reason;
        }

        public Stop reason() {
            return reason;
        }
    }

    private final ConversationTurnAccess rows;
    private final ConversationAccess conversations;
    private final PersonDataWriteFence writeFence;
    private final PersonDataCopyFence copyFence;
    private final AgentRuns runs;
    private final ConversationTurnService turns;
    private final AgentSandboxes sandboxes;
    private final TransactionTemplate transactions;

    /**
     * Takes the fences of a claim or a gateway write, before any row lock: a person erasure holds the copy fence
     * exclusively while it changes the account and revokes the sandbox, and an erasure of what the workspace's turns read
     * holds the context fence from before it selects until its revocation commits. A busy fence answers {@code 503}: the
     * host asks again, and after the erasure commits it finds its sandbox revoked.
     */
    public void beforeWrite(AgentSandboxes.LiveSandbox sandbox) {
        if (!copyFence.tryHoldForCapture()) throw busy();
        if (sandbox.kind() != AgentSandboxKind.CONVERSATION
                || !sandbox.subjectKey().startsWith("conversation:"))
            throw new IllegalArgumentException("A turn belongs to a conversation sandbox");
        UUID conversationId = UUID.fromString(sandbox.subjectKey().substring("conversation:".length()));
        var account = conversations.findAccountId(sandbox.workspaceId(), conversationId);
        // A suppressed or erased account can still end its run. The domain end omits its person data.
        account.ifPresent(accountId -> {
            var _ = writeFence.holdForAccountWrite(accountId);
            conversations.shareHistory(sandbox.workspaceId(), accountId);
        });
        if (!conversations.tryShareContext(sandbox.workspaceId())) throw busy();
    }

    static ErrorResponseException busy() {
        var busy = new ErrorResponseException(HttpStatus.SERVICE_UNAVAILABLE);
        busy.setDetail("Conversation context is changing. Try again.");
        busy.getHeaders().set("Retry-After", "1");
        return busy;
    }

    /**
     * Checks the subject and current lease in the transaction that writes a tool's proposal. It holds the sandbox, turn
     * and run rows until it commits, so the run's renewal and the reaper wait for it: only short checked writes belong
     * here. A read that can take longer, such as the turn's context, uses {@link #read}.
     */
    public <T> T write(SandboxRun run, boolean ending, Function<TurnAttempt, T> proposal) {
        return write(run, ending, false, proposal);
    }

    /**
     * As {@link #write(SandboxRun, boolean, Function)}; with {@code carriesSource}, the handoff sends context or
     * repository content after it commits, so it marks the sandbox, which then serves no later run ({@link
     * AgentSandboxes#hold}).
     */
    <T> T write(SandboxRun run, boolean ending, boolean carriesSource, Function<TurnAttempt, T> proposal) {
        return Objects.requireNonNull(transactions.execute(status -> {
            if (!run.kind().conversation() || run.sandbox().kind() != AgentSandboxKind.CONVERSATION)
                throw new StaleRunException(run.fence());
            beforeWrite(run.sandbox());
            if (!sandboxes.hold(run.sandbox(), carriesSource)) throw new StaleRunException(run.fence());
            if (turns.lockByRun(run.fence().workspaceId(), run.fence().runId()).isEmpty())
                throw new StaleRunException(run.fence());
            runs.requireCurrent(run.fence());
            return proposal.apply(held(run, ending));
        }));
    }

    /**
     * Reads for the run's attempt without holding the sandbox, turn or run row while the read runs, as {@code GET
     * …/context} requires ({@link de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunKind#context}). A context build can
     * take longer than the run's lease, and the renewal and the reaper lock the run's row. The fences and the lease are
     * checked in a short transaction before the read and again after it. The read runs outside any transaction, so each
     * part opens its own and holds its locks only as long as that part reads. An erasure of what the workspace's turns
     * read that commits during the read revokes the sandbox, so the second check refuses it, and one that runs during the
     * second check holds the context fence, so that check answers {@code 503} ({@link #beforeWrite}). No read that an
     * erasure overtook is answered.
     */
    public <T> T read(SandboxRun run, Function<TurnAttempt, T> reader) {
        return read(run, reader, (turn, value) -> {}, value -> false);
    }

    /**
     * As {@link #read(SandboxRun, Function)}, with {@code admit} in the second check. When {@code carriesSource} holds
     * for the value, the second check marks the sandbox ({@link #write(SandboxRun, boolean, boolean, Function)}).
     */
    <T> T read(
            SandboxRun run,
            Function<TurnAttempt, T> reader,
            BiConsumer<TurnAttempt, T> admit,
            Predicate<T> carriesSource) {
        TurnAttempt turn = write(run, false, held -> held);
        T value = reader.apply(turn);
        write(run, false, carriesSource.test(value), held -> {
            if (attemptOf(run).startedAt() == null) throw new StaleRunException(run.fence());
            admit.accept(held, value);
            return held;
        });
        return value;
    }

    /**
     * The attempt that a sandbox's run drives, while the run's claim holds it: what its tools act for.
     *
     * @param ending whether the call ends the attempt, which a stop or a passed work deadline still allows
     * @throws StaleRunException when the claim no longer holds the run, or its turn ended
     * @throws StopException when the attempt must stop, for a call that does not end it
     */
    public TurnAttempt held(SandboxRun run, boolean ending) {
        ConversationTurnAccess.RunAttempt held = attemptOf(run);
        if (!ending) {
            if (stopped(held)) throw new StopException(Stop.DEVELOPER);
            Instant deadline = held.deadline();
            if (deadline == null) throw new IllegalStateException("A started turn's run has a deadline");
            // The run ends a grace after the work deadline, so its holder can still end what it wrote.
            if (!runs.conversationDeadlineClock().isBefore(deadline.minus(TurnRunsAdapter.GRACE)))
                throw new StopException(Stop.DEADLINE);
        }
        AgentRunFence fence = run.fence();
        return new TurnAttempt(
                held.id(), fence.workspaceId(), held.accountId(), held.conversationId(), fence.epoch(), fence.runId());
    }

    /** When the run's attempt must have done its work: its run's deadline, less the grace to end what it wrote. */
    public Instant workDeadline(SandboxRun run) {
        Instant deadline = attemptOf(run).deadline();
        if (deadline == null) throw new IllegalStateException("A started turn's run has a deadline");
        return deadline.minus(TurnRunsAdapter.GRACE);
    }

    /** The run start and physical sandbox reuse, for the first-token metric. */
    public AgentSandboxes.RunStart start(SandboxRun run) {
        return sandboxes.start(run.sandbox(), run.fence()).orElseThrow(() -> new StaleRunException(run.fence()));
    }

    private ConversationTurnAccess.RunAttempt attemptOf(SandboxRun run) {
        AgentRunFence fence = run.fence();
        return rows.runAttempt(fence.workspaceId(), fence.runId(), fence.epoch())
                .orElseThrow(() -> new StaleRunException(fence));
    }

    private static boolean stopped(ConversationTurnAccess.RunAttempt held) {
        return held.status() == ConversationTurn.Status.STOPPED;
    }
}
