package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.LearningSource;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.LearningEntryRepository;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.workflows.Criteria;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowVersionService;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Publishes the criteria of a Workflow version, and a Workflow in use, without the runtime that compiles its method. */
@TestComponent
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class PublishedCriteria {
    private final Criteria criteria;
    private final LearningEntryRepository entries;
    private final OwnerScope owners;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final WorkflowVersionService versions;
    private final LearningEntries published;

    /** The questions of the version, by their key. */
    public record Published(long version, Criteria.Questions questions) {
        public Criteria.Criterion criterion(String key) {
            return questions.all().stream()
                    .filter(one -> one.key().equals(key))
                    .findFirst()
                    .orElseThrow();
        }
    }

    /** A practice that the workspace uses, with its published version. */
    public record Practice(long id, String slug, long versionId) {}

    /** Publishes a practice whose words do not matter to the test. */
    @Transactional
    public Practice newPractice(long workspace, String key) {
        long id = practice(workspace, key, "Say what you mean.");
        return new Practice(
                id, key, published.withIds(workspace, List.of(id)).getFirst().versionId());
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

    /** The two foreign keys a stored assignment needs. */
    public record PracticePin(long id, long versionId) {}

    @Transactional
    public PracticePin pin(long workspace, String key) {
        var entry = practiceInUse(workspace, key);
        return new PracticePin(entry.id(), entry.versionId());
    }

    /** Reuses the published version when several reviews pin the same practice. */
    @Transactional
    public LearningEntries.Entry practiceInUse(long workspace, String key) {
        owners.ofWorkspaceJob(workspace);
        var current = published.withKeys(workspace, List.of(key));
        if (current.isEmpty()) {
            long id = practice(workspace, key, "Check the work.");
            return published.withIds(workspace, List.of(id)).getFirst();
        }
        var entry = current.getFirst();
        if (entry.type() != LearningType.PRACTICE) throw new IllegalArgumentException(key);
        return entry;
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
        return publish(workspace, workflow, number, file, null);
    }

    /** @param runtimePackage what the runtime compiled, or null for a version that nobody runs */
    @Transactional
    public Published publish(
            long workspace, String workflow, int number, String file, @Nullable String runtimePackage) {
        owners.ofWorkspaceJob(workspace);
        long version = jdbc.sql("""
                INSERT INTO workflow_version(workspace_id,workflow_key,version,digest,files,runtime_package,created_at)
                VALUES (:workspace,:workflow,:number,:digest,cast(:files AS jsonb),cast(:package AS jsonb),now())
                RETURNING id
                """)
                .param("package", runtimePackage)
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

    /**
     * How a Workflow in use starts, and what it needs. Its one question is about {@code role}, or about the work.
     *
     * @param item the type of work as the criteria name it, such as {@code pull_request}
     */
    @Builder
    public record InUse(
            String workflow,
            String item,
            List<String> events,
            List<String> required,
            List<String> relations,
            @Nullable String basis,
            @Nullable String role,
            boolean withoutModel) {
        public InUse {
            events = events == null ? List.of() : events;
            required = required == null ? List.of() : required;
            relations = relations == null ? List.of() : relations;
        }
    }

    /** Publishes the next version of a Workflow and turns it on, with a package that the runtime can open. */
    @Transactional
    public Published use(long workspace, InUse wanted) {
        owners.ofWorkspaceJob(workspace);
        int number = jdbc.sql("""
                SELECT coalesce(max(version),0)+1 FROM workflow_version
                WHERE workspace_id=:workspace AND workflow_key=:workflow
                """)
                .param("workspace", workspace)
                .param("workflow", wanted.workflow())
                .query(Integer.class)
                .single();
        var file = json.createObjectNode().put("name", wanted.workflow());
        var on = file.putObject("on").put("item", wanted.item());
        wanted.events().forEach(on.putArray("events")::add);
        var reads = file.putArray("reads");
        wanted.required()
                .forEach(type -> reads.addObject().put("partType", type).put("required", true));
        wanted.relations()
                .forEach(type -> reads.addObject().put("relation", type).put("required", false));
        var question = file.putArray("criteria")
                .addObject()
                .put("key", "clear")
                .put("question", "Is it clear?")
                .put("expectation", "It is clear.")
                .put("instructions", "Judge it.")
                .put("form", "RUBRIC");
        if (wanted.basis() != null) question.putArray("basis").addObject().put("practice", wanted.basis());
        if (wanted.role() != null)
            question.putObject("responsible").put("scope", "ITEM").put("role", wanted.role());
        var options = question.putArray("options");
        option(options.addObject(), "unclear", "NOT_MET");
        option(options.addObject(), "clear", "MET");
        var content = json.createObjectNode().put("source", "export default async () => undefined;\n");
        content.putObject("graph").put("name", wanted.workflow());
        var roles = content.putArray("roles");
        if (!wanted.withoutModel()) roles.addObject().put("name", "reader");
        content.putArray("dependencies");
        return publish(
                workspace, wanted.workflow(), number, json.writeValueAsString(file), json.writeValueAsString(content));
    }

    /**
     * Publishes these words of a practice that an admin wrote, and turns on the Workflow that checks work of this kind
     * against it. The Workflow has the key of the practice.
     *
     * @param item the type of work as the criteria name it, such as {@code pull_request}
     */
    @Transactional
    public long followPractice(long workspace, String key, String summary, String item) {
        long entry = practice(workspace, key, summary);
        var current = published.withIds(workspace, List.of(entry)).getFirst().versionId();
        var words = Objects.requireNonNull(
                published.versions(workspace, List.of(current)).get(current));
        long version = versions.saveForPractice(workspace, key, item, words).orElseThrow();
        jdbc.sql(
                        "UPDATE workflow_head SET active_version_id=:version WHERE workspace_id=:workspace AND workflow_key=:key")
                .param("version", version)
                .param("workspace", workspace)
                .param("key", key)
                .update();
        return version;
    }

    /** Leave the fixture version available for tests without turning it on for ordinary reviews. */
    @Transactional
    public void keepAsDraft(long workspace, String workflow) {
        owners.ofWorkspaceJob(workspace);
        jdbc.sql("""
                UPDATE workflow_head SET draft_version_id=active_version_id,active_version_id=NULL
                WHERE workspace_id=:workspace AND workflow_key=:workflow
                """).param("workspace", workspace).param("workflow", workflow).update();
    }

    /** An admin turns the Workflow off. It keeps its versions. */
    @Transactional
    public void turnOff(long workspace, String workflow) {
        owners.ofWorkspaceJob(workspace);
        jdbc.sql("""
                UPDATE workflow_head SET off_version_id=active_version_id,active_version_id=NULL,
                  turned_off_at=clock_timestamp()
                WHERE workspace_id=:workspace AND workflow_key=:workflow
                """).param("workspace", workspace).param("workflow", workflow).update();
    }

    /** An admin turns the Workflow on again. */
    @Transactional
    public void turnOn(long workspace, String workflow) {
        owners.ofWorkspaceJob(workspace);
        jdbc.sql("""
                UPDATE workflow_head SET active_version_id=off_version_id,off_version_id=NULL
                WHERE workspace_id=:workspace AND workflow_key=:workflow
                """).param("workspace", workspace).param("workflow", workflow).update();
    }

    private static void option(ObjectNode option, String key, String interpretation) {
        option.put("key", key)
                .put("label", key)
                .put("description", "It is " + key + ".")
                .put("example", "Rename it.")
                .put("interpretation", interpretation);
    }
}
