package de.tum.cit.aet.hephaestus.agentruns.gateway;

import de.tum.cit.aet.hephaestus.agentruns.gateway.route.SandboxRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.ReadsContext;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SourceCarrierSandboxes;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/**
 * The routes of one run that a sandbox holds (ADR 0079 § Gateway API): its context, its lease and its end. Each takes
 * a {@link SandboxRun}, so it answers only the sandbox of the run's own subject. The sandbox is the run's only writer:
 * nothing else renews its lease.
 */
@SandboxRoute
@RestController
@RequestMapping("/internal/agent/runs/{runId}")
@PreAuthorize("isAuthenticated()")
@ConditionalOnAgentRuntime
@Profile("!specs & !cds-training")
public class AgentRunController {

    /** The end of a sandbox whose network policy did not hold, as its driver sends it. */
    static final String UNISOLATED = "unisolated";

    private final AgentRuns runs;
    private final AgentSandboxes sandboxes;
    private final TransactionTemplate transactions;
    private final Map<AgentRunKind, SandboxRunKind> kinds;
    private final SourceCarrierSandboxes carriers;

    public AgentRunController(
            AgentRuns runs,
            AgentSandboxes sandboxes,
            TransactionTemplate transactions,
            List<SandboxRunKind> kinds,
            SourceCarrierSandboxes carriers) {
        this.runs = runs;
        this.sandboxes = sandboxes;
        this.transactions = transactions;
        this.kinds = SandboxRunKind.byKind(kinds);
        this.carriers = carriers;
    }

    /** The run's context, as its kind's loop reads it. */
    @GetMapping("/context")
    @ReadsContext
    public JsonNode context(SandboxRun run) {
        var kind = kind(run);
        if (!runs.isCurrent(run.fence().run(), run.fence().epoch())) throw new StaleRunException(run.fence());
        return kind.context(run);
    }

    /** Extends the run's lease; the sandbox renews it as long as it works. */
    @PostMapping("/lease")
    public Lease lease(SandboxRun run) {
        Instant leasedUntil = Objects.requireNonNull(transactions.execute(status -> runs.renew(run.fence())))
                .orElseThrow(() -> new StaleRunException(run.fence()));
        return new Lease(leasedUntil);
    }

    /**
     * Ends the run, or hands it on. A run that this claim already ended answers as ended. A sandbox whose network
     * policy did not hold ends its run as {@code unisolated}: the run is handed on and the sandbox taken back in one
     * transaction, also when the run had moved on already, because the sandbox is unsafe whatever its run.
     * A report draft that hands on also returns its sandbox, so the slot can serve another report.
     */
    @PostMapping("/end")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void end(SandboxRun run, @Valid @RequestBody End request) {
        var kind = kind(run);
        boolean draft = run.kind() == AgentRunKind.DRAFT_REPORT;
        boolean unisolated = UNISOLATED.equals(request.outcome());
        var outcome = unisolated
                ? SandboxRunKind.Outcome.HANDED_ON
                : Arrays.stream(SandboxRunKind.Outcome.values())
                        .filter(candidate -> candidate.value().equals(request.outcome()))
                        .findFirst()
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown outcome"));
        var carrying = new AtomicBoolean();
        boolean held = Boolean.TRUE.equals(transactions.execute(status -> {
            kind.beforeWrite(run.sandbox());
            if (unisolated) sandboxes.revoke(run.sandbox(), AgentSandboxes.Revocation.UNISOLATED);
            boolean ended = kind.end(run, outcome, request.cause(), request.answer());
            if (ended && draft && outcome == SandboxRunKind.Outcome.HANDED_ON && !unisolated)
                sandboxes.revoke(run.sandbox(), AgentSandboxes.Revocation.DRAFT_REQUEUED);
            carrying.set(ended && carriers.carries(run.sandbox()));
            return ended;
        }));
        if (draft) sandboxes.deleteRevoked(run.sandbox());
        // The run's end is the sandbox's last call for this run, and it serves one run at a time: retiring it now cuts
        // no run, and the subject's next sandbox boots while the developer reads the answer.
        if (carrying.get()) carriers.retire(run.sandbox());
        if (!held) throw new StaleRunException(run.fence());
    }

    private SandboxRunKind kind(SandboxRun run) {
        var kind = kinds.get(run.kind());
        if (kind == null || kind.sandbox() != run.sandbox().kind())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return kind;
    }

    /** @param leasedUntil when the lease ends unless the sandbox renews it again */
    public record Lease(Instant leasedUntil) {}

    /**
     * @param outcome {@code completed}, {@code handed_on} or {@code unisolated}
     * @param cause the hand-on cause that the server answered a composition loop's close, or the crash of a review
     *     program; {@code null} for none
     */
    public record End(
            @NotBlank String outcome,
            @Nullable String cause,
            @Nullable @Size(max = 24_000) String answer) {
        public End(String outcome, @Nullable String cause) {
            this(outcome, cause, null);
        }
    }
}
