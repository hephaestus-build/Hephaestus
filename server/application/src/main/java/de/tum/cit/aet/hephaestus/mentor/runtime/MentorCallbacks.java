package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.aimodels.runtime.SessionCallbacks;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectableTool;
import de.tum.cit.aet.hephaestus.mentor.conversation.host.TurnGoal;
import de.tum.cit.aet.hephaestus.mentor.feedback.WorkflowFeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.memory.MentorProfiles;
import de.tum.cit.aet.hephaestus.mentor.plan.OwnMentoringPlans;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.AcceptedResultAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultAccepted;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
public class MentorCallbacks implements SessionCallbacks {
    public interface Messaging {
        JsonNode handle(Binding binding, JsonNode action, boolean write);
    }

    private final MentorAbsorption absorption;
    private final ObjectProvider<Messaging> messaging;
    private final BoardSession boards;
    private final Members members;
    private final RunModelRoutes routes;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final MentorProfiles profiles;
    private final OwnMentoringPlans plans;
    private final TurnGoal goals;
    private final ObjectMapper json;
    private final AcceptedResultAccess access;
    private final Results results;
    private final ResultRepository rows;
    private final WorkflowFeedbackStore feedback;
    private final PinnedEvidence evidence;
    private final ActiveConnections connections;
    private final List<ConnectableTool> providers;

    @Override
    public String kind() {
        return "mentor";
    }

    private ServingAnswer.Go hold(Binding b) {
        if (!b.owner().equals("mentor:" + b.account())
                || b.account() <= 0
                || b.workspace() <= 0
                || b.generation() != 1
                || !"PERSONAL".equals(b.audience())) throw new SecurityException();
        var decision = members.mayServeHeld(new Members.Work(
                b.workspace(), new Members.People(Set.of(b.account())), ServingUse.PERSONAL_QUESTION, clock.instant()));
        absorption.check(b.workspace(), b.account());
        if (decision instanceof ServingAnswer.Wait) throw new IllegalStateException("Mentor access is busy");
        if (!(decision instanceof ServingAnswer.Go grant)) throw new SecurityException();
        return grant;
    }

    @Override
    @Transactional
    public JsonNode pay(Binding binding, String op, Function<ModelRoute, JsonNode> charge) {
        if ("BOARD".equals(binding.audience())) {
            absorption.check(binding.workspace(), binding.account());
            return boards.pay(binding, op, charge);
        }
        var grant = hold(binding);
        var route = routes.route(binding.workspace(), RunModelUse.CONVERSATION, binding.account())
                .filter(model -> grant.models().contains(model.tier()))
                .orElseThrow(() -> new IllegalArgumentException("unbound"));
        return charge.apply(route);
    }

    @Override
    public JsonNode invoke(Binding b, String op, JsonNode body) {
        if (!body.path("owner").equals(json.valueToTree(Map.of("kind", kind(), "person", Long.toString(b.account())))))
            throw new SecurityException();
        if ("BOARD".equals(b.audience())) {
            absorption.check(b.workspace(), b.account());
            return boards.invoke(b, op, body);
        }
        if (op.equals("resolve") || op.equals("read")) {
            transactions.executeWithoutResult(status -> hold(b));
            var source = new PinnedSources.Access(
                    b.workspace(), b.account(), kind(), Long.toString(b.account()), b.generation(), b.audience());
            var value = op.equals("read")
                    ? evidence.read(source, body)
                    : evidence.resolve(source, UUID.randomUUID().toString(), body);
            transactions.executeWithoutResult(status -> hold(b));
            return value;
        }
        return Objects.requireNonNull(transactions.execute(status -> {
            hold(b);
            return switch (op) {
                case "profile" -> json.valueToTree(profiles.forSession(b.account()));
                case "tools" -> json.valueToTree(Map.of("tools", tools(b.workspace())));
                case "context" -> {
                    if ("app".equals(body.path("op").asString())) {
                        var app = json.createObjectNode();
                        goals.appWords(b.workspace(), b.account()).ifPresent(words -> app.put("goal", words));
                        app.set("plans", json.valueToTree(plans.forAnswer(b.workspace(), b.account())));
                        yield app;
                    }
                    if ("thread".equals(body.path("op").asString()))
                        yield messaging.getObject().handle(b, body, false);
                    if (!"result".equals(body.path("op").asString())) throw new SecurityException();
                    yield result(b, body, false);
                }
                case "deliver" -> deliver(b, body.required("action"));
                default -> throw new IllegalArgumentException("unsupported");
            };
        }));
    }

