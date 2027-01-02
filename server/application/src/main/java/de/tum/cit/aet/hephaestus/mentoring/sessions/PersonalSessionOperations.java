package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ConversationAuthorization;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ConversationAuthorization.OnBusy;
import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.exception.ConversationRefusedException;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExportSources;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.NativeId;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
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

/**
 * What Java sends to a personal session. Hephaestus is a durable session with the address
 * {@code personal:<workspace>/<account>}; {@code runtime/src/reviews/workflows/contract/session.ts} has the wire types.
 */
@Service
@RequiredArgsConstructor
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@OwnerScope.StoredOwnerOperation
public class PersonalSessionOperations {
    /** Why an operation of the person's page needs no budget. */
    public static final String STARTS_NO_MODEL = "asks the person's own session and starts no model";

    /** Each check waits at most 75 milliseconds for a held row, so a request waits about three seconds. */
    static final int CHECKS = 40;

    private final PersonalSessionAbsorption absorption;
    private final RuntimeClient runtime;
    private final ConversationAuthorization authorization;
    private final Removals removals;
    private final TransactionTemplate transactions;
    private final ConversationAdmission admission;
    private final SessionRecordRepository sessions;
    private final PrivacyJournal journal;
    private final ExportSources exports;
    private final OwnerScope owners;
    private final Clock clock;
    private final ObjectMapper json;

