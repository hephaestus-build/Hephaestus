package de.tum.cit.aet.hephaestus.agentruns.run;

import de.tum.cit.aet.hephaestus.accounts.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusal;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The authorization recheck of a run (ADR 0134): a boundary asks {@link Members} whether the run's work may go on for the
 * people whom it serves. An answer outside a workspace compares its stamp with the account's current generation.
 * When authority narrowed since the work was requested, the run ends {@link AgentRunStopReason#AUTHORITY_CHANGED}
 * with its domain row, and the boundary refuses with the reason. A false cancellation is safe; work under authority
 * that ended is not.
 */
@Component
@ConditionalOnServerRole
@NamedInterface(name = "runs", propagate = false)
public class AgentRunAuthority {

    private static final Logger log = LoggerFactory.getLogger(AgentRunAuthority.class);

    private final AgentRuns runs;
    private final Members members;
    private final AccountGenerations accounts;
    private final TransactionTemplate transactions;
    private final MeterRegistry meters;
    private final List<AgentRunHandler> handlers;

    /**
     * @param handlers resolved on the first refusal: the handlers' own collaborators, such as the evidence folders of a
     *     review, recheck through this bean, and only a refusal needs a handler
     */
    AgentRunAuthority(
            AgentRuns runs,
            Members members,
            AccountGenerations accounts,
            TransactionTemplate transactions,
            MeterRegistry meters,
            @Lazy List<AgentRunHandler> handlers) {
        this.runs = runs;
        this.members = members;
        this.accounts = accounts;
        this.transactions = transactions;
        this.meters = meters;
        this.handlers = handlers;
        AuthorityRefusal.register(meters);
    }

    /**
     * Refuses when the run's authority narrowed, without ending the run: for a caller that holds a lease, a lock or a
     * transaction that ending the run would need. The route that it unwinds to ends the run with {@link #require}.
     *
     * @throws AuthorityRefusedException when authority narrowed since the work was requested
     */
    public void check(AgentRunFence fence, AuthorityBoundary boundary) {
        runs.find(fence.run())
                .flatMap(run -> refusal(run, fence.run(), boundary))
                .ifPresent(refused -> {
                    throw new AuthorityRefusedException(refused.refusal());
                });
    }

    /**
     * Ends the run after {@link #check} refused under a lease, a lock or a transaction that has since unwound. A recheck
     * further in, such as the evidence folder's, may have ended the run already: the answer is still the refusal, not
     * a lost claim, so the caller throws {@code refused} afterwards.
     */
    public void endRefused(AgentRunFence fence, AuthorityRefusedException refused) {
        try {
            require(fence, refused.refusal().boundary());
        } catch (AuthorityRefusedException | StaleRunException alreadyEnded) {
            // The refusal that the caller holds names the same boundary and reason.
        }
    }

    /**
     * Lets the claim go on past {@code boundary} while the run's authority holds. Otherwise it ends the run and its
     * domain row, and throws.
     *
     * @throws AuthorityRefusedException when authority narrowed since the work was requested
     * @throws StaleRunException when the claim no longer holds the run
     */
    public void require(AgentRunFence fence, AuthorityBoundary boundary) {
        AgentRun run = runs.find(fence.run())
                .filter(found -> runs.isCurrent(fence.run(), fence.epoch()))
                .orElseThrow(() -> new StaleRunException(fence));
        Optional<Refused> refusal = refusal(run, fence.run(), boundary);
        if (refusal.isEmpty()) return;
        Refused refused = refusal.orElseThrow();
        AgentRunHandler handler = handler(run.getKind());
        boolean ended = Boolean.TRUE.equals(transactions.execute(status -> {
            // The domain moves first, as the reaper moves it, while the run still reads as its holder left it.
            handler.lock(fence.run());
            // A parallel call of the same holder, or the reaper, may have ended the run while this one waited for the
            // lock: then this claim is stale, and nothing changes.
            if (!runs.isCurrent(fence.run(), fence.epoch())) {
                status.setRollbackOnly();
                return false;
            }
            if (handler instanceof RecheckedRunHandler owner)
                owner.refused(fence.run(), fence.epoch(), refused.cause());
            else handler.ended(fence.run(), fence.epoch(), AgentRunStopReason.AUTHORITY_CHANGED);
            if (runs.end(fence, AgentRunStopReason.AUTHORITY_CHANGED) == AgentRuns.EndOutcome.ENDED) return true;
            status.setRollbackOnly();
            return false;
        }));
        if (!ended) throw new StaleRunException(fence);
        refused.refusal().count(meters);
        log.atInfo()
                .addKeyValue("event.name", "agent.run.authority_refused")
                .addKeyValue(StructuredLogKeys.RUN_ID, fence.runId())
                .addKeyValue(StructuredLogKeys.RUN_EPOCH, fence.epoch())
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, fence.workspaceId())
                .addKeyValue("run.kind", run.getKind().name())
                .addKeyValue("authority.boundary", boundary.name())
                .addKeyValue("authority.reason", refused.refusal().reason().name())
                .log("Run refused at a boundary because its work may no longer go on; the run ended");
        throw new AuthorityRefusedException(refused.refusal());
    }

    /** @param cause the end that the run's owner may record, null when it is private or no end */
    private record Refused(AuthorityRefusal refusal, ServingAnswer.@Nullable EndReason cause) {}

    /**
     * The refusal for the run's stamp at {@code boundary}; empty while its authority holds. A report draft is instance
     * work: it belongs to no workspace and no person, and carries no authority to recheck. An account stamp holds while
     * the account on the run is active at the stamped generation. Every other run does work in a workspace: its {@link
     * RunOwner} answers, or its {@link WorkspaceRunHandler} names that work.
     */
    private Optional<Refused> refusal(AgentRun run, AgentRunRef ref, AuthorityBoundary boundary) {
        if (run.getKind() == AgentRunKind.DRAFT_REPORT) return Optional.empty();
        Long requested = run.getAuthorizationStamp().account();
        if (requested == null) {
            var handler = handler(run.getKind());
            if (handler instanceof RunOwner owner) return refusal(owner.mayGo(ref), boundary);
            var work = handler instanceof WorkspaceRunHandler owner
                    ? owner.work(ref).orElse(null)
                    : null;
            if (work == null)
                return Optional.of(new Refused(
                        new AuthorityRefusal(boundary, AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED), null));
            var answer = members.mayServe(work);
            var cause = answer instanceof ServingAnswer.Ended(var reason) ? reason : null;
            return narrowed(answer).map(reason -> new Refused(new AuthorityRefusal(boundary, reason), cause));
        }
        Long account = run.getAccountId();
        OptionalLong current = account == null ? OptionalLong.empty() : accounts.active(account);
        if (current.isPresent() && current.getAsLong() == requested) return Optional.empty();
        return Optional.of(
                new Refused(new AuthorityRefusal(boundary, AuthorityRefusal.Reason.ACCOUNT_AUTHORITY_NARROWED), null));
    }

    private static Optional<Refused> refusal(RunOwner.Answer answer, AuthorityBoundary boundary) {
        return switch (answer) {
            case RunOwner.Go _ -> Optional.empty();
            case RunOwner.Wait(var reason) ->
                narrowed(reason).map(narrowed -> new Refused(new AuthorityRefusal(boundary, narrowed), null));
            case RunOwner.End(var cause) ->
                Optional.of(new Refused(new AuthorityRefusal(boundary, narrowed(cause)), cause));
        };
    }

    /** The authority that the answer says is gone; empty while the run goes on. It tells nothing of an AI choice. */
    private static Optional<AuthorityRefusal.Reason> narrowed(ServingAnswer answer) {
        return switch (answer) {
            case ServingAnswer.Go _ -> Optional.empty();
            case ServingAnswer.Wait(var reason) -> narrowed(reason);
            case ServingAnswer.Ended(var reason) -> Optional.of(narrowed(reason));
            case ServingAnswer.PrivateEnd _ -> Optional.of(AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED);
        };
    }

    private static Optional<AuthorityRefusal.Reason> narrowed(ServingAnswer.WaitReason reason) {
        return switch (reason) {
            case BUSY -> Optional.empty();
            // A run does not wait for a workspace to come back.
            case PAUSED, CLOSING -> Optional.of(AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED);
        };
    }

    private static AuthorityRefusal.Reason narrowed(ServingAnswer.@Nullable EndReason cause) {
        return cause == ServingAnswer.EndReason.PERSON_GONE || cause == ServingAnswer.EndReason.NOT_ACTIVE
                ? AuthorityRefusal.Reason.ACCOUNT_AUTHORITY_NARROWED
                : AuthorityRefusal.Reason.WORKSPACE_AUTHORITY_NARROWED;
    }

    private AgentRunHandler handler(AgentRunKind kind) {
        return handlers.stream()
                .filter(candidate -> candidate.kind() == kind)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No handler for runs of kind " + kind));
    }
}
