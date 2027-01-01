package de.tum.cit.aet.hephaestus.evaluation.runs;

import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.ai.providers.runtime.SessionCallbacks;
import de.tum.cit.aet.hephaestus.context.evidence.CaseEvidence;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.CalibrationDTO;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.learning.version.WorkflowDrafts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.reviews.review.CalibrationTrials;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialHistory;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnServerRole
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
class CalibrationCallbacks implements SessionCallbacks {
    private final WorkflowConversations conversations;
    private final CalibrationOperations operations;
    private final WorkflowDrafts drafts;
    private final ReviewPracticeQueries practices;
    private final TrialHistory history;
    private final CalibrationTrials trials;
    private final CaseEvidence evidence;
    private final RunModelRoutes routes;
    private final Members members;
    private final JsonMapper json;

    @Override
    public String kind() {
        return "calibration";
    }

    private UUID conversation(Binding binding) {
        if (!"OPERATIONAL".equals(binding.audience())
                || binding.generation() != 1
                || !binding.owner().startsWith("calibration:")) throw WorkflowConversations.denied();
        return UUID.fromString(binding.owner().substring("calibration:".length()));
    }

    @Override
    @OrganizationJob(OrganizationJob.Scope.CURRENT)
    public JsonNode pay(Binding b, String op, Function<ModelRoute, JsonNode> charge) {
        return conversations.held(b.workspace(), b.account(), conversation(b), false, row -> {
            var answer = members.mayServeHeld(new Members.Work(
                    b.workspace(),
                    new Members.People(Set.of(b.account())),
                    ServingUse.PERSONAL_QUESTION,
                    row.getCreatedAt()));
            if (!(answer instanceof ServingAnswer.Go go)) throw WorkflowConversations.denied();
            var route = routes.route(b.workspace(), RunModelUse.PRACTICE_REVIEW, b.account())
                    .filter(r -> go.models().contains(r.tier()))
                    .orElseThrow(WorkflowConversations::denied);
            return charge.apply(route);
        });
    }

    @Override
    @OrganizationJob(OrganizationJob.Scope.CURRENT)
    public JsonNode invoke(Binding b, String op, JsonNode body) {
        var id = conversation(b);
        long ws = b.workspace();
        long account = b.account();
        if (!id.toString().equals(body.at("/owner/id").asString(""))
                || !"case".equals(body.at("/owner/kind").asString(""))) throw WorkflowConversations.denied();
        var input = body.required("input");
        if (!(input instanceof ObjectNode data)) throw WorkflowConversations.denied();
        var row = conversations.held(ws, account, id, op.equals("cancel"), Function.identity());
        var workflow = row.getWorkflowKey();
        var saved = row.getCaseId();
        return switch (op) {
            case "context" -> {
                if (data.hasNonNull("run")) {
                    var run = UUID.fromString(data.required("run").asString());
                    if (saved == null) throw WorkflowConversations.denied();
                    history.requireScope(ws, account, run, workflow, saved);
                    var trial = json.valueToTree(operations.inspect(
                            ws, account, run, data.path("path").asString(null)));
                    // The conversation has the input and the output of the step. The requests repeat them at full
                    // length.
                    for (var step : trial.path("steps")) {
                        if (step instanceof ObjectNode entry
                                && entry.path("detail").isString()) {
                            var detail = json.readTree(entry.path("detail").asString());
                            if (detail instanceof ObjectNode packet) {
                                packet.remove("turns");
                                entry.put("detail", json.writeValueAsString(packet));
                            }
                        }
                    }
                    yield trial;
                }
                var head =
                        drafts.read(ws, account, workflow, data.path("version").asString(null), false);
                var view = json.createObjectNode().put("workflow", workflow).put("draftRevision", head.draftRevision());
                if (head.draft() != null) view.put("expectedVersion", head.draft());
                if (head.active() != null) view.put("active", head.active());
                view.set("practices", json.valueToTree(head.practices()));
                var versions =
                        head.practices().values().stream().map(Long::valueOf).collect(Collectors.toSet());
                if (!versions.isEmpty())
                    view.set("practiceDetails", json.valueToTree(practices.versions(ws, versions)));
                if (row.getSourceRun() != null) view.put("sourceRun", String.valueOf(row.getSourceRun()));
                view.set("files", json.valueToTree(head.files()));
                if (saved != null) view.set("pin", trials.pin(ws, account, saved));
                yield view;
            }
            case "find", "open", "search", "follow" -> {
                if (saved == null || data.has("op")) throw WorkflowConversations.denied();
                var pin = trials.pin(ws, account, saved);
                var result = evidence.readCase(
                        new PinnedSources.Access(ws, account, "case", saved.toString(), 1, "OPERATIONAL"),
                        saved,
                        pin,
                        data.deepCopy().put("op", op));
                conversations.scope(ws, account, id, workflow, saved);
                yield result;
            }
            case "edit" -> {
                var edit = data.deepCopy().put("workflow", workflow);
                var savedEdit = operations.save(ws, account, json.treeToValue(edit, CalibrationDTO.EditDTO.class));
                yield json.createObjectNode().put("state", savedEdit ? "saved" : "conflict");
            }
            case "trial" -> {
                if (saved == null) throw WorkflowConversations.denied();
                String key = body.required("key").asString();
                if (key.isBlank() || key.length() > 512) throw WorkflowConversations.denied();
                var trial = data.deepCopy()
                        .put("workflow", workflow)
                        .put("caseId", saved.toString())
                        .put("conversationId", id.toString())
                        .put(
                                "requestKey",
                                UUID.nameUUIDFromBytes((id + "/" + key).getBytes(StandardCharsets.UTF_8))
                                        .toString());
                yield json.valueToTree(operations.experiment(
                        ws, account, json.treeToValue(trial, CalibrationDTO.TryVersionDTO.class)));
            }
            case "cancel" -> {
                boolean stopped = history.cancel(
                        ws, account, UUID.fromString(data.required("run").asString()), id);
                yield json.createObjectNode().put("state", stopped ? "stopped" : "ended");
            }
            default -> throw new IllegalArgumentException("unsupported");
        };
    }
}
