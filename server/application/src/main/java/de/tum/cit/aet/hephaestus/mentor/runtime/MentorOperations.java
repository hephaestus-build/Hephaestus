package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.exception.ConversationRefusedException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@Service
@RequiredArgsConstructor
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
public class MentorOperations {
    private final MentorAbsorption absorption;
    private final RuntimeClient runtime;
    private final Members members;
    private final TransactionTemplate transactions;
    private final ConversationAdmission admission;
    private final Clock clock;
    private final ObjectMapper json;

    public static long position(String cursor) {
        try {
            long value = Long.parseLong(cursor);
            if (value > 0 && Long.toString(value).equals(cursor)) return value;
        } catch (NumberFormatException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }

    public static long account() {
        return PersonAct.fromPrincipal().requireSelf();
    }

    private void check(long workspace, long account) {
        transactions.executeWithoutResult(status -> {
            switch (members.tryHold(workspace, account)) {
                case ACTIVE -> absorption.check(workspace, account);
                case INACTIVE -> throw new ResponseStatusException(HttpStatus.FORBIDDEN);
                case BUSY -> throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
            }
        });
    }

    public static ObjectNode owner(long account, String field) {
        var node = JsonNodeFactory.instance.objectNode();
        node.putObject(field).put("kind", "mentor").put("person", Long.toString(account));
        return node;
    }

    public JsonNode inspect(long workspace, ObjectNode query) {
        long account = account();
        return request(
                        workspace,
                        account,
                        "inspect",
                        UUID.randomUUID().toString(),
                        owner(account, "owner").set("query", query))
                .required("page")
                .required("value");
    }

    public JsonNode request(long workspace, long account, String op, String key, JsonNode body) {
        check(workspace, account);
        var response = runtime.post(op, workspace, "mentor:" + account, "account:" + account, 1, "PERSONAL", key, body);
        check(workspace, account);
        if (!response.path("ok").isBoolean() || !response.path("ok").booleanValue()) {
            throw new ResponseStatusException(
                    switch (response.path("reason").asString("")) {
                        case "invalid" -> HttpStatus.BAD_REQUEST;
                        case "denied", "gone" -> HttpStatus.FORBIDDEN;
                        case "conflict", "stale" -> HttpStatus.CONFLICT;
                        default -> HttpStatus.SERVICE_UNAVAILABLE;
                    });
        }
        return response.required("value");
    }

    public ObjectNode cause(String id) {
        return json.createObjectNode()
                .put("source", "app")
                .put("id", id)
                .put("at", clock.instant().toString());
    }

    public ObjectNode message(ObjectNode cause, String conversation, String text) {
        var msg = json.createObjectNode()
                .put("sender", Long.toString(account()))
                .put("revision", "1")
                .put("at", cause.required("at").asString())
                .put("nativeId", cause.required("id").asString())
                .put("text", text);
        msg.putObject("conversation").put("kind", "app").put("id", conversation);
        msg.putArray("attachments");
        return msg;
    }

    public record MentorPositionDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long position) {}

    public MentorPositionDTO change(long workspace, ObjectNode event) {
        return change(workspace, cause(UUID.randomUUID().toString()), event);
    }

    public MentorPositionDTO change(long workspace, ObjectNode cause, ObjectNode event) {
        return submit(workspace, account(), cause, event);
    }

    public MentorPositionDTO submit(long workspace, long account, ObjectNode cause, ObjectNode event) {
        if (!cause.required("source").asString().equals("slack-edit"))
            switch (event.required("kind").asString()) {
                case "message", "startTask", "correct", "editAutomation" ->
                    admission.refusal(workspace, account).ifPresent(refusal -> {
                        throw new ConversationRefusedException(refusal);
                    });
                default -> {}
            }
        var body = owner(account, "to");
        body.set("cause", cause);
        body.set("event", event);
        var ack = request(workspace, account, "event", cause.required("id").asString(), body);
        return json.treeToValue(ack, MentorPositionDTO.class);
    }
}
