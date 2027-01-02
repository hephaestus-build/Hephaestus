package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * What a durable session asks of the rows that sessions share. The caller has checked the session and its person, and
 * calls in one transaction. A {@code session} is an address: {@code personal:<workspace>/<account>} or
 * {@code shared:<item>}.
 */
public interface TogetherCalls {
    /** The operations that {@link #call} has. A session offers its model no tool for another one. */
    Set<String> operations();

    /**
     * One operation of {@code runtime/src/mentoring/sessions/together/contract.ts}, with its request and its answer as that contract
     * gives them. The same key with the same request gives the first answer again.
     *
     * @param model the model that the session is bound to now, as its provider names it; null when it is not known. Only
     *     a text for the work needs it
     * @throws SecurityException when the request names another session as the caller
     * @throws IllegalArgumentException when the operation or its request is not valid
     */
    JsonNode call(long workspaceId, String session, String op, String key, JsonNode request, @Nullable String model);

    /** For each of {@code of}: may every reader of {@code circle} open it? Not known is no. */
    List<Boolean> opens(long workspaceId, String session, JsonNode circle, List<JsonNode> of);

    /** The session holds a note about these accounts or tool accounts. Erasure finds the session by this. */
    void appears(long workspaceId, String session, List<String> subjects);

    /**
     * The session read news and decided nothing, and it does not read that news again by itself. The plan of each item
     * says so.
     *
     * @param items the items whose news a personal session read; a shared session has only its own item
     */
    void unfinished(long workspaceId, String session, String reason, List<String> items);
}
