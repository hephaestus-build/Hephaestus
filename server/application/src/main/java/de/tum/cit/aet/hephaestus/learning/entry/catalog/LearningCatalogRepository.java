package de.tum.cit.aet.hephaestus.learning.entry.catalog;

import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.CatalogContentDTO;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the instance admins changed in the catalog. An entry that is as the release brings it can have no row. A later
 * release can bring an entry with another type, so each write also stores the type that the admin saw. Only a
 * competency has a place, so another type loses it.
 */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class LearningCatalogRepository {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    /**
     * @param content null for the text of the release
     * @param position null for the place that the release gives
     */
    record Row(
            LearningType type,
            @Nullable CatalogContentDTO content,
            @Nullable CatalogContentDTO base,
            @Nullable Integer position,
            boolean offered) {}

    /** No second admin changes the catalog until this transaction ends. An entry of the release has no row to lock. */
    public void lock() {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext('hephaestus'),hashtext('learning-catalog'))")
                .query()
                .singleRow();
    }

    /** The rows by their key. */
    public Map<String, Row> all() {
        var rows = new HashMap<String, Row>();
        jdbc.sql("""
                SELECT key,type,content,base,position,excluded_at IS NULL AS offered FROM public.learning_catalog_entry
                """).query(row -> {
            rows.put(
                    row.getString("key"),
                    new Row(
                            LearningType.valueOf(row.getString("type")),
                            content(row.getString("content")),
                            content(row.getString("base")),
                            row.getObject("position", Integer.class),
                            row.getBoolean("offered")));
        });
        return rows;
    }

    /** Keeps the first base: the released text that the admin saw when they wrote their own. */
    public void save(
            String key,
            LearningType type,
            CatalogContentDTO content,
            @Nullable CatalogContentDTO base,
            @Nullable Integer position) {
        jdbc.sql("""
                INSERT INTO public.learning_catalog_entry(key,type,content,base,position)
                SELECT :key,:type,CAST(:content AS jsonb),CAST(:base AS jsonb),CAST(:position AS integer)
                ON CONFLICT (key) DO UPDATE SET type=excluded.type,content=excluded.content,
                    base=coalesce(learning_catalog_entry.base,excluded.base),
                    position=CASE excluded.type WHEN 'COMPETENCY' THEN learning_catalog_entry.position END,
                    updated_at=now()
                """)
                .param("key", key)
                .param("type", type.name())
                .param("content", json.writeValueAsString(content))
                .param("base", base == null ? null : json.writeValueAsString(base))
                .param("position", position)
                .update();
    }

    public void setBase(String key, CatalogContentDTO base) {
        jdbc.sql("UPDATE public.learning_catalog_entry SET base=CAST(:base AS jsonb),updated_at=now() WHERE key=:key")
                .param("key", key)
                .param("base", json.writeValueAsString(base))
                .update();
    }

    /** Goes back to the text of the release. The place and the exclusion stay. */
    public void restore(String key) {
        jdbc.sql("UPDATE public.learning_catalog_entry SET content=NULL,base=NULL,updated_at=now() WHERE key=:key")
                .param("key", key)
                .update();
    }

    public void setOffered(String key, LearningType type, boolean offered) {
        jdbc.sql("""
                INSERT INTO public.learning_catalog_entry(key,type,excluded_at)
                VALUES (:key,:type,CASE WHEN :offered THEN NULL ELSE now() END)
                ON CONFLICT (key) DO UPDATE SET type=excluded.type,excluded_at=excluded.excluded_at,
                    position=CASE excluded.type WHEN 'COMPETENCY' THEN learning_catalog_entry.position END,
                    updated_at=now()
                """)
                .param("key", key)
                .param("type", type.name())
                .param("offered", offered)
                .update();
    }

    public void setOrder(List<String> competencies) {
        for (int place = 0; place < competencies.size(); place++)
            jdbc.sql("""
                    INSERT INTO public.learning_catalog_entry(key,type,position) VALUES (:key,'COMPETENCY',:place)
                    ON CONFLICT (key) DO UPDATE SET type=excluded.type,position=excluded.position,
                        updated_at=now()
                    """)
                    .param("key", competencies.get(place))
                    .param("place", place)
                    .update();
    }

    public void delete(String key) {
        jdbc.sql("DELETE FROM public.learning_catalog_entry WHERE key=:key")
                .param("key", key)
                .update();
    }

    private @Nullable CatalogContentDTO content(@Nullable String stored) {
        return stored == null ? null : json.readValue(stored, CatalogContentDTO.class);
    }
}
