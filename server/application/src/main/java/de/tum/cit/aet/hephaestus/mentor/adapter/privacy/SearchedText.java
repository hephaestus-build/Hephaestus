package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/**
 * The rows whose stored text is searched for a person's names. The search reads every string value of the row, at any
 * depth of a JSON column. It reads no column name, no JSON key and no number.
 *
 * <p>{@link #unsearched} names the places that hold a code, an id or a time and no words. A place is a column, or a
 * path in a JSON column in which {@code []} stands for each element of an array, and everything inside it is left out
 * too. A column or a field that is not named here is searched.
 */
enum SearchedText {
    /** {@code item_path} names the file that the result is about, and an erasure keeps it. */
    RESULT(
            List.of("evidence.citations[]", "evidence.openQuestions[].citation", "example.citation"),
            "id",
            "review_id",
            "lineage_setup_id",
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
    PROBLEM(List.of("citations[]"), "id", "result_id", "severity", "identity", "basis.type"),
    /**
     * {@code checks} holds only codes, times and flags of each check. {@code provenance} is a signed record with a hash
     * of the body.
     */
    FEEDBACK(
            List.of(),
            "id",
            "review_id",
            "item_kind",
            "item_tool",
            "destination",
            "state",
            "stop_reason",
            "provenance",
            "checks",
            "replaces_id",
            "created_at",
            "delivered_at",
            "composition.omittedEvidenceOrdinals",
            "composition.root",
            "composition.editOf",
            "composition.latest",
            "composition.readAt",
            "composition.readback[].copyId",
            "composition.readback[].status",
            "composition.readback[].anchor.side"),
    /** {@code path} is the place of a note, and {@code chat_last_error} is what a send reported. */
    FEEDBACK_COPY(
            List.of(),
            "id",
            "feedback_id",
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
            "conversation_entry_id",
            "conversation_turn_id",
            "removal_asked_at",
            "created_at"),
    /** {@code search_text} repeats the text. The payload is the Pi entry of an answer. */
    CONVERSATION_ENTRY(
            List.of(),
            "id",
            "conversation_id",
            "turn_id",
            "basis_id",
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
            "payload.message.responseId",
            "payload.message.stopReason",
            "payload.message.rawStopReason",
            "payload.message.content[].type",
            "payload.message.content[].id",
            "payload.message.content[].name",
            "payload.message.content[].namespace",
            "payload.message.content[].textSignature",
            "payload.message.content[].thoughtSignature",
            "payload.message.content[].arguments.resultId",
            "payload.message.content[].arguments.problemId",
            "payload.message.content[].arguments.feedbackId");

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

    /** The places that the search leaves out. */
    List<String> unsearched() {
        return unsearched;
    }

    /**
     * Whether the row {@code alias} of this table holds one of {@code :names} in a searched value. A line break counts
     * as a space, so a name that a line break divides is found too.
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
                 AND regexp_replace(value#>>'{}','[\\n\\r\\t\\f\\b]',' ','g')~*ANY(:names))
                """.formatted(alias, String.join(",", unsearched));
    }

    /** What a citation holds beside its words, its path and the label of the element that it names. */
    private static final class Citation {
        private static final List<String> CODES = List.of(
                "sourceKind", "side", "commit", "verification", "anchor.versionId", "anchor.elementId", "anchor.kind");
    }
}
