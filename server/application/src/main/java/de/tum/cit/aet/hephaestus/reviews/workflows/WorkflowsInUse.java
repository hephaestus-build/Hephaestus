package de.tum.cit.aet.hephaestus.reviews.workflows;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * The Workflows that are on. One without questions, as an earlier release packed it, starts no Review, and neither does
 * one while each practice that it asks about is archived.
 */
@Repository
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WorkflowsInUse {
    /** The roles whose holders a Review knows before it starts. Nobody is asked first about another one. */
    private static final Map<String, AboutRole> ROLES = Map.of(
            "author", AboutRole.AUTHOR,
            "merged_by", AboutRole.MERGER,
            "reviewer", AboutRole.REVIEWER,
            "assignee", AboutRole.ASSIGNEE);

    private final JdbcClient jdbc;
    private final OwnerScope owners;
    private final IntegrationManifestRegistry manifests;

    public List<WorkflowInUse> all(long workspaceId) {
        owners.ofWorkspaceJob(workspaceId);
        return jdbc.sql("""
                SELECT h.workflow_key,v.id,coalesce(v.runtime_package->'graph'->>'name',h.workflow_key) AS name,
                  v.review_on->>'item' AS item_kind,h.turned_off_at,
                  jsonb_array_length(v.runtime_package->'roles')>0 AS needs_model,
                  array(SELECT e.event FROM jsonb_array_elements_text(v.review_on->'events') e(event)
                    WHERE NOT EXISTS (SELECT FROM reviews.workflow_event_off o WHERE o.workspace_id=h.workspace_id
                      AND o.workflow_key=h.workflow_key AND o.event=e.event)) AS events,
                  array(SELECT r.need->>'partType'
                    FROM jsonb_array_elements(cast(v.files->>'criteria.json' AS jsonb)->'reads') r(need)
                    WHERE r.need->>'required'='true' AND r.need->>'partType' IS NOT NULL) AS required,
                  array(SELECT r.need->>'relation'
                    FROM jsonb_array_elements(cast(v.files->>'criteria.json' AS jsonb)->'reads') r(need)
                    WHERE r.need->>'relation' IS NOT NULL) AS relations,
                  array(SELECT DISTINCT k.responsible_role FROM reviews.workflow_version_criterion w
                    JOIN reviews.criterion k ON k.id=w.criterion_id AND k.workspace_id=w.workspace_id
                    WHERE w.workspace_id=v.workspace_id AND w.workflow_version_id=v.id
                      AND k.responsible_scope='ITEM') AS roles
                FROM workflow_head h JOIN workflow_version v
                  ON v.workspace_id=h.workspace_id AND v.workflow_key=h.workflow_key AND v.id=h.active_version_id
                WHERE h.workspace_id=:workspace AND v.review_on IS NOT NULL AND v.runtime_package IS NOT NULL
                  AND EXISTS (SELECT FROM reviews.workflow_version_criterion w
                    LEFT JOIN reviews.criterion_basis b ON b.criterion_version_id=w.criterion_version_id
                      AND b.workspace_id=w.workspace_id
                    LEFT JOIN public.learning_entry_view e ON e.id=b.learning_entry_id AND e.workspace_id=b.workspace_id
                    WHERE w.workflow_version_id=v.id AND w.workspace_id=v.workspace_id
                      AND e.state IS DISTINCT FROM 'ARCHIVED')
                ORDER BY h.workflow_key
                """)
                .param("workspace", workspaceId)
                .query((row, _) -> {
                    var off = row.getObject("turned_off_at", OffsetDateTime.class);
                    return new WorkflowInUse(
                            workspaceId,
                            row.getString("workflow_key"),
                            row.getString("name"),
                            row.getLong("id"),
                            row.getString("item_kind"),
                            Set.of((String[]) row.getArray("events").getArray()),
                            Set.of((String[]) row.getArray("required").getArray()),
                            Set.of((String[]) row.getArray("relations").getArray()),
                            Arrays.stream((String[]) row.getArray("roles").getArray())
                                    .flatMap(role -> Stream.ofNullable(ROLES.get(role)))
                                    .collect(Collectors.toUnmodifiableSet()),
                            row.getBoolean("needs_model"),
                            off == null ? null : off.toInstant());
                })
                .list();
    }

    /** The name that each version has, also one that is no longer on. A version without a name has its key. */
    public Map<Long, String> names(long workspaceId, Collection<Long> versions) {
        if (versions.isEmpty()) return Map.of();
        owners.keepWorkspaceJob(workspaceId);
        return jdbc
                .sql("""
                SELECT id,coalesce(runtime_package->'graph'->>'name',workflow_key) AS name FROM workflow_version
                WHERE workspace_id=:workspace AND id IN (:versions)
                """)
                .param("workspace", workspaceId)
                .param("versions", versions)
                .query((row, _) -> Map.entry(row.getLong("id"), row.getString("name")))
                .stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** Which questions of one Workflow rest on the exact Learning version that a trial names. */
    public record Trial(long versionId, String key, boolean needsModel, Set<Long> questions) {}

    /** A plain trial needs one unambiguous active Workflow. A calibration or a recorded trial names its exact version. */
    public List<Trial> trials(long workspaceId, ItemKind kind, long practiceVersionId, @Nullable Long versionId) {
        owners.keepWorkspaceJob(workspaceId);
        return jdbc.sql("""
                SELECT v.id,v.workflow_key,jsonb_array_length(v.runtime_package->'roles')>0 AS needs_model,
                       array_agg(DISTINCT w.criterion_version_id) AS questions
                FROM workflow_version v
                JOIN reviews.workflow_version_criterion w ON w.workspace_id=v.workspace_id AND w.workflow_version_id=v.id
                JOIN reviews.criterion_basis b ON b.workspace_id=w.workspace_id AND b.criterion_version_id=w.criterion_version_id
                WHERE v.workspace_id=:workspaceId AND v.review_on->>'item'=:kind AND v.runtime_package IS NOT NULL
                  AND b.learning_entry_version_id=:practiceVersionId
                  AND (v.id=:versionId OR (cast(:versionId AS bigint) IS NULL AND EXISTS (
                      SELECT FROM workflow_head h WHERE h.workspace_id=v.workspace_id AND h.active_version_id=v.id)))
                GROUP BY v.id,v.workflow_key
                LIMIT 2
                """)
                .param("workspaceId", workspaceId)
                .param("kind", manifests.common(kind))
                .param("practiceVersionId", practiceVersionId)
                .param("versionId", versionId)
                .query((row, _) -> new Trial(
                        row.getLong("id"), row.getString("workflow_key"), row.getBoolean("needs_model"), Set.of((Long[])
                                row.getArray("questions").getArray())))
                .list();
    }

    public static @Nullable AboutRole itemRole(String role) {
        return ROLES.get(role);
    }
}
