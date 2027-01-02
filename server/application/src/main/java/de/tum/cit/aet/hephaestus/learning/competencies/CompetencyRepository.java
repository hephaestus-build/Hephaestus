package de.tum.cit.aet.hephaestus.learning.competencies;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The order of the competencies and of the material in each of them. The caller holds the lock of the workspace. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class CompetencyRepository {
    private final JdbcClient jdbc;

    /** Every competency in every state, in the order of the workspace. */
    public List<String> order(long workspace) {
        return jdbc.sql("""
                SELECT key FROM public.learning_entry WHERE workspace_id=:workspace AND kind='COMPETENCY'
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
                WHERE e.workspace_id=:workspace AND e.kind='COMPETENCY' AND e.key=o.key
                """)
                .param("workspace", workspace)
                .param("keys", keys.toArray(String[]::new))
                .update();
    }

    public List<String> material(long workspace, long competency) {
        return jdbc.sql("""
                SELECT m.key FROM public.competency_material l
                JOIN public.learning_entry m ON m.id=l.material_id AND m.workspace_id=l.workspace_id
                WHERE l.workspace_id=:workspace AND l.competency_id=:competency ORDER BY l.position,m.key
                """)
                .param("workspace", workspace)
                .param("competency", competency)
                .query((row, _) -> row.getString("key"))
                .list();
    }

    /** Replaces the material of a competency. Answers how many of these keys are material of the workspace. */
    public int setMaterial(long workspace, long competency, List<String> keys) {
        jdbc.sql("DELETE FROM public.competency_material WHERE workspace_id=:workspace AND competency_id=:competency")
                .param("workspace", workspace)
                .param("competency", competency)
                .update();
        return jdbc.sql("""
                INSERT INTO public.competency_material(workspace_id,competency_id,material_id,material_kind,position)
                SELECT m.workspace_id,:competency,m.id,m.kind,o.place-1
                FROM unnest(CAST(:keys AS text[])) WITH ORDINALITY AS o(key,place)
                JOIN public.learning_entry m ON m.key=o.key AND m.workspace_id=:workspace AND m.kind<>'COMPETENCY'
                """)
                .param("workspace", workspace)
                .param("competency", competency)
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
