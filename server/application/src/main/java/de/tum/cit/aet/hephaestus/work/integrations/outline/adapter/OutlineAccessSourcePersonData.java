package de.tum.cit.aet.hephaestus.work.integrations.outline.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.work.integrations.outline.identity.OutlinePersonSubjects;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The entries of a person in the list of who can open a collection. The list is the team's: an erasure takes each
 * entry of the person out, with or without a group, and keeps the entries of the others.
 */
final class OutlineAccessSourcePersonData implements PersonDataCatalog.Store {
    /** The entries of one subject in the row {@code t}. */
    private static final String ENTRIES = """
        jsonb_array_elements(t.access_sources->'people') AS entry(value)
        """;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final OutlinePersonSubjects subjects;

    OutlineAccessSourcePersonData(
            NamedParameterJdbcTemplate jdbc, ObjectMapper mapper, OutlinePersonSubjects subjects) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.subjects = subjects;
    }

    @Override
    public String store() {
        return "outline_collection_access_source";
    }

    /** One key for each collection and subject. It names each way that the person had: direct, or the group. */
    @Override
    public PersonDataSelection select(PersonScope person) {
        return new PersonDataSelection(jdbc.query(
                """
                SELECT t.id, i.subject,
                  string_agg(DISTINCT COALESCE('group:' || (entry.value->>'group'), 'direct'), ',' ORDER BY
                    COALESCE('group:' || (entry.value->>'group'), 'direct'))
                FROM outline_collection t JOIN\s""" + OutlinePersonSubjects.ROWS + """
                  ON t.workspace_id=i."workspaceId" AND t.connection_id=i."connectionId"
                CROSS JOIN LATERAL\s""" + ENTRIES + """
                WHERE entry.value->>'subject'=i.subject
                GROUP BY t.id, i.subject ORDER BY t.id, i.subject
                """,
                Map.of("subjects", mapper.writeValueAsString(subjects.of(person))),
                (rs, row) -> new PersonDataSelection.RowKey(Map.of(
                        "id",
                        Long.toString(rs.getLong(1)),
                        "subject",
                        Objects.requireNonNull(rs.getString(2)),
                        "accessSources",
                        Objects.requireNonNull(rs.getString(3))))));
    }

    private static Map<String, Object> parameters(PersonDataSelection.RowKey key) {
        return Map.of(
                "id",
                Long.valueOf(key.columns().get("id")),
                "subject",
                key.columns().get("subject"));
    }

    @Override
    public void prepareErasure(PersonDataSelection selection, PersonScope frozenScope) {
        IntegrationOutlinePersonDataCatalog.requireRows(selection, select(frozenScope));
    }

    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        List<JsonNode> rows = new ArrayList<>();
        for (var key : selection.rows())
            rows.addAll(jdbc.query(
                    """
                    SELECT jsonb_build_object('id',t.id,'workspaceId',t.workspace_id,'connectionId',t.connection_id,
                      'collectionId',t.collection_id,'listedAt',t.access_sources_listed_at,
                      'entries',jsonb_agg(entry.value))::text
                    FROM outline_collection t CROSS JOIN LATERAL\s""" + ENTRIES + """
                    WHERE t.id=:id AND entry.value->>'subject'=:subject
                    GROUP BY t.id
                    """,
                    parameters(key),
                    (rs, row) -> mapper.readTree(Objects.requireNonNull(rs.getString(1)))));
        return List.copyOf(rows);
    }

    /** The version rises, so a sync write that read the row before the erasure fails and reads it again. */
    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        long rows = 0;
        for (var key : selection.rows()) rows += jdbc.update("""
            UPDATE outline_collection t SET access_sources=jsonb_set(t.access_sources,'{people}',COALESCE((
              SELECT jsonb_agg(entry.value) FROM\s""" + ENTRIES + """
              WHERE entry.value->>'subject'<>:subject),'[]'::jsonb)),
              version=version+1
            WHERE t.id=:id AND EXISTS (SELECT 1 FROM\s""" + ENTRIES + """
              WHERE entry.value->>'subject'=:subject)
            """, parameters(key));
        return rows;
    }
}
