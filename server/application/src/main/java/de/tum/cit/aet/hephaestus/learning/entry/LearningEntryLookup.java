package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.LearningSource;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(readOnly = true)
@RequiredArgsConstructor
class LearningEntryLookup implements LearningEntries {
    private static final String PUBLISHED = """
        SELECT e.id,e.key,e.type,e.state,e.current_version_id,e.icon,e.color,v.name,v.summary,
               ARRAY(SELECT o.key FROM public.learning_link l
                     JOIN public.learning_entry o ON o.id=l.to_id AND o.workspace_id=l.workspace_id
                     WHERE l.from_id=e.id AND l.workspace_id=e.workspace_id AND o.state='ACTIVE'
                     ORDER BY o.position NULLS LAST,o.key) AS helps_with,
               ARRAY(SELECT o.key FROM public.learning_link l
                     JOIN public.learning_entry o ON o.id=l.from_id AND o.workspace_id=l.workspace_id
                     WHERE l.to_id=e.id AND l.workspace_id=e.workspace_id AND o.state='ACTIVE'
                     ORDER BY l.position,o.key) AS helped_by
        FROM public.learning_entry e
        JOIN public.learning_entry_version v ON v.id=e.current_version_id AND v.workspace_id=e.workspace_id
        WHERE e.workspace_id=:workspace
        """;

    private final JdbcClient jdbc;

    @Override
    public List<Entry> withKeys(long workspaceId, Collection<String> keys) {
        return published(" AND e.key=ANY(:wanted)", workspaceId)
                .param("wanted", keys.toArray(String[]::new))
                .query(LearningEntryLookup::entry)
                .list();
    }

    @Override
    public List<Entry> withIds(long workspaceId, Collection<Long> ids) {
        return named(workspaceId, ids);
    }

    private List<Entry> named(long workspaceId, Collection<Long> ids) {
        return published(" AND e.id=ANY(:wanted)", workspaceId)
                .param("wanted", ids.toArray(Long[]::new))
                .query(LearningEntryLookup::entry)
                .list();
    }

    @Override
    public List<Entry> inUse(long workspaceId) {
        return published("""
                 AND e.state='ACTIVE'
                ORDER BY array_position(ARRAY['OUTCOME','ACTIVITY','RESOURCE'],e.kind::text),
                  e.position NULLS LAST,lower(v.name),e.key
                """, workspaceId).query(LearningEntryLookup::entry).list();
    }

    @Override
    public Map<Long, Version> versions(long workspaceId, Collection<Long> versionIds) {
        return jdbc
                .sql("""
                        SELECT v.*,e.key,e.state,v.id=e.current_version_id AS current
                        FROM public.learning_entry_version v
                        JOIN public.learning_entry e ON e.id=v.learning_entry_id AND e.workspace_id=v.workspace_id
                        WHERE v.workspace_id=:workspace AND v.id=ANY(:wanted) AND v.published_at IS NOT NULL
                        """)
                .param("workspace", workspaceId)
                .param("wanted", versionIds.toArray(Long[]::new))
                .query(LearningEntryLookup::version)
                .list()
                .stream()
                .collect(Collectors.toMap(Version::id, Function.identity()));
    }

    private static Version version(ResultSet row, int ignored) throws SQLException {
        var source = row.getString("source");
        return new Version(
                row.getLong("id"),
                row.getLong("learning_entry_id"),
                row.getString("key"),
                LearningType.valueOf(row.getString("type")),
                LearningState.valueOf(row.getString("state")),
                row.getInt("number"),
                row.getBoolean("current"),
                row.getString("name"),
                row.getString("summary"),
                row.getString("page"),
                row.getString("done_when"),
                row.getObject("minutes", Integer.class),
                source == null ? null : LearningSource.valueOf(source),
                row.getString("web_address"));
    }

    private static final String OUTCOMES = """
        WITH named AS (
            SELECT id,kind FROM public.learning_entry WHERE workspace_id=:workspace AND id=ANY(:named)
        ), direct AS (
            SELECT n.id AS named,n.id AS outcome FROM named n WHERE n.kind='OUTCOME'
            UNION
            SELECT n.id,l.to_id FROM named n
            JOIN public.learning_link l ON l.from_id=n.id AND l.workspace_id=:workspace
              AND l.to_type IN ('COMPETENCY','LEARNING_OUTCOME')
            WHERE n.kind<>'OUTCOME'
        ), reached AS (
            SELECT named,outcome FROM direct
            UNION
            SELECT d.named,l.to_id FROM direct d
            JOIN public.learning_entry o ON o.id=d.outcome AND o.workspace_id=:workspace AND o.state='ACTIVE'
            JOIN public.learning_link l ON l.from_id=o.id AND l.workspace_id=o.workspace_id
        ), outcomes AS (
            SELECT e.named,e.outcome,o.type FROM reached e
            JOIN public.learning_entry o ON o.id=e.outcome AND o.workspace_id=:workspace AND o.state='ACTIVE'
        )
        """;

