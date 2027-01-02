package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.learning.LearningKind;
import de.tum.cit.aet.hephaestus.learning.LearningLink;
import de.tum.cit.aet.hephaestus.learning.LearningRefDTO;
import de.tum.cit.aet.hephaestus.learning.LearningSource;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningEntryDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LinkedLearningEntryDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.ManagedLearningEntryDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.ManagedLearningEntryDTO.Origin;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** The entries as people and admins read them, each list in one statement. The caller has bound the workspace. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class LearningReadRepository {
    /** The words of an entry {@code %1$s}: those of its current version, or of its draft if it has none. */
    private static final String WORDS = """
         LEFT JOIN public.learning_entry_version %1$sv ON %1$sv.id=%1$s.current_version_id AND %1$sv.workspace_id=%1$s.workspace_id
         LEFT JOIN public.learning_entry_version %1$sd ON %1$sd.learning_entry_id=%1$s.id AND %1$sd.workspace_id=%1$s.workspace_id
           AND %1$sd.published_at IS NULL AND NOT %1$sd.from_catalog
        """;

    /** Outcomes, activities, resources. The competencies come first and in their order. */
    private static final String PLACE =
            "array_position(ARRAY['OUTCOME','ACTIVITY','RESOURCE'],%1$s.kind::text),%1$s.position NULLS LAST,%2$s,%1$s.key";

    /** The entries at the other end of the links of the entry {@code e}. */
    private static final String LINKED = """
        coalesce((SELECT jsonb_agg(jsonb_build_object('key',o.key,'kind',o.kind,'type',o.type,
              'name',coalesce(ov.name,od.name),'state',o.state,'summary',coalesce(ov.summary,od.summary),
              'minutes',coalesce(ov.minutes,od.minutes),'source',coalesce(ov.source,od.source)) ORDER BY %1$s)
            FROM public.learning_link l
            JOIN public.learning_entry o ON o.id=l.%2$s_id AND o.workspace_id=l.workspace_id
        """ + WORDS.formatted("o") + """
            WHERE l.%3$s_id=e.id AND l.workspace_id=e.workspace_id AND (:all OR o.state='ACTIVE')),'[]') AS %4$s
        """;

    private static final String LINKS =
            LINKED.formatted(PLACE.formatted("o", "lower(coalesce(ov.name,od.name))"), "to", "from", "helps_with") + ","
                    + LINKED.formatted("l.position,o.key", "from", "to", "helped_by");

    private final JdbcClient jdbc;
    private final JsonMapper json;

    /** An entry as the stored version has it, also with a place that this reader perhaps cannot open. */
    public Optional<LearningEntryDTO> entry(long workspace, String key) {
        return jdbc.sql("SELECT e.key,e.kind,e.state,e.icon,e.color,ev.*," + LINKS + """
                ,coalesce((SELECT jsonb_agg(jsonb_build_object('fileName',p.file_name,'svg',p.svg) ORDER BY p.file_name)
                    FROM public.learning_entry_picture p
                    WHERE p.learning_entry_version_id=ev.id AND p.workspace_id=ev.workspace_id),'[]') AS pictures
                FROM public.learning_entry e
                JOIN public.learning_entry_version ev ON ev.id=e.current_version_id AND ev.workspace_id=e.workspace_id
                WHERE e.workspace_id=:workspace AND e.key=:key
                """)
                .param("workspace", workspace)
                .param("key", key)
                .param("all", false)
                .query((row, _) -> LearningEntryDTO.of(
                        ref(row),
                        LearningEntryRepository.content(row, json),
                        row.getString("icon"),
                        row.getString("color"),
                        row.getInt("number"),
                        row.getTimestamp("published_at").toInstant(),
                        linked(row.getString("helps_with")),
                        linked(row.getString("helped_by"))))
                .optional();
    }

    private static LearningRefDTO ref(ResultSet row) throws SQLException {
        return new LearningRefDTO(
                row.getString("key"),
                LearningKind.valueOf(row.getString("kind")),
                LearningType.valueOf(row.getString("type")),
                row.getString("name"),
                LearningState.valueOf(row.getString("state")));
    }

    /**
     * The entries of one kind that are in use: the competencies in the order of the workspace, everything else by name.
     *
     * @param type only entries of this type, or null for all
     */
    public List<ListedEntry> inUse(long workspace, LearningKind kind, @Nullable LearningType type) {
        return jdbc.sql("""
                SELECT e.key,e.type,e.icon,e.color,ev.name,ev.summary,ev.done_when,ev.minutes,ev.source,
                """ + LINKS + """
                FROM public.learning_entry e
                JOIN public.learning_entry_version ev ON ev.id=e.current_version_id AND ev.workspace_id=e.workspace_id
                WHERE e.workspace_id=:workspace AND e.state='ACTIVE' AND e.kind=:kind
                  AND (CAST(:type AS text) IS NULL OR e.type=:type)
                ORDER BY e.position NULLS LAST,lower(ev.name),e.key
                """)
                .param("workspace", workspace)
                .param("kind", kind.name())
                .param("type", type == null ? null : type.name())
                .param("all", false)
                .query((row, _) -> {
                    var source = row.getString("source");
                    return new ListedEntry(
                            row.getString("key"),
                            LearningType.valueOf(row.getString("type")),
                            row.getString("name"),
                            row.getString("summary"),
                            row.getString("icon"),
                            row.getString("color"),
                            row.getString("done_when"),
                            row.getObject("minutes", Integer.class),
                            source == null ? null : LearningSource.valueOf(source),
                            linked(row.getString("helps_with")),
                            linked(row.getString("helped_by")));
                })
                .list();
    }

    /** @param revision of the draft, or null if the entry has none */
    record Managed(
            ManagedLearningEntryDTO entry,
            @Nullable Integer revision,
            @Nullable Instant updatedAt,
            @Nullable Long updatedBy) {}

    /**
     * Every entry in every state: outcomes, activities and resources. The competencies have their order, everything
     * else its name.
     *
     * @param released the versions of a last decision for which the catalog now has other words
     * @param named what names an entry outside of Learning, by the entry
     */
    public List<Managed> managed(long workspace, Set<Long> released, Map<Long, List<LearningLink>> named) {
        return jdbc.sql(
                        "SELECT e.*,coalesce(ev.name,ed.name) AS name,ev.number,ed.revision,ed.updated_at,ed.updated_by_id,"
                                + LINKS + "FROM public.learning_entry e" + WORDS.formatted("e")
                                + " WHERE e.workspace_id=:workspace ORDER BY "
                                + PLACE.formatted("e", "lower(coalesce(ev.name,ed.name))"))
                .param("workspace", workspace)
                .param("all", true)
                .query((row, _) -> {
                    var ref = ref(row);
                    var current = row.getObject("current_version_id", Long.class);
                    var decision = row.getObject("catalog_version_id", Long.class);
                    var updated = row.getTimestamp("updated_at");
                    return new Managed(
                            new ManagedLearningEntryDTO(
                                    ref.key(),
                                    ref.kind(),
                                    ref.type(),
                                    ref.name(),
                                    ref.state(),
                                    row.getString("icon"),
                                    row.getString("color"),
                                    row.getObject("position", Integer.class),
                                    row.getObject("number", Integer.class),
                                    row.getString("catalog_key") == null
                                            ? Origin.OWN
                                            : Objects.equals(current, decision) ? Origin.CATALOG : Origin.CHANGED_HERE,
                                    decision != null && released.contains(decision),
                                    null,
                                    refs(row.getString("helps_with")),
                                    refs(row.getString("helped_by")),
                                    named.getOrDefault(row.getLong("id"), List.of())),
                            row.getObject("revision", Integer.class),
                            updated == null ? null : updated.toInstant(),
                            row.getObject("updated_by_id", Long.class));
                })
                .list();
    }

    private List<LearningRefDTO> refs(String rows) {
        return List.of(json.readValue(rows, LearningRefDTO[].class));
    }

    private List<LinkedLearningEntryDTO> linked(String rows) {
        return List.of(json.readValue(rows, LinkedLearningEntryDTO[].class));
    }
}
