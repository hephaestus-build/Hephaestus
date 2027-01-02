package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.learning.LearningSource;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.LearningEntryRepository;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.learning.version.Criteria;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.List;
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
    private final LearningEntryRepository entries;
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

    /** Publishes these words of the practice, and adds it first if the workspace does not have it. */
    @Transactional
    public long practice(long workspace, String key, String summary) {
        return practice(workspace, key, "Clear words", summary);
    }

    /** Publishes this name and these words of the practice, and adds it first if the workspace does not have it. */
    @Transactional
    public long practice(long workspace, String key, String name, String summary) {
        return entry(workspace, key, LearningType.PRACTICE, name, summary);
    }

    @Transactional
    public long competency(long workspace, String key) {
        return entry(workspace, key, LearningType.COMPETENCY, "A skill", "What one can do.");
    }

    private long entry(long workspace, String key, LearningType type, String name, String summary) {
        owners.ofWorkspaceJob(workspace);
        long id = entries.find(workspace, key)
                .map(LearningEntryRepository.Entry::id)
                .orElseGet(() -> entries.add(workspace, key, type, null, null));
        entries.use(
                workspace,
                id,
                entries.addFromCatalog(
                        workspace,
                        id,
                        new LearningContentDTO(
                                name,
                                summary,
                                "Why.",
                                List.of(),
                                null,
                                null,
                                type == LearningType.PRACTICE ? LearningSource.PAGE : null,
                                null,
                                null)));
        return id;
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
                .param("files", json.writeValueAsString(Map.of("criteria.json", file)))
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
