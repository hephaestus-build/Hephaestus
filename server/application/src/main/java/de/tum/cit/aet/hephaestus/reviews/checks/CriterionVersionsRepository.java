package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.workflows.contract.AnswerForm;
import de.tum.cit.aet.hephaestus.reviews.workflows.contract.CriterionVersions;
import de.tum.cit.aet.hephaestus.reviews.workflows.contract.CriterionVersions.Option;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class CriterionVersionsRepository implements CriterionVersions {
    private static final String READ = """
        SELECT v.id,v.criterion_id,k.workflow_key,w.key,v.number,v.question,v.expectation,v.applies_when,k.subject_type,
            k.requirement_type,k.answer_form,k.unit,
            (SELECT coalesce(jsonb_agg(jsonb_build_object('key',o.key,'label',o.label,'description',o.description,
                'interpretation',o.interpretation) ORDER BY o.position),'[]')
              FROM reviews.answer_option o WHERE o.criterion_version_id=v.id AND o.workspace_id=v.workspace_id) AS options,
            ARRAY(SELECT b.learning_entry_version_id FROM reviews.criterion_basis b WHERE b.criterion_version_id=v.id
              AND b.workspace_id=v.workspace_id AND b.learning_entry_version_id IS NOT NULL ORDER BY b.ordinal) AS basis,
            EXISTS (SELECT FROM reviews.workflow_version_criterion l JOIN public.workflow_head h
              ON h.active_version_id=l.workflow_version_id AND h.workspace_id=l.workspace_id
              WHERE l.criterion_version_id=v.id AND l.workspace_id=v.workspace_id) AS current
        FROM reviews.criterion_version v
        JOIN reviews.criterion k ON k.id=v.criterion_id AND k.workspace_id=v.workspace_id
        JOIN LATERAL (SELECT l.key,l.position FROM reviews.workflow_version_criterion l
            WHERE l.criterion_version_id=v.id AND l.workspace_id=v.workspace_id %s
            ORDER BY l.workflow_version_id DESC LIMIT 1) w ON true
        WHERE v.workspace_id=:workspace %s ORDER BY w.position,v.id
        """;
    private static final TypeReference<List<Option>> OPTIONS = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final JsonMapper json;

    @Override
    public Map<Long, CriterionVersion> byId(long workspaceId, Set<Long> versionIds) {
        return jdbc
                .sql(READ.formatted("", "AND v.id=ANY(:ids)"))
                .param("workspace", workspaceId)
                .param("ids", versionIds.toArray(Long[]::new))
                .query((row, _) -> version(row))
                .list()
                .stream()
                .collect(Collectors.toUnmodifiableMap(CriterionVersion::id, Function.identity()));
    }

    @Override
    public List<CriterionVersion> ofWorkflow(long workspaceId, long workflowVersionId) {
        return jdbc.sql(READ.formatted("AND l.workflow_version_id=:workflow", ""))
                .param("workspace", workspaceId)
                .param("workflow", workflowVersionId)
                .query((row, _) -> version(row))
                .list();
    }

    private CriterionVersion version(ResultSet row) throws SQLException {
        return new CriterionVersion(
                row.getLong("id"),
                row.getLong("criterion_id"),
                row.getString("workflow_key"),
                row.getString("key"),
                row.getInt("number"),
                row.getString("question"),
                row.getString("expectation"),
                row.getString("applies_when"),
                row.getString("subject_type"),
                row.getString("requirement_type"),
                AnswerForm.valueOf(row.getString("answer_form")),
                row.getString("unit"),
                json.readValue(row.getString("options"), OPTIONS),
                List.of((Long[]) row.getArray("basis").getArray()),
                row.getBoolean("current"));
    }
}
