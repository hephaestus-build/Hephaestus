package de.tum.cit.aet.hephaestus.agentruns.gateway;

import de.tum.cit.aet.hephaestus.agentruns.gateway.route.SandboxRoute;
import de.tum.cit.aet.hephaestus.agentruns.practice.ReviewEngineBuild;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunLease;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The pull of a sandbox: it asks for its subject's next run, and the gateway leases it to the sandbox (ADR 0079 §
 * Gateway API). The sandbox is the run's only writer from here on; every later call names the run and its epoch.
 */
@SandboxRoute
@RestController
@RequestMapping("/internal/agent")
@PreAuthorize("isAuthenticated()")
@ConditionalOnAgentRuntime
@Profile("!specs & !cds-training")
public class AgentNextController {
    private static final Logger log = LoggerFactory.getLogger(AgentNextController.class);

    public static final String REQUEST_STARTED_AT = "hephaestus.agent.gateway.requestStartedAtNanos";

    private final AgentSandboxes sandboxes;
    private final Map<AgentRunKind, SandboxRunKind> kinds;
    private final AgentReviewDrain drain;
    private final AgentNextWaits waits;

    public AgentNextController(
            AgentSandboxes sandboxes, List<SandboxRunKind> kinds, AgentReviewDrain drain, AgentNextWaits waits) {
        this.sandboxes = sandboxes;
        this.kinds = SandboxRunKind.byKind(kinds);
        this.drain = drain;
        this.waits = waits;
    }

    /**
     * The subject's next run, leased to this sandbox; {@code 204} when none came due while the request waited, and
     * {@code 410} when the sandbox was retired meanwhile, so its driver stops. Only the run kinds that this sandbox's
     * kind drives are offered, and each kind moves its domain row in the transaction of the lease.
     */
    @PostMapping("/next")
    @ApiResponse(responseCode = "200", description = "The run, leased to this sandbox", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "204", description = "No run came due while the request waited", content = @Content)
    @ApiResponse(
            responseCode = "410",
            description = "The sandbox was retired or has a different review engine",
            content = @Content)
    public ResponseEntity<Assignment> next(
            @AuthenticationPrincipal AgentSandboxes.LiveSandbox sandbox,
            @RequestHeader(value = "X-Review-Engine", required = false) @Nullable String engineBuild,
            @RequestAttribute(REQUEST_STARTED_AT) long startedAtNanos) {
        if (sandbox.kind() == AgentSandboxKind.REVIEW
                && !ReviewEngineBuild.CURRENT.digest().equals(engineBuild)) {
            String image =
                    engineBuild == null ? "missing" : ReviewEngineBuild.valid(engineBuild) ? engineBuild : "invalid";
            log.warn(
                    "Sandbox review engine differs from the server: sandboxBuild={}, serverBuild={}",
                    image,
                    ReviewEngineBuild.CURRENT.digest());
            return ResponseEntity.status(HttpStatus.GONE).build();
        }
        Set<AgentRunKind> offered = kinds.values().stream()
                .filter(kind -> kind.sandbox() == sandbox.kind())
                .map(SandboxRunKind::kind)
                .collect(Collectors.toUnmodifiableSet());
        return waits.claim(sandbox, offered, startedAtNanos, remaining -> lease(sandbox, offered, remaining))
                // A TURN binds its work deadline in claimed() on the conversation clock, so this field stays null for
                // it; its gateway writes and renewals enforce the stored deadline. Other runs carry the deadline that
                // their claim wrote.
                .map(lease -> ResponseEntity.ok(new Assignment(
                        lease.runId(), lease.epoch(), lease.kind(), lease.leasedUntil(), lease.deadline())))
                .orElseGet(() -> sandboxes.isLive(sandbox)
                        ? ResponseEntity.noContent().build()
                        : ResponseEntity.status(HttpStatus.GONE).build());
    }

    /** One claim of the subject's next run, while the drain admits claims. */
    private Optional<AgentRunLease> lease(
            AgentSandboxes.LiveSandbox sandbox, Set<AgentRunKind> offered, LongSupplier remaining) {
        return drain.claim(() -> sandboxes.lease(
                sandbox,
                offered,
                remaining,
                () -> kinds.values().stream()
                        .filter(kind -> kind.sandbox() == sandbox.kind())
                        .forEach(kind -> kind.beforeWrite(sandbox)),
                lease -> {
                    // The token filter restores the request scope after common advice records a failure.
                    MDC.put(StructuredLogKeys.RUN_ID, lease.runId().toString());
                    MDC.put(StructuredLogKeys.RUN_EPOCH, Integer.toString(lease.epoch()));
                    return Objects.requireNonNull(kinds.get(lease.kind())).claimed(sandbox, lease);
                }));
    }

    /**
     * @param epoch the lease's fencing number, which every later call of the run names
     * @param leasedUntil when the lease ends unless the sandbox renews it
     * @param deadline when the run ends whatever its lease; null for none
     */
    public record Assignment(
            UUID runId,
            int epoch,
            AgentRunKind kind,
            Instant leasedUntil,
            @Nullable Instant deadline) {}
}