    public record ConnectedToolDTO(
            @NonNull String connection,
            @NonNull String provider,
            @NonNull List<String> capabilities) {}

    public List<ConnectedToolDTO> tools(long workspace) {
        return providers.stream()
                .filter(ConnectableTool::turnedOn)
                .map(ConnectableTool::kind)
                .sorted()
                .flatMap(kind -> connections.findActiveId(workspace, kind).stream()
                        .map(id -> new ConnectedToolDTO(id.toString(), kind.path(), List.of("connect"))))
                .toList();
    }

    private JsonNode result(Binding b, JsonNode body, boolean write) {
        long workspace = b.workspace();
        var review = UUID.fromString(body.required("review").asString());
        var id = UUID.fromString(body.required(write ? "result" : "id").asString());
        var event = new ResultAccepted(workspace, review, id, b.account());
        var receipt = access.current(event)
                .filter(r -> r.audience().equals(b.audience()))
                .orElseThrow(SecurityException::new);
        if (!(results.hold(workspace, List.of(id)).get(id) instanceof Results.Held.Stands))
            throw new SecurityException();
        var row = rows.findByIdAndWorkspaceId(id, workspace).orElseThrow(SecurityException::new);
        if (!Objects.equals(row.getDeveloperId(), b.account())
                || !row.getReviewId().equals(review)) throw new SecurityException();
        String work = Long.toString(row.getItemId());
        if (write) {
            var cause = body.required("cause");
            if (!cause.required("source").asString().equals("review")
                    || !cause.required("id").asString().equals(id + "/" + b.account())
                    || !cause.required("at")
                            .asString()
                            .equals(receipt.recordedAt().toString())) throw new SecurityException();
            String comment = null;
            if (body.has("workComment")) {
                var discussion = body.required("discussion");
                if (!work.equals(discussion.required("work").asString())
                        || !Objects.equals(
                                row.getItemVersion(),
                                discussion.required("revision").asString())) throw new SecurityException();
                comment = words(body, "workComment");
            }
            feedback.accepted(event, row.getItemId(), words(body, "text"), comment);
            return confirmed(body);
        }
        return json.createObjectNode()
                .put("review", review.toString())
                .put("run", receipt.runId().toString())
                .put("result", id.toString())
                .put("work", work)
                .put("revision", row.getItemVersion())
                .put("outcome", row.getOutcome().name())
                .put("summary", row.getSummary())
                .put("explanation", row.getExplanation());
    }

    private static String words(JsonNode body, String field) {
        var value = body.required(field);
        if (!value.isString() || value.asString().isBlank() || value.asString().length() > 12000)
            throw new IllegalArgumentException("invalid");
        return value.asString();
    }

    private JsonNode deliver(Binding b, JsonNode action) {
        words(action, "text");
        String kind = action.required("destination").required("kind").asString();
        if ("dm".equals(kind) || "shared".equals(kind))
            return messaging.getObject().handle(b, action, true);
        if (!"app".equals(kind)) throw new SecurityException();
        if (action.has("result")) return result(b, action, true);
        if (action.has("workComment")
                || "review".equals(action.required("cause").required("source").asString()))
            throw new SecurityException();
        return confirmed(action);
    }

    private JsonNode confirmed(JsonNode action) {
        return json.createObjectNode().put("state", "confirmed").put("nativeId", "reply:" + words(action, "decision"));
    }
}
