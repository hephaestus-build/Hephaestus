package de.tum.cit.aet.hephaestus.learning.material;

import de.tum.cit.aet.hephaestus.learning.material.contract.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningState;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class LearningEntryLookup implements LearningEntries {
    private static final String PUBLISHED = """
        SELECT e.id,e.key,e.kind,e.state,e.current_version_id,e.icon,e.color,v.name,v.summary,
               ARRAY(SELECT c.key FROM public.competency_material l
                     JOIN public.learning_entry c ON c.id=l.competency_id AND c.workspace_id=l.workspace_id
                     WHERE l.material_id=e.id AND l.workspace_id=e.workspace_id AND c.state='ACTIVE'
                     ORDER BY c.position,c.key) AS competencies,
               ARRAY(SELECT m.key FROM public.competency_material l
                     JOIN public.learning_entry m ON m.id=l.material_id AND m.workspace_id=l.workspace_id
                     WHERE l.competency_id=e.id AND l.workspace_id=e.workspace_id AND m.state='ACTIVE'
                     ORDER BY l.position,m.key) AS material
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
        return published(" AND e.id=ANY(:wanted)", workspaceId)
                .param("wanted", ids.toArray(Long[]::new))
                .query(LearningEntryLookup::entry)
                .list();
    }

    @Override
    public List<Entry> inUse(long workspaceId) {
        return published("""
                 AND e.state='ACTIVE'
                ORDER BY e.kind<>'COMPETENCY',CASE e.kind WHEN 'COMPETENCY' THEN e.position ELSE 0 END,v.name,e.key
                """, workspaceId).query(LearningEntryLookup::entry).list();
    }

    @Override
    public Map<Long, Version> versions(long workspaceId, Collection<Long> versionIds) {
        return jdbc
                .sql("""
                        SELECT v.id,v.learning_entry_id,e.key,e.kind,e.state,v.number,
                               v.id=e.current_version_id AS current,v.name,v.summary,v.page
                        FROM public.learning_entry_version v
                        JOIN public.learning_entry e ON e.id=v.learning_entry_id AND e.workspace_id=v.workspace_id
                        WHERE v.workspace_id=:workspace AND v.id=ANY(:wanted) AND v.published_at IS NOT NULL
                        """)
                .param("workspace", workspaceId)
                .param("wanted", versionIds.toArray(Long[]::new))
                .query((row, _) -> new Version(
                        row.getLong("id"),
                        row.getLong("learning_entry_id"),
                        row.getString("key"),
                        LearningKind.valueOf(row.getString("kind")),
                        LearningState.valueOf(row.getString("state")),
                        row.getInt("number"),
                        row.getBoolean("current"),
                        row.getString("name"),
                        row.getString("summary"),
                        row.getString("page")))
                .list()
                .stream()
                .collect(Collectors.toMap(Version::id, Function.identity()));
    }

    @Override
    public Map<Long, CompetencyName> competencyNames(Collection<Long> ids) {
        return jdbc
                .sql("SELECT competency_id,workspace_slug,key,name FROM public.competency_names(:ids)")
                .param("ids", ids.toArray(Long[]::new))
                .query((row, _) -> new CompetencyName(
                        row.getLong("competency_id"),
                        row.getString("workspace_slug"),
                        row.getString("key"),
                        row.getString("name")))
                .list()
                .stream()
                .collect(Collectors.toMap(CompetencyName::id, Function.identity()));
    }

    @Override
    public Optional<Entry> holdCompetency(long workspaceId, String key) {
        return jdbc.sql("""
                SELECT id FROM public.learning_entry
                WHERE workspace_id=:workspace AND key=:key AND kind='COMPETENCY' FOR KEY SHARE
                """)
                .param("workspace", workspaceId)
                .param("key", key)
                .query(Long.class)
                .optional()
                .flatMap(id -> withIds(workspaceId, List.of(id)).stream().findFirst());
    }

    private JdbcClient.StatementSpec published(String which, long workspaceId) {
        return jdbc.sql(PUBLISHED + which).param("workspace", workspaceId);
    }

    private static Entry entry(ResultSet row, int ignored) throws SQLException {
        return new Entry(
                row.getLong("id"),
                row.getString("key"),
                LearningKind.valueOf(row.getString("kind")),
                LearningState.valueOf(row.getString("state")),
                row.getLong("current_version_id"),
                row.getString("name"),
                row.getString("summary"),
                row.getString("icon"),
                row.getString("color"),
                List.of((String[]) row.getArray("competencies").getArray()),
                List.of((String[]) row.getArray("material").getArray()));
    }
}
