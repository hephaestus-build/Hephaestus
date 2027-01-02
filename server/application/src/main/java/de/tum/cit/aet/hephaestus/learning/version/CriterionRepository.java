package de.tum.cit.aet.hephaestus.learning.version;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The criteria of a workspace. The caller has bound the workspace, or row security hides every row. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class CriterionRepository {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    /**
     * @param words the criterion in the words of its file
     * @param basis the sources in the words that a run gets
     * @param sources the rows behind them, to compare them
     * @param learning the versions of the learning entries that help with its answers
     * @param entries the learning entries of its basis, and those that help with its answers
     * @param practices the practices of the earlier model with the same keys
     */
    record Stored(
            long criterionId,
            long versionId,
            JsonNode words,
            JsonNode basis,
            JsonNode sources,
            Set<Long> learning,
            Set<Long> entries,
            Set<Long> practices) {}

    /** @param versionId the words in use, or null when nobody published it */
    record Entry(long id, String type, @Nullable Long versionId, boolean archived) {}

    record Link(String key, long criterion, long version) {}

    private static final String COLUMNS = """
        SELECT k.id AS criterion,v.id AS version,
          jsonb_strip_nulls(jsonb_build_object('key',w.key,'question',v.question,'expectation',v.expectation,
            'appliesWhen',v.applies_when,'instructions',v.instructions,'subject',k.subject_type,
            'requirement',k.requirement_type,
            'responsible',CASE WHEN k.responsible_scope IS NOT NULL
              THEN jsonb_build_object('scope',k.responsible_scope,'role',k.responsible_role) END,
            'form',k.answer_form,'unit',k.unit,'options',(
              SELECT jsonb_agg(jsonb_strip_nulls(jsonb_build_object('key',o.key,'label',o.label,
                'description',o.description,'example',o.example,'interpretation',o.interpretation)) ORDER BY o.position)
              FROM reviews.answer_option o
              WHERE o.criterion_version_id=v.id AND o.workspace_id=v.workspace_id))) AS words,
          coalesce((SELECT jsonb_agg(CASE WHEN p.id IS NULL
                THEN jsonb_build_object('kind','PASSAGE','text',b.quote)
                ELSE jsonb_build_object('kind','PRACTICE','name',p.name,'text',p.summary) END ORDER BY b.ordinal)
              FROM reviews.criterion_basis b LEFT JOIN public.learning_entry_version p ON p.id=b.learning_entry_version_id
                AND p.workspace_id=b.workspace_id
              WHERE b.criterion_version_id=v.id AND b.workspace_id=v.workspace_id),'[]') AS basis,
          coalesce((SELECT jsonb_agg(jsonb_strip_nulls(jsonb_build_object('practice',cast(b.learning_entry_version_id AS text),
                'item',cast(b.item_id AS text),'version',b.version,'partType',b.part_type,'partKey',b.part_key,
                'quote',b.quote)) ORDER BY b.ordinal)
              FROM reviews.criterion_basis b
              WHERE b.criterion_version_id=v.id AND b.workspace_id=v.workspace_id),'[]') AS sources,
          array(SELECT l.learning_entry_version_id FROM reviews.criterion_learning l
              WHERE l.criterion_version_id=v.id AND l.workspace_id=v.workspace_id) AS learning,
          named.entries,
          array(SELECT p.id FROM practice p JOIN public.learning_entry e ON e.key=p.slug AND e.workspace_id=p.workspace_id
              WHERE p.workspace_id=v.workspace_id AND e.id=ANY(named.entries)) AS practices
        """;
    private static final String TABLES = """
        JOIN reviews.criterion_version v ON v.id=w.criterion_version_id AND v.workspace_id=w.workspace_id
        JOIN reviews.criterion k ON k.id=w.criterion_id AND k.workspace_id=w.workspace_id
        CROSS JOIN LATERAL (SELECT array(SELECT l.learning_entry_id FROM reviews.criterion_learning l
              WHERE l.criterion_version_id=v.id AND l.workspace_id=v.workspace_id
            UNION SELECT p.learning_entry_id FROM reviews.criterion_basis b JOIN public.learning_entry_version p
                ON p.id=b.learning_entry_version_id AND p.workspace_id=b.workspace_id
              WHERE b.criterion_version_id=v.id AND b.workspace_id=v.workspace_id) AS entries) named
        """;

    /** Each question that the Workflow ever asked, by its key at the last version that asked it. */
    public List<Stored> newest(long workspace, String workflow) {
        return read(
                jdbc.sql(COLUMNS + """
                FROM (SELECT DISTINCT ON (key) * FROM reviews.workflow_version_criterion
                  WHERE workspace_id=:workspace AND workflow_key=:workflow ORDER BY key,workflow_version_id DESC) w
                """ + TABLES).param("workspace", workspace).param("workflow", workflow));
    }

    public List<Stored> of(long workspace, long workflowVersion) {
        return read(jdbc.sql(COLUMNS + "FROM reviews.workflow_version_criterion w\n" + TABLES + """
                WHERE w.workspace_id=:workspace AND w.workflow_version_id=:version ORDER BY w.position
                """)
                .param("workspace", workspace)
                .param("version", workflowVersion));
    }

    private List<Stored> read(JdbcClient.StatementSpec query) {
        return query.query((row, _) -> new Stored(
                        row.getLong("criterion"),
                        row.getLong("version"),
                        json.readTree(row.getString("words")),
                        json.readTree(row.getString("basis")),
                        json.readTree(row.getString("sources")),
                        Set.of((Long[]) row.getArray("learning").getArray()),
                        Set.of((Long[]) row.getArray("entries").getArray()),
                        Set.of((Long[]) row.getArray("practices").getArray())))
                .list();
    }

    /** The practices and competencies with these keys, in every state. */
    public Map<String, Entry> entries(long workspace, Collection<String> keys) {
        if (keys.isEmpty()) return Map.of();
        return jdbc
                .sql("""
                SELECT key,id,type,current_version_id,state FROM public.learning_entry
                WHERE workspace_id=:workspace AND key IN (:keys)
                """)
                .param("workspace", workspace)
                .param("keys", keys)
                .query((row, _) -> Map.entry(
                        row.getString("key"),
                        new Entry(
                                row.getLong("id"),
                                row.getString("type"),
                                row.getObject("current_version_id", Long.class),
                                row.getString("state").equals("ARCHIVED"))))
                .list()
                .stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    public long add(long workspace, String workflow, JsonNode words) {
        return jdbc.sql("""
                INSERT INTO reviews.criterion(workspace_id,workflow_key,subject_type,requirement_type,responsible_scope,
                    responsible_role,answer_form,unit)
                SELECT :workspace,:workflow,c->>'subject',c->>'requirement',c->'responsible'->>'scope',
                    c->'responsible'->>'role',c->>'form',c->>'unit'
                FROM (SELECT cast(:words AS jsonb) AS c) d RETURNING id
                """)
                .param("workspace", workspace)
                .param("workflow", workflow)
                .param("words", words.toString())
                .query(Long.class)
                .single();
    }

    /** Adds the words of the question, its possible answers, by what right it asks and what helps with its answers. */
    public long version(long workspace, long criterion, JsonNode words, JsonNode sources, Set<Long> learning) {
        long version = jdbc.sql("""
                INSERT INTO reviews.criterion_version(workspace_id,criterion_id,number,question,expectation,applies_when,
                    instructions)
                SELECT :workspace,:criterion,1+coalesce((SELECT max(number) FROM reviews.criterion_version
                    WHERE workspace_id=:workspace AND criterion_id=:criterion),0),
                    c->>'question',c->>'expectation',c->>'appliesWhen',c->>'instructions'
                FROM (SELECT cast(:words AS jsonb) AS c) d RETURNING id
                """)
                .param("workspace", workspace)
                .param("criterion", criterion)
                .param("words", words.toString())
                .query(Long.class)
                .single();
        jdbc.sql("""
                INSERT INTO reviews.answer_option(workspace_id,criterion_version_id,key,position,label,description,example,
                    interpretation)
                SELECT :workspace,:version,o->>'key',position-1,o->>'label',o->>'description',o->>'example',
                    o->>'interpretation'
                FROM jsonb_array_elements(cast(:words AS jsonb)->'options') WITH ORDINALITY AS e(o,position)
                """)
                .param("workspace", workspace)
                .param("version", version)
                .param("words", words.toString())
                .update();
        jdbc.sql("""
                INSERT INTO reviews.criterion_basis(workspace_id,criterion_version_id,ordinal,learning_entry_id,
                    learning_entry_version_id)
                SELECT :workspace,:version,b.ordinal-1,v.learning_entry_id,v.id
                FROM jsonb_array_elements(cast(:sources AS jsonb)) WITH ORDINALITY AS b(source,ordinal)
                JOIN public.learning_entry_version v ON v.workspace_id=:workspace
                  AND v.id=cast(b.source->>'practice' AS bigint)
                """)
                .param("workspace", workspace)
                .param("version", version)
                .param("sources", sources.toString())
                .update();
        jdbc.sql("""
                INSERT INTO reviews.criterion_learning(workspace_id,criterion_version_id,learning_entry_id,
                    learning_entry_version_id)
                SELECT :workspace,:version,learning_entry_id,id FROM public.learning_entry_version
                WHERE workspace_id=:workspace AND id=ANY(:learning)
                """)
                .param("workspace", workspace)
                .param("version", version)
                .param("learning", learning.toArray(Long[]::new))
                .update();
        return version;
    }

    public void link(long workspace, String workflow, long workflowVersion, List<Link> links) {
        jdbc.sql("""
                INSERT INTO reviews.workflow_version_criterion(workspace_id,workflow_version_id,workflow_key,key,
                    criterion_version_id,criterion_id,position)
                SELECT :workspace,:version,:workflow,l->>'key',cast(l->>'version' AS bigint),
                    cast(l->>'criterion' AS bigint),position-1
                FROM jsonb_array_elements(cast(:links AS jsonb)) WITH ORDINALITY AS e(l,position)
                """)
                .param("workspace", workspace)
                .param("version", workflowVersion)
                .param("workflow", workflow)
                .param("links", json.writeValueAsString(links))
                .update();
    }

    /** The file that declares the criteria, or null for a Workflow version that has none. */
    @Nullable
    public JsonNode declared(long workspace, long workflowVersion) {
        return jdbc.sql(
                        "SELECT files->>:file FROM public.workflow_version WHERE workspace_id=:workspace AND id=:version")
                .param("file", WorkflowFiles.CRITERIA)
                .param("workspace", workspace)
                .param("version", workflowVersion)
                .query(String.class)
                .optional()
                .map(json::readTree)
                .orElse(null);
    }

    public void deleteAll(long workspace) {
        for (var table : List.of(
                "workflow_version_criterion",
                "criterion_basis",
                "criterion_learning",
                "answer_option",
                "criterion_version",
                "criterion"))
            jdbc.sql("DELETE FROM reviews." + table + " WHERE workspace_id=?")
                    .param(workspace)
                    .update();
    }
}