    @Override
    public Map<Long, Set<Long>> outcomes(long workspaceId, Collection<Long> named) {
        return jdbc
                .sql(OUTCOMES + "SELECT named,outcome FROM outcomes")
                .param("workspace", workspaceId)
                .param("named", named.toArray(Long[]::new))
                .query((row, _) -> Map.entry(row.getLong("named"), row.getLong("outcome")))
                .list()
                .stream()
                .collect(Collectors.groupingBy(
                        Map.Entry::getKey, Collectors.mapping(Map.Entry::getValue, Collectors.toSet())));
    }

    @Override
    public List<Entry> offers(long workspaceId, Collection<Long> named) {
        var ids = jdbc.sql(OUTCOMES + """
                , near AS (
                    SELECT l.to_id AS id,0 AS distance,l.position FROM named n
                    JOIN public.learning_link l ON l.from_id=n.id AND l.workspace_id=:workspace AND l.to_type='ACTIVITY'
                    UNION ALL
                    SELECT l.from_id,0,l.position FROM named n
                    JOIN public.learning_link l ON l.to_id=n.id AND l.workspace_id=:workspace
                    WHERE n.kind<>'OUTCOME'
                    UNION ALL
                    SELECT l.from_id,CASE o.type WHEN 'LEARNING_OUTCOME' THEN 1 ELSE 2 END,l.position FROM outcomes o
                    JOIN public.learning_link l ON l.to_id=o.outcome AND l.workspace_id=:workspace
                )
                SELECT e.id FROM near n
                JOIN public.learning_entry e ON e.id=n.id AND e.workspace_id=:workspace AND e.state='ACTIVE'
                  AND e.kind<>'OUTCOME' AND e.id<>ALL(:named)
                GROUP BY e.id,e.key ORDER BY min(n.distance),min(n.position),e.key
                """)
                .param("workspace", workspaceId)
                .param("named", named.toArray(Long[]::new))
                .query((row, _) -> row.getLong("id"))
                .list();
        var entries = named(workspaceId, ids).stream().collect(Collectors.toMap(Entry::id, Function.identity()));
        return ids.stream().map(entries::get).filter(Objects::nonNull).toList();
    }

    @Override
    public Map<Long, OutcomeName> outcomeNames(Collection<Long> ids) {
        return jdbc
                .sql("SELECT outcome_id,key,type,name FROM public.outcome_names(:ids)")
                .param("ids", ids.toArray(Long[]::new))
                .query((row, _) -> new OutcomeName(
                        row.getLong("outcome_id"),
                        row.getString("key"),
                        LearningType.valueOf(row.getString("type")),
                        row.getString("name")))
                .list()
                .stream()
                .collect(Collectors.toMap(OutcomeName::id, Function.identity()));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Entry> holdOutcome(long workspaceId, String key) {
        return jdbc.sql("""
                SELECT id FROM public.learning_entry
                WHERE workspace_id=:workspace AND key=:key AND kind='OUTCOME' FOR KEY SHARE
                """)
                .param("workspace", workspaceId)
                .param("key", key)
                .query(Long.class)
                .optional()
                .flatMap(id -> named(workspaceId, List.of(id)).stream().findFirst());
    }

    private JdbcClient.StatementSpec published(String which, long workspaceId) {
        return jdbc.sql(PUBLISHED + which).param("workspace", workspaceId);
    }

    private static Entry entry(ResultSet row, int ignored) throws SQLException {
        return new Entry(
                row.getLong("id"),
                row.getString("key"),
                LearningType.valueOf(row.getString("type")),
                LearningState.valueOf(row.getString("state")),
                row.getLong("current_version_id"),
                row.getString("name"),
                row.getString("summary"),
                row.getString("icon"),
                row.getString("color"),
                List.of((String[]) row.getArray("helps_with").getArray()),
                List.of((String[]) row.getArray("helped_by").getArray()));
    }
}
