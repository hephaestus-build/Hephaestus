package de.tum.cit.aet.hephaestus.learning.material;

import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningRefDTO;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningState;
import de.tum.cit.aet.hephaestus.learning.material.dto.CompetencyDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningDraftInfoDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningEntryDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningMaterialDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningPictureDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.ManagedLearningEntryDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.ManagedLearningEntryDTO.Origin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** What people read of Learning, and the list that an admin works on. No list asks once for each entry. */
@Service
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class LearningReads {
    /** The words of an entry {@code %1$s}: those of its current version, or of its draft if it has none. */
    private static final String WORDS = """
         LEFT JOIN public.learning_entry_version %1$sv ON %1$sv.id=%1$s.current_version_id AND %1$sv.workspace_id=%1$s.workspace_id
         LEFT JOIN public.learning_entry_version %1$sd ON %1$sd.learning_entry_id=%1$s.id AND %1$sd.workspace_id=%1$s.workspace_id
           AND %1$sd.published_at IS NULL AND NOT %1$sd.from_catalog
        """;

    private static final String LINKED = """
        coalesce((SELECT jsonb_agg(jsonb_build_object('key',o.key,'kind',o.kind,'name',coalesce(ov.name,od.name),
              'state',o.state) ORDER BY %1$s,o.key)
            FROM public.competency_material l
            JOIN public.learning_entry o ON o.id=l.%2$s_id AND o.workspace_id=l.workspace_id
        """ + WORDS.formatted("o") + """
            WHERE l.%3$s_id=e.id AND l.workspace_id=e.workspace_id AND (:all OR o.state='ACTIVE')),'[]') AS %4$s
        """;
    private static final String MATERIAL = LINKED.formatted("l.position", "material", "competency", "material");
    private static final String COMPETENCIES = LINKED.formatted("o.position", "competency", "material", "competencies");

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final OwnerScope owners;
    private final AccountReferenceService accounts;
    private final LearningEntryRepository entries;
    private final OfferedTexts catalog;

    /** An entry in its published words. It opens also when it is archived, because older Checks and Findings name it. */
    public LearningEntryDTO entry(WorkspaceContext ctx, String key) {
        owners.ofWorkspaceJob(ctx.id());
        return jdbc.sql("SELECT e.*,ev.name,ev.summary,ev.page,ev.number,ev.published_at," + MATERIAL + ","
                        + COMPETENCIES
                        + """
                ,coalesce((SELECT jsonb_agg(jsonb_build_object('fileName',p.file_name,'svg',p.svg) ORDER BY p.file_name)
                    FROM public.learning_entry_picture p
                    WHERE p.learning_entry_version_id=ev.id AND p.workspace_id=ev.workspace_id),'[]') AS pictures
                FROM public.learning_entry e
                JOIN public.learning_entry_version ev ON ev.id=e.current_version_id AND ev.workspace_id=e.workspace_id
                WHERE e.workspace_id=:workspace AND e.key=:key
                """)
                .param("workspace", ctx.id())
                .param("key", key)
                .param("all", false)
                .query((row, _) -> new LearningEntryDTO(
                        row.getString("key"),
                        LearningKind.valueOf(row.getString("kind")),
                        LearningState.valueOf(row.getString("state")),
                        row.getString("name"),
                        row.getString("summary"),
                        row.getString("page"),
                        List.of(json.readValue(row.getString("pictures"), LearningPictureDTO[].class)),
                        row.getString("icon"),
                        row.getString("color"),
                        row.getInt("number"),
                        row.getTimestamp("published_at").toInstant(),
                        refs(row.getString("material")),
                        refs(row.getString("competencies"))))
                .optional()
                .orElseThrow(() -> new EntityNotFoundException("Competency or practice", key));
    }

    /** The competencies in use, in the order of the workspace. */
    public List<CompetencyDTO> competencies(WorkspaceContext ctx) {
        owners.ofWorkspaceJob(ctx.id());
        return jdbc.sql("SELECT e.key,e.icon,e.color,ev.name,ev.summary," + MATERIAL + """
                FROM public.learning_entry e
                JOIN public.learning_entry_version ev ON ev.id=e.current_version_id AND ev.workspace_id=e.workspace_id
                WHERE e.workspace_id=:workspace AND e.state='ACTIVE' AND e.kind='COMPETENCY' ORDER BY e.position,e.key
                """)
                .param("workspace", ctx.id())
                .param("all", false)
                .query((row, _) -> new CompetencyDTO(
                        row.getString("key"),
                        row.getString("name"),
                        row.getString("summary"),
                        row.getString("icon"),
                        row.getString("color"),
                        refs(row.getString("material"))))
                .list();
    }

    /** The material in use, by its name. */
    public List<LearningMaterialDTO> material(WorkspaceContext ctx, @Nullable LearningKind kind) {
        owners.ofWorkspaceJob(ctx.id());
        return jdbc.sql("SELECT e.key,e.kind,ev.name,ev.summary," + COMPETENCIES + """
                FROM public.learning_entry e
                JOIN public.learning_entry_version ev ON ev.id=e.current_version_id AND ev.workspace_id=e.workspace_id
                WHERE e.workspace_id=:workspace AND e.state='ACTIVE' AND e.kind<>'COMPETENCY'
                  AND (CAST(:kind AS text) IS NULL OR e.kind=:kind)
                ORDER BY lower(ev.name),e.key
                """)
                .param("workspace", ctx.id())
                .param("kind", kind == null ? null : kind.name())
                .param("all", false)
                .query((row, _) -> new LearningMaterialDTO(
                        row.getString("key"),
                        LearningKind.valueOf(row.getString("kind")),
                        row.getString("name"),
                        row.getString("summary"),
                        refs(row.getString("competencies"))))
                .list();
    }

    private record Managed(
            ManagedLearningEntryDTO entry,
            @Nullable Integer revision,
            @Nullable Instant updatedAt,
            @Nullable Long updatedBy) {}

    /** Every entry in every state: the competencies in their order, then the material by its name. */
    public List<ManagedLearningEntryDTO> managed(WorkspaceContext ctx) {
        owners.ofWorkspaceJob(ctx.id());
        var offered = catalog.words();
        // The version of the last decision, and the words that the catalog has for it now.
        var decided = new HashMap<Long, LearningContentDTO>();
        for (var entry : entries.all(ctx.id())) {
            var words = OfferedTexts.of(entry, offered);
            var version = entry.catalogVersionId();
            if (entry.state() != LearningState.ARCHIVED && words != null && version != null)
                decided.put(version, words);
        }
        var released = entries.versions(ctx.id(), decided.keySet()).values().stream()
                .filter(version -> OfferedTexts.changed(decided.get(version.id()), version.content()))
                .map(LearningEntryRepository.Version::id)
                .collect(Collectors.toSet());
        var rows = jdbc.sql(
                        "SELECT e.*,coalesce(ev.name,ed.name) AS name,ev.number,ed.revision,ed.updated_at,ed.updated_by_id,"
                                + MATERIAL + "," + COMPETENCIES + "FROM public.learning_entry e" + WORDS.formatted("e")
                                + """
                WHERE e.workspace_id=:workspace ORDER BY e.kind<>'COMPETENCY',
                  CASE e.kind WHEN 'COMPETENCY' THEN e.position ELSE 0 END,lower(coalesce(ev.name,ed.name)),e.key
                """)
                .param("workspace", ctx.id())
                .param("all", true)
                .query((row, _) -> {
                    var kind = LearningKind.valueOf(row.getString("kind"));
                    var current = row.getObject("current_version_id", Long.class);
                    var decision = row.getObject("catalog_version_id", Long.class);
                    var updated = row.getTimestamp("updated_at");
                    return new Managed(
                            new ManagedLearningEntryDTO(
                                    row.getString("key"),
                                    kind,
                                    row.getString("name"),
                                    LearningState.valueOf(row.getString("state")),
                                    row.getString("icon"),
                                    row.getString("color"),
                                    kind == LearningKind.COMPETENCY ? row.getInt("position") : null,
                                    row.getObject("number", Integer.class),
                                    row.getString("catalog_key") == null
                                            ? Origin.OWN
                                            : Objects.equals(current, decision) ? Origin.CATALOG : Origin.CHANGED_HERE,
                                    decision != null && released.contains(decision),
                                    null,
                                    refs(row.getString("material")),
                                    refs(row.getString("competencies"))),
                            row.getObject("revision", Integer.class),
                            updated == null ? null : updated.toInstant(),
                            row.getObject("updated_by_id", Long.class));
                })
                .list();
        var people = accounts.references(
                ctx.id(),
                rows.stream().map(Managed::updatedBy).filter(Objects::nonNull).collect(Collectors.toSet()));
        return rows.stream()
                .map(row -> {
                    var revision = row.revision();
                    var updatedAt = row.updatedAt();
                    if (revision == null || updatedAt == null) return row.entry();
                    var by = row.updatedBy();
                    return row.entry()
                            .withDraft(
                                    new LearningDraftInfoDTO(revision, updatedAt, by == null ? null : people.get(by)));
                })
                .toList();
    }

    private List<LearningRefDTO> refs(String rows) {
        return List.of(json.readValue(rows, LearningRefDTO[].class));
    }
}
