package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/**
 * The rows whose stored text is searched for a person's names. The search reads every string value of the row, at any
 * depth of a JSON column. It reads no column name, no JSON key, no number, and no value that is as a whole a UUID.
 *
 * <p>{@link #unsearched} names the places that hold a code, a time, a hash, a signature, or an id that no person or
 * model writes. By decision it also names three places that can hold words: {@code item_path} of a result, and
 * {@code path} and {@code chat_last_error} of a copy. A place is a column, or a path in a JSON column in which
 * {@code []} stands for each element of an array, and everything inside it is left out too. A column or a field that is
 * not named here is searched.
 */
enum SearchedText {
    /** {@code item_path} names the file that the result is about, and an erasure keeps it. */
    RESULT(
            List.of("evidence.citations[]", "evidence.openQuestions[].citation", "example.citation"),
            "item_kind",
            "item_path",
            "item_version",
            "outcome",
            "severity",
            "source_kinds",
            "recorded_at",
            "ended_at",
            "end_reason",
            "evidence.search.consulted",
            "evidence.inapplicability.consulted",
            "coverage.source",
            "coverage.omitted[].reason",
            "coverage.receipts[].sourceKind",
            "coverage.receipts[].version",
            "coverage.receipts[].status",
            "coverage.receipts[].contentDigest",
            "coverage.scope.chosenBy",
            "coverage.scope.version"),
    /** {@code identity} repeats the key, which is searched, or holds a hash. */
    PROBLEM(List.of("citations[]"), "severity", "identity", "basis.type"),
    /**
     * {@code checks} holds codes, times and flags of each check. A row that a migration copied can hold more there, and
     * it has no record of a person whom it only names, so the search never reads it. {@code provenance} is a signed
     * record with a hash of the body.
     */
    FEEDBACK(
            List.of(),
            "item_kind",
            "item_tool",
            "audience",
            "destination",
            "state",
            "stop_reason",
            "provenance",
            "checks",
            "created_at",
            "delivered_at",
            "composition.omittedEvidenceOrdinals",
            "composition.readAt",
            "composition.readback[].status",
            "composition.readback[].anchor.side"),
    /** {@code path} is the place of a note, and {@code chat_last_error} is what a send reported. */
    FEEDBACK_COPY(
            List.of(),
            "kind",
            "path",
            "side",
            "stop_reason",
            "provenance",
            "chat_readback",
            "chat_last_error",
            "chat_state",
            "chat_write_started_at",
            "chat_write_key",
            "chat_posted_at",
            "removal_asked_at",
            "created_at"),
    /**
     * {@code search_text} repeats the text. The payload is the Pi entry of an answer, and Pi makes its {@code id}. The
     * {@code thinkingSignature} is searched: a provider can send its reasoning there alone.
     */
    CONVERSATION_ENTRY(
            List.of(),
            "request_id",
            "kind",
            "surface",
            "vote",
            "search_text",
            "slack_ts",
            "slack_post_team_id",
            "slack_post_channel_id",
            "created_at",
            "edited_at",
            "redacted_at",
            "payload.type",
            "payload.id",
            "payload.parentId",
            "payload.timestamp",
            "payload.message.role",
            "payload.message.api",
            "payload.message.provider",
            "payload.message.model",
            "payload.message.responseModel",
            "payload.message.thinkingLevel",
            "payload.message.providerThinkingLevel",
            "payload.message.stopReason",
            "payload.message.rawStopReason",
            "payload.message.content[].type",
            "payload.message.content[].name",
            "payload.message.content[].namespace",
            "payload.message.content[].textSignature",
            "payload.message.content[].thoughtSignature");

    @SuppressWarnings("ImmutableEnumChecker") // Stream.toList returns an unmodifiable list.
    private final List<String> unsearched;

    /** {@code citations} are the places of citations, and {@code others} the other places without words. */
    SearchedText(List<String> citations, String... others) {
        this.unsearched = Stream.concat(
                        Arrays.stream(others),
                        citations.stream()
                                .flatMap(citation -> Citation.CODES.stream().map(code -> citation + "." + code)))
                .toList();
    }

    /** The places that the search leaves out by name. */
    List<String> unsearched() {
        return unsearched;
    }

    /**
     * Whether the row {@code alias} of this table holds one of {@code :names} in a searched value. A run of white space
     * counts as one space, as in {@link PersonBindings}, so a name that a line break divides is found too.
     */
    String namesThePerson(String alias) {
        return """
                EXISTS(WITH RECURSIVE part(place,value) AS (
                 SELECT CAST('' AS text),to_jsonb(%s)
                 UNION ALL
                 SELECT inner_part.place,inner_part.value FROM part CROSS JOIN LATERAL (
                  SELECT CASE part.place WHEN '' THEN '' ELSE part.place||'.' END||field.key,field.value
                  FROM jsonb_each(CASE jsonb_typeof(part.value) WHEN 'object' THEN part.value END) field
                  UNION ALL
                  SELECT part.place||'[]',element.value
                  FROM jsonb_array_elements(CASE jsonb_typeof(part.value) WHEN 'array' THEN part.value END) element
                 ) inner_part(place,value) WHERE inner_part.place<>ALL(CAST('{%s}' AS text[]))
                ) SELECT 1 FROM part WHERE jsonb_typeof(value)='string'
                 AND value#>>'{}' !~* '^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$'
                 AND regexp_replace(value#>>'{}','[ \\n\\r\\t\\f\\v]+',' ','g')~*ANY(:names))
                """.formatted(alias, String.join(",", unsearched));
    }

    /**
     * What a citation holds beside its words, its path, and the id and label of the element that it names. The author of
     * a diagram can choose the id of an element.
     */
    private static final class Citation {
        private static final List<String> CODES =
                List.of("sourceKind", "side", "commit", "verification", "anchor.kind");
    }
}
