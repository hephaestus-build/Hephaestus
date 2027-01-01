package de.tum.cit.aet.hephaestus.reviews.runtime;

import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.fields;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.object;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.ai.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.review.AgreedMoment;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.work.api.ObservedItems;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
@Slf4j
class WorkflowMoments {
    private final AgreedMomentRepository moments;
    private final ReviewRepository reviews;
    private final ReviewRequestTransactions transactions;
    private final RunAuthority authority;
    private final RuntimeClient client;
    private final Clock clock;
    private final ObservedItems items;
    private static final String DIGEST = "[0-9a-f]{64}";

    JsonNode invoke(RuntimeBinding binding, Review review, String op, JsonNode body) {
        var selector = text(body, "selector");
        var rows = moments.findByWorkspaceIdAndWorkflowId(binding.workspace(), binding.run());
        if (op.equals("watch")) {
            fields(body, "owner step cause until selector");
            var step = text(body, "step");
            require(step.matches(DIGEST) && selector.matches(DIGEST), "invalid");
            var cause = text(body, "cause");
            var due = Instant.parse(text(body, "until"));
            rows.stream()
                    .filter(m -> step.equals(m.getStep()))
                    .findFirst()
                    .ifPresentOrElse(
                            m -> require(
                                    selector.equals(m.getSelector())
                                            && cause.equals(m.getCause())
                                            && due.equals(m.getDueAt()),
                                    "conflict"),
                            () -> moments.save(AgreedMoment.workflow(
                                    binding.workspace(),
                                    null,
                                    binding.run(),
                                    review.getItemId(),
                                    review.getKind() == ReviewKind.TRIAL
                                            ? null
                                            : items.acting(binding.workspace(), review.getItemId())
                                                    .orElse(null),
                                    step,
                                    selector,
                                    cause,
                                    due)));
            return object().put("registered", true);
        }
        fields(body, "owner id at selector");
        var key = text(body, "id");
        require(key.matches("cause:" + DIGEST) && (selector.equals("revision") || selector.matches(DIGEST)), "invalid");
        var at = Instant.parse(text(body, "at"));
        var result = object();
        var steps = result.putArray("steps");
        var now = clock.instant();
        for (var row : rows) if (row.observe(key, selector, at, now)) steps.add(Objects.requireNonNull(row.getStep()));
        return result;
    }

    @Scheduled(fixedDelay = 2000)
    @SchedulerLock(name = "workflow-moments", lockAtMostFor = "PT2M")
    @WorkspaceAgnostic("Each workflow deadline is claimed and acknowledged in its own workspace")
    public void dispatch() {
        for (long workspace : reviews.unfinishedReviewWorkspaces()) {
            var due = transactions.writeOfWorkspace(workspace, () -> moments.due(workspace, clock.instant()));
            for (var workflow : due) {
                try {
                    deliver(workspace, workflow);
                } catch (RuntimeException failure) {
                    log.warn(
                            "Workflow deadline pending for {} ({})",
                            workflow,
                            failure.getClass().getSimpleName());
                }
            }
        }
    }

    private record Wake(RuntimeBinding binding, String step, Instant due) {}

    void deliver(long workspace, UUID workflow) {
        var wakes = authority.held(workspace, workflow, held -> {
            held.active();
            var now = clock.instant();
            return moments.findByWorkspaceIdAndWorkflowId(workspace, workflow).stream()
                    .filter(row -> row.timeout(now))
                    .map(row -> new Wake(held.binding(), Objects.requireNonNull(row.getStep()), row.getDueAt()))
                    .toList();
        });
        for (var wake : wakes) {
            var b = wake.binding();
            var body = object();
            body.putObject("cause")
                    .put("id", wake.step())
                    .put("source", "moment")
                    .put("at", wake.due().toString());
            body.putObject("to").put("kind", "run").put("id", workflow.toString());
            body.putObject("event").put("kind", "reached").put("step", wake.step());
            var reply =
                    client.event(workspace, b.owner(), b.principal(), b.generation(), b.audience(), wake.step(), body);
            if (reply.path("ok").asBoolean(false)) {
                transactions.writeOfWorkspace(workspace, () -> {
                    moments.findByWorkspaceIdAndWorkflowId(workspace, workflow).stream()
                            .filter(row -> wake.step().equals(row.getStep()))
                            .forEach(AgreedMoment::acknowledge);
                    return true;
                });
            }
        }
    }
}
