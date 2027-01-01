package de.tum.cit.aet.hephaestus.learning.material;

import de.tum.cit.aet.hephaestus.learning.material.contract.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningState;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class LearningEntryLookup implements LearningEntries {
    private static final String PUBLISHED = """
        SELECT e.id,e.key,e.kind,e.state,v.name,v.summary,
               ARRAY(SELECT c.key FROM public.competency_material l
                     JOIN public.learning_entry c ON c.id=l.competency_id AND c.workspace_id=l.workspace_id
                     WHERE l.material_id=e.id AND l.workspace_id=e.workspace_id AND c.state='ACTIVE'
                     ORDER BY c.position,c.key) AS competencies
        FROM public.learning_entry e
        JOIN public.learning_entry_version v ON v.id=e.current_version_id AND v.workspace_id=e.workspace_id
        WHERE e.workspace_id=:workspace
        """;

    private final JdbcClient jdbc;

    @Override
    public List<Entry> withKeys(long workspaceId, Collection<String> keys) {
        return read(" AND e.key=ANY(:wanted)", workspaceId, keys.toArray(String[]::new));
    }

    @Override
    public List<Entry> withIds(long workspaceId, Collection<Long> ids) {
        return read(" AND e.id=ANY(:wanted)", workspaceId, ids.toArray(Long[]::new));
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

    private List<Entry> read(String which, long workspaceId, Object[] wanted) {
        return jdbc.sql(PUBLISHED + which)
                .param("workspace", workspaceId)
                .param("wanted", wanted)
                .query((row, _) -> new Entry(
                        row.getLong("id"),
                        row.getString("key"),
                        LearningKind.valueOf(row.getString("kind")),
                        LearningState.valueOf(row.getString("state")),
                        row.getString("name"),
                        row.getString("summary"),
                        List.of((String[]) row.getArray("competencies").getArray())))
                .list();
    }
}
