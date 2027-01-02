package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import java.util.List;

/**
 * The rows whose stored text is searched for a person's names. The search reads every string value of the row, at any
 * depth of a JSON column. It reads no column name, no JSON key, no number, and no value that is as a whole a UUID.
 *
 * <p>{@link #unsearched} names the places that hold a code, a time, a hash, a signature, or an id that no person or
 * model writes. A place is a column, or a path in a JSON column in which {@code []} stands for each element of an
 * array, and everything inside it is left out too. A column or a field that is not named here is searched.
 */
enum SearchedText {
    REVIEW_CHECK(
            "workflow_key",
            "item_kind",
            "revision",
            "about_role",
            "outcome",
            "source_kinds",
            "recorded_at",
            "replaced_at",
            "warrants.search.consulted",
            "warrants.inapplicability.consulted",
            "facts.read[].source",
            "facts.model"),
    /** The key is searched: a workflow can choose it. */
    PROBLEM("about_role"),
    FINDING("severity", "basis.type"),
    /**
     * A quote is searched with its paths, and with the id, the scope and the label of the part that it names. The
     * author of a diagram can choose the id of an element.
     */
    EVIDENCE(
            "use",
            "revision",
            "source",
            "side",
            "part_type",
            "digest",
            "source_digest",
            "writer_keys",
            "writer_account_ids");

    @SuppressWarnings("ImmutableEnumChecker") // List.of returns an unmodifiable list.
    private final List<String> unsearched;

    SearchedText(String... unsearched) {
        this.unsearched = List.of(unsearched);
    }

    /** The places that the search leaves out by name. */
    List<String> unsearched() {
        return unsearched;
    }

    /**
     * Whether the row {@code alias} of this table holds one of the patterns {@code names} in a searched value. A run of white space
     * counts as one space, as in {@link PersonBindings}, so a name that a line break divides is found too.
     */
    String holds(String alias, String names) {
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
                 AND regexp_replace(value#>>'{}','[ \\n\\r\\t\\f\\v]+',' ','g')~*ANY(%s))
                """.formatted(alias, String.join(",", unsearched), names);
    }
}
