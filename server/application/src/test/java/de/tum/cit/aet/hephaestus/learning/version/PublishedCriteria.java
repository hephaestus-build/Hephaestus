package de.tum.cit.aet.hephaestus.learning.version;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Publishes the criteria of a Workflow version without the runtime that compiles its method. */
@TestComponent
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class PublishedCriteria {
    private final Criteria criteria;
    private final OwnerScope owners;
    private final JdbcClient jdbc;
    private final JsonMapper json;

    /** The questions of the version, by their key. */
    public record Published(long version, Criteria.Questions questions) {
        public Criteria.Criterion criterion(String key) {
            return questions.all().stream()
                    .filter(one -> one.key().equals(key))
                    .findFirst()
                    .orElseThrow();
        }
    }

    @Transactional
    public Published publish(long workspace, String workflow, int number, String file) {
        owners.ofWorkspaceJob(workspace);
        long version = jdbc.sql("""
                INSERT INTO workflow_version(workspace_id,workflow_key,version,digest,files,created_at)
                VALUES (:workspace,:workflow,:number,:digest,cast(:files AS jsonb),now()) RETURNING id
                """)
                .param("workspace", workspace)
                .param("workflow", workflow)
                .param("number", number)
                .param("digest", CanonicalDigest.sha256Hex(file + number))
                .param("files", json.writeValueAsString(Map.of(WorkflowFiles.CRITERIA, file)))
                .query(Long.class)
                .single();
        criteria.publish(workspace, workflow, version);
        jdbc.sql("""
                INSERT INTO workflow_head(workspace_id,workflow_key,setting_revision,active_version_id)
                VALUES (:workspace,:workflow,0,:version)
                ON CONFLICT (workspace_id,workflow_key) DO UPDATE SET active_version_id=excluded.active_version_id
                """)
                .param("workspace", workspace)
                .param("workflow", workflow)
                .param("version", version)
                .update();
        return new Published(version, criteria.of(workspace, version).orElseThrow());
    }
}
