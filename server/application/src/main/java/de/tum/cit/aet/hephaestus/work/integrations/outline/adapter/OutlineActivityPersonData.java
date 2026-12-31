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

/** A comment can name two people. A resolver neither owns the author's text nor receives it in an export. */
record OutlineActivityPersonData(
        Part part, NamedParameterJdbcTemplate jdbc, ObjectMapper mapper, OutlinePersonSubjects subjects)
        implements PersonDataCatalog.Store {
    enum Part {
        RESOLVER(
                "outline_comment_resolver",
                "outline_comments",
                "resolver",
                "'resolvedAt',entry->'resolvedAt','resolver',entry->'resolver'",
                "ARRAY['resolver']"),
        COMMENT(
                "outline_comment",
                "outline_comments",
                "author",
                "'author',entry->'author','parent',entry->'parent','body',entry->'body',"
                        + "'createdAt',entry->'createdAt','updatedAt',entry->'updatedAt'",
                "ARRAY['author','body','anchor']"),
        REVISION(
                "outline_revision",
                "outline_revisions",
                "author",
                "'author',entry->'author','createdAt',entry->'createdAt'",
                "ARRAY['author']");

        private final String store;
        private final String column;
        private final String field;
        private final String export;
        private final String remove;

        Part(String store, String column, String field, String export, String remove) {
            this.store = store;
            this.column = column;
            this.field = field;
            this.export = export;
            this.remove = remove;
        }
    }

    @Override
    public String store() {
        return part.store;
    }

    @Override
    public PersonDataSelection select(PersonScope person) {
        var people = subjects.of(person);
        if (people.isEmpty()) return new PersonDataSelection(List.of());
        return new PersonDataSelection(jdbc.query(
                """
                SELECT DISTINCT t.workspace_id,t.id,e.key,i.subject
                FROM outline.document t JOIN %s
                  ON t.workspace_id=i."workspaceId" AND t.connection_id=i."connectionId"
                CROSS JOIN LATERAL jsonb_each(t.%s->'entries') e
                WHERE e.value->>'%s'=i.subject ORDER BY t.workspace_id,t.id,e.key,i.subject
                """.formatted(OutlinePersonSubjects.ROWS, part.column, part.field),
                Map.of("subjects", mapper.writeValueAsString(people)),
                (rs, row) -> new PersonDataSelection.RowKey(Map.of(
                        "workspace",
                        Long.toString(rs.getLong(1)),
                        "id",
                        Long.toString(rs.getLong(2)),
                        "child",
                        Objects.requireNonNull(rs.getString(3)),
                        "subject",
                        Objects.requireNonNull(rs.getString(4))))));
    }

    @Override
    public void prepareErasure(PersonDataSelection selection, PersonScope frozenScope) {
        IntegrationOutlinePersonDataCatalog.requireRows(selection, select(frozenScope));
    }

    private static Map<String, Object> parameters(PersonDataSelection.RowKey row) {
        var key = row.columns();
        return Map.of(
                "workspace",
                Long.valueOf(key.get("workspace")),
                "id",
                Long.valueOf(key.get("id")),
                "child",
                key.get("child"),
                "subject",
                key.get("subject"));
    }

    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        var result = new ArrayList<JsonNode>();
        String sql = """
            SELECT jsonb_build_object('workspaceId',workspace_id,'connectionId',connection_id,
                    'documentId',document_id,'id',entry->'id',%s)::text
            FROM (SELECT workspace_id,connection_id,document_id,%s->'entries'->CAST(:child AS text) AS entry
                  FROM outline.document WHERE workspace_id=:workspace AND id=:id) selected
            WHERE entry->>'%s'=:subject
            """.formatted(part.export, part.column, part.field);
        for (var key : selection.rows())
            result.addAll(jdbc.query(
                    sql, parameters(key), (rs, row) -> mapper.readTree(Objects.requireNonNull(rs.getString(1)))));
        return List.copyOf(result);
    }

    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        long count = 0;
        String sql = """
            UPDATE outline.document
            SET %1$s=jsonb_set(%1$s,ARRAY['entries',CAST(:child AS text)],
                (%1$s->'entries'->CAST(:child AS text)) - %2$s,false),version=version+1
            WHERE workspace_id=:workspace AND id=:id
              AND %1$s->'entries'->CAST(:child AS text)->>'%3$s'=:subject
            """.formatted(part.column, part.remove, part.field);
        for (var key : selection.rows()) count += jdbc.update(sql, parameters(key));
        return count;
    }
}
