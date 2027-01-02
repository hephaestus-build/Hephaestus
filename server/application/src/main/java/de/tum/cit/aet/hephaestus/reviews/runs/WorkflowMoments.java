package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.fields;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.object;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.context.queries.ObservedItems;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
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
public class WorkflowMoments {
    private final AgreedMomentRepository moments;
    private final Workspaces workspaces;
    private final ReviewRequestTransactions transactions;
    private final RunAuthority authority;
    private final RuntimeClient client;
    private final Clock clock;
    private final ObservedItems items;
    private static final String DIGEST = "[0-9a-f]{64}";

    /** Both operations run under the same review lock as dispatch and terminal outcomes. */
    JsonNode invoke(RuntimeBinding binding, Review review, ReviewRun run, String op, JsonNode body) {
        var rows = moments.findByWorkspaceIdAndWorkflowId(binding.workspace(), binding.run());
        var now = clock.instant();
        if (op.equals("watch")) {
            fields(body, "owner step cause until selector");
            String step = text(body, "step");
            require(step.matches(DIGEST), "invalid");
            var selector = selector(body.path("selector"));
            String cause = text(body, "cause");
            var due = Instant.parse(text(body, "until"));
            require(due.equals(due.truncatedTo(ChronoUnit.MICROS)), "invalid");
            var row = rows.stream()
                    .filter(m -> step.equals(m.getStep()))
                    .findFirst()
                    .orElseGet(() -> moments.save(AgreedMoment.workflow(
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
            require(
                    selector.equals(row.getSelector()) && cause.equals(row.getCause()) && due.equals(row.getDueAt()),
                    "conflict");
            var signals = run.getSignals();
            if (row.getReachedBy() == null && signals != null) {
                for (var signal : signals) if (match(row, signal)) break;
            }
            row.timeout(now);
            var result = object().put("registered", true);
            winner(run, row).ifPresent(event -> result.set("winner", event));
            return result;
        }
        require(op.equals("reach"), "invalid");
        fields(body, "owner id at selector payload");
        var key = text(body, "id");
        require(!key.equals("timeout"), "invalid");
        var payload = body.path("payload");
        fields(payload, "kind pin");
        var kind = text(payload, "kind");
        if (kind.equals("reply")) selector(body.path("selector"));
        else require(kind.equals("revision") && text(body, "selector").equals("revision"), "invalid");
        var pin = payload.path("pin");
        fields(pin, "work revision asOf manifest");
        var initial = review.getRuntimePin();
        require(initial != null && text(initial, "work").equals(text(pin, "work")), "denied");
        text(pin, "revision");
        Instant.parse(text(pin, "asOf"));
        var manifest = pin.path("manifest");
        fields(manifest, "id digest");
        UUID.fromString(text(manifest, "id"));
        text(manifest, "digest");
        var at = Instant.parse(text(body, "at"));
        var event = object().put("id", key).put("at", at.toString());
        event.set("selector", body.path("selector"));
        event.set("payload", payload);
        var signal = run.observe(event, now);
        var result = object();
        var steps = result.putArray("steps");
        for (var row : rows) if (match(row, signal)) steps.add(Objects.requireNonNull(row.getStep()));
        return result;
    }

    private static String selector(JsonNode value) {
        fields(value, "author thread");
        text(value, "author");
        text(value, "thread");
        return RuntimeProtocol.digest(value);
    }

    private static boolean match(AgreedMoment row, JsonNode signal) {
        var event = signal.path("event");
        var key = text(event, "id");
        var criterion = event.path("selector");
        return !key.equals(row.getCause())
                && row.observe(
                        key,
                        criterion.isString() ? "revision" : selector(criterion),
                        Instant.parse(text(event, "at")),
                        Instant.parse(text(signal, "admitted")));
    }

    private static Optional<JsonNode> winner(ReviewRun run, AgreedMoment row) {
        var reached = row.getReachedBy();
        if (reached == null) return Optional.empty();
        if (reached.equals("timeout")) {
            var event = object().put("id", "timeout:" + row.getStep())
                    .put("at", row.getDueAt().toString())
                    .put("selector", "timeout");
            event.putObject("payload").put("kind", "timeout");
            return Optional.of(event);
        }
        return Optional.of(Objects.requireNonNull(run.getSignals())
                .valueStream()
                .map(n -> n.path("event"))
                .filter(e -> reached.equals(text(e, "id")))
                .findFirst()
                .orElseThrow());
    }

    @OrganizationJob
    @Scheduled(fixedDelay = 2000)
    @SchedulerLock(name = "workflow-moments", lockAtMostFor = "PT2M", lockAtLeastFor = "PT1S")
    public void dispatch() {
        for (long workspace : workspaces.idsOfOrganization()) {
            try {
                OrganizationJobs.workspace(workspace).run(() -> dispatch(workspace));
            } catch (RuntimeException failure) {
                log.warn(
                        "Could not read workflow deadlines in workspace {} ({})",
                        workspace,
                        failure.getClass().getSimpleName());
            }
        }
    }

    private void dispatch(long workspace) {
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

    private record Wake(RuntimeBinding binding, String step, JsonNode event) {}

    void deliver(long workspace, UUID workflow) {
        OrganizationJobs.workspace(workspace).run(() -> deliverDue(workspace, workflow));
    }

    private void deliverDue(long workspace, UUID workflow) {
        var wakes = authority.held(workspace, workflow, held -> {
            held.active();
            var now = clock.instant();
            return moments.findByWorkspaceIdAndWorkflowId(workspace, workflow).stream()
                    .filter(row -> !row.isDelivered())
                    .flatMap(row -> {
                        row.timeout(now);
                        return winner(held.run(), row)
                                .map(event -> new Wake(held.binding(), Objects.requireNonNull(row.getStep()), event))
                                .stream();
                    })
                    .toList();
        });
        for (var wake : wakes) {
            var b = wake.binding();
            var body = object();
            body.putObject("cause")
                    .put("id", text(wake.event(), "id"))
                    .put("source", "moment")
                    .put("at", text(wake.event(), "at"));
            body.putObject("to").put("kind", "run").put("id", workflow.toString());
            body.putObject("event")
                    .put("kind", "reached")
                    .put("step", wake.step())
                    .set("payload", wake.event().path("payload"));
            var reply =
                    client.event(workspace, b.owner(), b.principal(), b.generation(), b.audience(), wake.step(), body);
            if (reply.path("ok").asBoolean(false)) {
                authority.held(workspace, workflow, held -> {
                    moments.findByWorkspaceIdAndWorkflowId(workspace, workflow).stream()
                            .filter(row -> wake.step().equals(row.getStep()))
                            .forEach(AgreedMoment::acknowledge);
                    return true;
                });
            }
        }
    }
}
