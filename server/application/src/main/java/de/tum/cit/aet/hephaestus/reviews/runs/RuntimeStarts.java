package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RestoreHold;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class RuntimeStarts {
    private static final Logger log = LoggerFactory.getLogger(RuntimeStarts.class);
    private final ReviewRunRepository runs;
    private final Workspaces workspaces;
    private final RunAuthority authority;
    private final ReviewRequestTransactions transactions;
    private final ReviewStart starts;
    private final PinnedEvidence evidence;
    private final RuntimeClient client;
    private final RunOutcomes outcomes;
    private final ReviewPermission permission;
    private final RestoreHold restore;
    private final RuntimeStartBody bodies;
    private final Clock clock;

    @OrganizationJob
    @Scheduled(fixedDelay = 2000)
    @SchedulerLock(name = "runtime-review-starts", lockAtMostFor = "PT2M", lockAtLeastFor = "PT1S")
    public void dispatch() {
        // The queue keeps its reviews. After a release each one passes the checks of its start again.
        if (restore.isUp()) return;
        // SwitchedOffReviews ends what waits.
        if (!permission.enabled()) return;
        for (long workspace : workspaces.idsOfOrganization()) {
            try {
                OrganizationJobs.workspace(workspace).run(() -> dispatch(workspace));
            } catch (RuntimeException failure) {
                log.warn(
                        "Could not read pending runs in workspace {} ({})",
                        workspace,
                        failure.getClass().getSimpleName());
            }
        }
    }

    private void dispatch(long workspace) {
        for (var run : transactions.writeOfWorkspace(
                workspace, () -> runs.pending(workspace, clock.instant().minusSeconds(60)))) {
            try {
                start(workspace, run);
            } catch (RuntimeException unavailable) {
                try {
                    if (transactions.writeOfWorkspace(
                            workspace, () -> outcomes.fail(workspace, run, RunOutcomes.START_UNCONFIRMED))) {
                        refused(workspace, run, RunOutcomes.START_UNCONFIRMED, "transport");
                        continue;
                    }
                } catch (RuntimeException recording) {
                    log.warn(
                            "Could not record the start failure for run {} ({})",
                            run,
                            recording.getClass().getSimpleName());
                }
                log.warn(
                        "Runtime start pending for run {} ({})",
                        run,
                        unavailable.getClass().getSimpleName());
            }
        }
    }

    private record Request(
            RuntimeBinding binding,
            PinnedSources.Access access,
            UUID review,
            long item,
            String revision,
            @Nullable JsonNode pin) {}

    void start(long workspace, UUID run) {
        OrganizationJobs.workspace(workspace).run(() -> startRun(workspace, run));
    }

    private void startRun(long workspace, UUID run) {
        // Commit the rotation before capture. A failed or paused batch must give the next batch a turn.
        if (!transactions.writeOfWorkspace(
                workspace,
                () -> transactions.maintenanceBarrierLifted() && runs.rotate(workspace, run, clock.instant()) == 1))
            return;
        Optional<Request> proposed;
        try {
            proposed = authority.held(workspace, run, held -> {
                held.active();
                var review = held.review();
                if (held.run().getVersion().has("blocked")) {
                    outcomes.fail(workspace, run, text(held.run().getVersion(), "blocked"));
                    return Optional.empty();
                }
                var stop = starts.endIfUnwanted(workspace, review.getId());
                if (stop != null) {
                    outcomes.stop(review, stop);
                    return Optional.empty();
                }
                return Optional.of(new Request(
                        held.binding(),
                        RuntimeBinding.access(review, "review", review.getId()),
                        review.getId(),
                        review.getItemId(),
                        Objects.requireNonNull(review.getItemVersion()),
                        review.getRuntimePin()));
            });
        } catch (IllegalArgumentException refused) {
            fail(workspace, run, "WITHHELD", "access");
            return;
        }
        if (proposed.isEmpty()) return;
        var request = proposed.orElseThrow();
        var binding = request.binding();
        // The pin commits before transport. A lost reply can hide a running or already completed workflow.
        if (request.pin() != null) {
            var status = client.status(workspace, run, binding.principal(), binding.generation(), binding.audience());
            require(status.path("ok").isBoolean() && status.path("ok").booleanValue(), "unavailable");
            if (reconcile(binding, status)) return;
        }
        JsonNode pin;
        try {
            pin = request.pin() != null ? request.pin() : pin(request);
            require(
                    text(pin, "revision").equals(request.revision())
                            && text(pin, "work").equals(Long.toString(request.item())),
                    "stale");
            text(pin.path("manifest"), "digest");
            UUID.fromString(text(pin.path("manifest"), "id"));
        } catch (SecurityException denied) {
            fail(workspace, run, "WITHHELD", "evidence");
            return;
        } catch (IllegalArgumentException refused) {
            fail(workspace, run, "denied".equals(refused.getMessage()) ? "WITHHELD" : "UNAVAILABLE", "evidence");
            return;
        }
        Optional<JsonNode> body;
        try {
            body = authority.held(workspace, run, held -> {
                var startsAt =
                        transactions.maintenanceBarrierLifted() ? restore.reviewStartTime() : Optional.<Instant>empty();
                if (startsAt.isEmpty() || !permission.hold()) return Optional.empty();
                held.active();
                var review = held.review();
                require(
                        binding.equals(held.binding())
                                && review.getId().equals(request.review())
                                && review.getItemId() == request.item()
                                && request.revision().equals(review.getItemVersion()),
                        "stale");
                if (held.run().getStartAckAt() != null) return Optional.empty();
                // Another run can have started the review.
                require(!held.withheldWhole(), "denied");
                if (review.getRuntimePin() == null) {
                    review.setRuntimeManifestId(UUID.fromString(text(pin.path("manifest"), "id")));
                    review.setRuntimePin(pin);
                }
                if (!evidence.permits(
                        held.access(), review.getId(), run, Objects.requireNonNull(review.getRuntimePin()))) {
                    deferWhileConfirming(held.access(), request);
                    throw new IllegalArgumentException("denied");
                }
                require(review.start(startsAt.get()), "stale");
                var start = bodies.of(held, Objects.requireNonNull(review.getRuntimePin()));
                held.run().prepare(start);
                return Optional.of(start);
            });
        } catch (IllegalArgumentException refused) {
            fail(workspace, run, "WITHHELD", "start");
            return;
        }
        if (body.isEmpty()) return;
        var reply = client.start(
                workspace,
                binding.owner(),
                binding.principal(),
                binding.generation(),
                binding.audience(),
                body.orElseThrow());
        if (reply.path("reason").asString("").equals("later")) throw confirming();
        if (reply.path("ok").isBoolean() && !reply.path("ok").booleanValue()) {
            fail(workspace, run, "WORKFLOW_FAILED", "engine");
            return;
        }
        require(reply.path("ok").isBoolean() && reconcile(binding, reply), "invalid");
    }

    private JsonNode pin(Request request) {
        try {
            return evidence.pin(request.access(), request.review(), request.item(), request.revision());
        } catch (SecurityException refused) {
            deferWhileConfirming(request.access(), request);
            // The proof can come back between the refusal and this question.
            return evidence.pin(request.access(), request.review(), request.item(), request.revision());
        }
    }

    /** Leaves the run to the next batch while the source reads again who can open the item. */
    private void deferWhileConfirming(PinnedSources.Access access, Request request) {
        if (evidence.confirmsReaders(access, request.item(), request.revision())) throw confirming();
    }

    private static IllegalStateException confirming() {
        return new IllegalStateException("The source reads again who can open the item");
    }

    private boolean reconcile(RuntimeBinding binding, JsonNode reply) {
        return authority.held(binding.workspace(), binding.run(), held -> {
            require(binding.equals(held.binding()), "denied");
            return outcomes.reconcile(held, text(reply.path("value"), "state"));
        });
    }

    /** @param step what refused the run: its access, its evidence, its start or the engine */
    private void fail(long workspace, UUID run, String reason, String step) {
        transactions.writeOfWorkspace(workspace, () -> outcomes.fail(workspace, run, reason));
        refused(workspace, run, reason, step);
    }

    private static void refused(long workspace, UUID run, String reason, String step) {
        log.atWarn()
                .addKeyValue("event.name", "runtime.start.refused")
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, workspace)
                .addKeyValue("runtime.run", run)
                .addKeyValue("runtime.reason", reason)
                .addKeyValue("runtime.step", step)
                .log("The runtime did not confirm the start of the Review");
    }
}
