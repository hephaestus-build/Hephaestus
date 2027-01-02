package de.tum.cit.aet.hephaestus.learning.outcomes;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The order and the look of the competencies. The caller holds the lock of the workspace. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class CompetencyRepository {
    private final JdbcClient jdbc;

    /** Every competency in every state, in the order of the workspace. */
    public List<String> order(long workspace) {
        return jdbc.sql("""
                SELECT key FROM public.learning_entry WHERE workspace_id=:workspace AND type='COMPETENCY'
                ORDER BY position,key
                """)
                .param("workspace", workspace)
                .query((row, _) -> row.getString("key"))
                .list();
    }

    public void setOrder(long workspace, List<String> keys) {
        jdbc.sql("""
                UPDATE public.learning_entry e SET position=o.place-1
                FROM unnest(CAST(:keys AS text[])) WITH ORDINALITY AS o(key,place)
                WHERE e.workspace_id=:workspace AND e.type='COMPETENCY' AND e.key=o.key
                """)
                .param("workspace", workspace)
                .param("keys", keys.toArray(String[]::new))
                .update();
    }

    public void setLook(long workspace, long competency, @Nullable String icon, @Nullable String color) {
        jdbc.sql("UPDATE public.learning_entry SET icon=:icon,color=:color WHERE workspace_id=:workspace AND id=:id")
                .param("workspace", workspace)
                .param("id", competency)
                .param("icon", icon)
                .param("color", color)
                .update();
    }
}