    public record ConversationPositionDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long position) {}

    public static long position(String cursor) {
        try {
            long value = Long.parseLong(cursor);
            if (value > 0 && Long.toString(value).equals(cursor)) return value;
        } catch (NumberFormatException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, null, invalid);
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }

    public static long account() {
        return PersonAct.fromPrincipal().requireSelf();
    }

    static String address(long workspace, long account) {
        return "personal:" + workspace + "/" + account;
    }

    /** The value of the owner header. */
    public static String owner(long workspace, long account) {
        return "session:" + address(workspace, account);
    }

    /** A body that names Hephaestus as its owner. */
    public static ObjectNode body(long workspace, long account) {
        return body(address(workspace, account));
    }

    public static ObjectNode body(String address) {
        var node = JsonNodeFactory.instance.objectNode();
        node.putObject("owner").put("kind", "session").put("address", address);
        return node;
    }

    /**
     * The person can save a setting at the same time, which holds their membership. Each check is a transaction of its
     * own, so it holds nothing while the writer needs another row.
     */
    private void check(long workspace, long account, boolean writes) {
        for (int checks = 1; checks < CHECKS; checks++) if (isChecked(workspace, account, writes, OnBusy.RETRY)) return;
        if (!isChecked(workspace, account, writes, OnBusy.FAIL_WORK))
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
    }

    /** @return false if another writer holds a row that this must read */
    private boolean isChecked(long workspace, long account, boolean writes, OnBusy onBusy) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            // An erasure that starts now waits, so it finds the row of a store that this call makes.
            if (writes && !removals.holdForAccount(account, Removals.AccountWrite.CONTENT))
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            // A live stream comes here for each read, so it ends when an admin blocks the account.
            switch (authorization.holdMember(account, workspace, onBusy)) {
                case CURRENT -> absorption.check(workspace, account);
                case STALE -> throw new ResponseStatusException(HttpStatus.FORBIDDEN);
                case BUSY -> {
                    return false;
                }
            }
            if (writes) {
                // The store can exist from now on, also when the answer of the runtime is lost.
                owners.ofWorkspaceJob(workspace);
                sessions.record(address(workspace, account), workspace, account, clock.instant());
            }
            return true;
        }));
    }

    public JsonNode inspect(long workspace, ObjectNode query) {
        return inspect(workspace, account(), query);
    }

    public JsonNode inspect(long workspace, long account, ObjectNode query) {
        return request(
                        workspace,
                        account,
                        "inspect",
                        UUID.randomUUID().toString(),
                        body(workspace, account).set("query", query))
                .required("page")
                .required("value");
    }

    private JsonNode request(long workspace, long account, String op, String key, JsonNode body) {
        boolean writes = op.equals("event");
        check(workspace, account, writes);
        var response = send(workspace, account, op, key, body);
        // What a session shows needs the access of now. An accepted event answers only with its position: a refusal
        // here would report a message as failed that the session has.
        if (!writes) check(workspace, account, false);
        return value(response);
    }

    private JsonNode send(long workspace, long account, String op, String key, JsonNode body) {
        return runtime.post(op, workspace, owner(workspace, account), "account:" + account, key, body);
    }

    static JsonNode value(JsonNode response) {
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

    public ObjectNode input(String kind) {
        return json.createObjectNode().put("kind", kind);
    }

    /** The signed-in person changes something in their own conversations. */
    public ConversationPositionDTO change(long workspace, ObjectNode input) {
        return submit(workspace, account(), UUID.randomUUID().toString(), clock.instant(), input);
    }

    /**
     * What a person did, in their own name. The key names the act: the same key with the same input gives the first
     * answer again, and with another input it is refused.
     */
    public ConversationPositionDTO submit(long workspace, long account, String key, Instant at, ObjectNode input) {
        if (input.required("kind").asString().equals("said")) {
            admission.refusal(workspace, account).ifPresent(refusal -> {
                throw new ConversationRefusedException(refusal);
            });
        }
        var body = envelope(address(workspace, account), "person", Long.toString(account), key, at, input);
        boolean withdraws = input.required("kind").asString().equals("edited")
                && input.required("text").isNull();
        recordDeletion(workspace, account, at, input);
        try {
            var value = withdraws
                    ? withdraw(workspace, account, key, body)
                    : request(workspace, account, "event", key, body);
            return json.treeToValue(value, ConversationPositionDTO.class);
        } finally {
            // The session can have the change although its answer is lost.
            if (Set.of("edited", "note").contains(input.required("kind").asString()) || deletes(input))
                endExports(account);
        }
    }

    /** An export that is being built holds the fence of its sources, so this waits for it and ends it too. */
    private void endExports(long account) {
        transactions.executeWithoutResult(status -> {
            owners.ofJob(account);
            exports.changed(account);
        });
    }

    private static boolean deletes(ObjectNode input) {
        return Set.of("mark", "conversation").contains(input.required("kind").asString())
                && input.required("op").asString().equals("erase");
    }

    /**
     * The words are outside the database, so the fact is stored before they go. A fact without its deletion does no
     * harm: the person asked for it.
     */
    private void recordDeletion(long workspace, long account, Instant at, ObjectNode input) {
        if (!deletes(input)) return;
        Map<String, Object> refs = new HashMap<>(Map.of("workspaceId", workspace, "accountId", account, "through", at));
        boolean one = input.required("kind").asString().equals("mark");
        refs.put(
                "conversation",
                new NativeId(input.required(one ? "conversation" : "id").asString()));
        if (one) refs.put("message", new NativeId(input.required("message").asString()));
        transactions.executeWithoutResult(status -> journal.record(PrivacyJournalKind.CONVERSATION_DELETED, refs));
    }

    /**
     * The person deleted a message in a tool. That reaches their session also after they left the workspace, because
     * their words are still there. It makes no session, and without one the position is 0.
     */
    private JsonNode withdraw(long workspace, long account, String key, JsonNode body) {
        boolean stored = Boolean.TRUE.equals(transactions.execute(status -> {
            absorption.check(workspace, account);
            owners.ofWorkspaceJob(workspace);
            return sessions.existsByWorkspaceIdAndAddress(workspace, address(workspace, account));
        }));
        var nothing = json.createObjectNode().put("position", 0);
        if (!stored) return nothing;
        var response = send(workspace, account, "event", key, body);
        // The session is erased, and the message with it.
        return response.path("reason").asString("").equals("gone") ? nothing : value(response);
    }

    /** What the person writes. {@code id} names the message in the place where they wrote it. */
    public ObjectNode said(long account, String conversation, ObjectNode surface, String id, Instant at, String text) {
        var input = input("said");
        var message = input.putObject("message")
                .put("conversation", conversation)
                .put("sender", Long.toString(account))
                .put("nativeId", id)
                .put("revision", "1")
                .put("at", at.toString())
                .put("text", text);
        message.set("surface", surface);
        message.putArray("attachments");
        return input;
    }

    /** The end of a call that Hephaestus made, such as the delivery of an answer in a tool. */
    public void receipt(long workspace, long account, String event, String key, String state) {
        var input = input("receipt").put("key", key).put("state", state);
        value(runtime.post(
                "event",
                workspace,
                owner(workspace, account),
                "system",
                event,
                envelope(address(workspace, account), "event", event, event, clock.instant(), input)));
    }

    /** Tells a session a fact of the server, in its own name. */
    static JsonNode tell(
            RuntimeClient runtime, long workspace, String address, String id, Instant at, ObjectNode input) {
        return value(runtime.post(
                "event", workspace, "session:" + address, "system", id, envelope(address, "event", id, id, at, input)));
    }

    /** Whether a session refused because it is erased. */
    static boolean erased(ResponseStatusException failure) {
        return failure.getStatusCode() == HttpStatus.FORBIDDEN;
    }

    static ObjectNode envelope(String session, String source, String id, String root, Instant at, ObjectNode input) {
        var envelope = JsonNodeFactory.instance.objectNode().put("to", session).put("at", at.toString());
        envelope.putObject("cause")
                .put("source", source)
                .put("id", id)
                .put("at", at.toString())
                .put("root", root);
        envelope.set("body", input);
        return envelope;
    }
}
