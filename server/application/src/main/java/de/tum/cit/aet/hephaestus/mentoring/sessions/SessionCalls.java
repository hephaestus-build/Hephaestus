package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Told;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.context.evidence.WorkTools;
import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.mentoring.conversations.LearningAddress;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.TogetherCalls;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer.WaitReason;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** The calls that every kind of session makes. The kind gives its own check, which this holds through each answer. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class SessionCalls {
    /**
     * The session reports an end that it owes. It gets no content back, so a check that no longer passes does not hold
     * the end up.
     */
    private static final Set<String> ENDS = Set.of("read", "spoken", "removed");

    private final TransactionTemplate transactions;
    private final SessionModel models;
    private final TogetherCalls together;
    private final LearningEntries learning;
    private final LearningAddress addresses;
    private final OwnerScope owners;
    private final Workspaces workspaces;
    private final SessionTurns turns;
    private final WorkTools tools;
    private final WorkReads reads;
    private final SessionProfile profile;

    /**
     * @param hold locks what the session's access rests on until the transaction ends, or refuses
     * @param route the model that the session is bound to now; empty when it has none
     */
    record Caller(
            long workspace,
            String session,
            long account,
            Supplier<ServingAnswer.Go> hold,
            Function<ServingAnswer.Go, Optional<ModelRoute>> route) {}

    /**
     * The permission, or the reason against it. A paused workspace is an answer, so the engine does not ask again as it
     * does after a failure. While somebody changes the rights of a person, the call fails and the engine repeats it.
     */
    static ServingAnswer.Go go(ServingAnswer answer) {
        return switch (answer) {
            case ServingAnswer.Go go -> go;
            case ServingAnswer.Wait(var reason)
            when reason == WaitReason.BUSY -> throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
            case ServingAnswer.Wait _ -> throw new IllegalArgumentException("workspacePaused");
            case ServingAnswer.Ended _ -> throw new SecurityException();
        };
    }

    <T> T held(Caller caller, Function<ServingAnswer.Go, T> work) {
        return Objects.requireNonNull(
                transactions.execute(status -> work.apply(caller.hold().get())));
    }

    JsonNode invoke(Caller caller, String op, JsonNode body) {
        return switch (op) {
            case "find", "open", "search", "follow", "history" -> read(caller, op, body);
            case "model" ->
                held(caller, go -> {
                    var model = models.describe(caller.route().apply(go).orElseThrow(SessionModel::unbound));
                    var operations = model.putArray("operations");
                    together.operations().forEach(operations::add);
                    return model;
                });
            case "together" -> together(caller, body);
            // It carries no content, so a session whose person left reports its last turn too.
            case "ended" -> {
                String end = text(body, "end");
                endTrace(caller.workspace(), caller.session(), body);
                if (!end.equals("stopped")) turns.ended(caller.workspace(), caller.session(), end);
                var unfinished = body.get("unfinished");
                if (unfinished != null) {
                    var items = list(unfinished.path("items")).stream()
                            .map(JsonNode::asString)
                            .toList();
                    transactions.executeWithoutResult(status -> together.unfinished(
                            caller.workspace(), caller.session(), text(unfinished, "reason"), items));
                }
                yield JsonNodeFactory.instance.objectNode().put("recorded", true);
            }
            case "learning" -> held(caller, go -> learning(caller.workspace(), body));
            case "opens" ->
                held(caller, go -> {
                    var answer = JsonNodeFactory.instance.objectNode();
                    var open = answer.putArray("open");
                    together.opens(caller.workspace(), caller.session(), body.path("circle"), list(body.path("of")))
                            .forEach(open::add);
                    return answer;
                });
            case "appears" ->
                held(caller, go -> {
                    together.appears(
                            caller.workspace(),
                            caller.session(),
                            list(body.path("subjects")).stream()
                                    .map(JsonNode::asString)
                                    .toList());
                    return JsonNodeFactory.instance.objectNode().put("recorded", true);
                });
            default -> throw new IllegalArgumentException("unsupported");
        };
    }

    /** Which of the messages that a session was told were deleted or have other words now. */
    JsonNode compare(long workspace, long account, JsonNode body) {
        var told = list(body.path("told")).stream()
                .map(one -> new Told(
                        text(one, "item"),
                        text(one, "id"),
                        one.path("words").asString(""),
                        one.has("size") ? one.required("size").asInt() : null))
                .toList();
        if (told.stream()
                .anyMatch(one -> !one.item().matches("[1-9][0-9]{0,17}") || (one.size() != null && one.size() < 1)))
            throw new IllegalArgumentException("invalid");
        var found = tools.compare(workspace, account, told);
        var answer = JsonNodeFactory.instance.objectNode();
        var gone = answer.putArray("gone");
        found.gone().forEach(one -> told(gone.addObject(), one));
        found.compared().forEach(answer.putArray("compared")::add);
        found.unread().forEach(answer.putArray("unread")::add);
        var away = answer.putArray("away");
        found.away().forEach((item, until) -> {
            var one = away.addObject().put("item", item);
            until.ifPresent(at -> one.put("until", at.toString()));
        });
        return answer;
    }

    static ObjectNode told(ObjectNode into, Told one) {
        into.put("item", one.item()).put("id", one.id()).put("words", one.words());
        if (one.size() != null) into.put("size", one.size());
        return into;
    }

    void endTrace(long workspace, String session, JsonNode body) {
        reads.endTrace(workspace, trace(workspace, session, body));
    }

    private static UUID trace(long workspace, String session, JsonNode body) {
        var turn = UUID.fromString(text(body, "turn"));
        // Versions stay fixed for one turn, even if a different session was given the same turn ID.
        return UUID.nameUUIDFromBytes((workspace + "/" + session + "/" + turn).getBytes(StandardCharsets.UTF_8));
    }

    private JsonNode read(Caller caller, String op, JsonNode body) {
        var input = body.required("input");
        if (!input.isObject()) throw new IllegalArgumentException("invalid");
        var cause = trace(caller.workspace(), caller.session(), body);
        // A provider can take time. Release the locks while it answers, then check access again.
        held(caller, Function.identity());
        var answer = caller.account() > 0
                ? tools.personal(caller.workspace(), caller.account(), cause, op, input)
                : tools.shared(
                        caller.workspace(),
                        Long.parseLong(caller.session().substring("shared:".length())),
                        cause,
                        op,
                        input);
        return held(caller, go -> answer);
    }

    /**
     * The outcomes, activities and resources in use in the workspace, or the one that the session names, with its words
     * and what it is linked with.
     */
    private JsonNode learning(long workspace, JsonNode body) {
        owners.keepWorkspaceJob(workspace);
        var answer = JsonNodeFactory.instance
                .objectNode()
                .put(
                        "workspace",
                        workspaces
                                .find(workspace)
                                .map(WorkspaceFacts::displayName)
                                .orElseThrow());
        var rows = answer.putArray("entries");
        var inUse = learning.inUse(workspace);
        var links = addresses.of(workspace, inUse);
        var id = body.path("id").asString("");
        for (var entry : inUse) {
            if (!id.isEmpty() && !id.equals(entry.key())) continue;
            var row = rows.addObject()
                    .put("id", entry.key())
                    .put("type", entry.type().name())
                    .put("title", entry.name())
                    .put("summary", entry.summary())
                    .put("link", links.get(entry.key()));
            if (id.isEmpty()) continue;
            entry.helpsWith().forEach(row.putArray("helpsWith")::add);
            entry.helpedBy().forEach(row.putArray("helpedBy")::add);
            var version =
                    learning.versions(workspace, List.of(entry.versionId())).get(entry.versionId());
            if (version == null) continue;
            if (version.page() != null) row.put("page", version.page());
            if (version.doneWhen() != null) row.put("doneWhen", version.doneWhen());
            if (version.minutes() != null) row.put("minutes", version.minutes());
            if (version.webAddress() != null) row.put("webAddress", version.webAddress());
        }
        return answer;
    }

    private JsonNode together(Caller caller, JsonNode body) {
        String op = text(body, "op");
        String key = text(body, "key");
        var request = body.path("request");
        var answer = Objects.requireNonNull(transactions.execute(status -> {
            Optional<ModelRoute> route = Optional.empty();
            if (!ENDS.contains(op)) {
                var go = caller.hold().get();
                if (op.equals("say")) route = caller.route().apply(go);
            }
            // The signed record of the text names the model that the session has now.
            String model = route.flatMap(models::name).orElse(null);
            return together.call(caller.workspace(), caller.session(), op, key, request, model);
        }));
        if (!op.equals("look") || !(answer instanceof ObjectNode picture) || !picture.has("item")) return answer;
        String item = request.path("matter").path("id").asString("");
        // Nobody else writes on the item, so no other session gets the preferences of its people.
        if (!caller.session().equals("shared:" + item)) return answer;
        var preferences = profile.preferencesOn(caller.workspace(), Long.parseLong(item));
        if (preferences.isEmpty()) return answer;
        // The locks were released for these reads, so the access is checked again.
        return held(caller, go -> {
            caller.route()
                    .apply(go)
                    .ifPresent(now -> profile.addPreferences(caller.workspace(), preferences, now.tier(), picture));
            return answer;
        });
    }

    private static List<JsonNode> list(JsonNode value) {
        if (!value.isArray()) throw new IllegalArgumentException("invalid");
        return value.valueStream().toList();
    }

    static String text(JsonNode body, String field) {
        var value = body.path(field);
        if (!value.isString() || value.asString().isBlank()) throw new IllegalArgumentException("invalid");
        return value.asString();
    }
}
