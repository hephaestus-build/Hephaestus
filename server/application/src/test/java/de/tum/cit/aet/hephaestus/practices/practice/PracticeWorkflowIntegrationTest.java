package de.tum.cit.aet.hephaestus.practices.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeMeanings;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewDigests;
import de.tum.cit.aet.hephaestus.practices.version.AppliesWhen;
import de.tum.cit.aet.hephaestus.practices.version.AppliesWhenClause;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.FolderWorkflow;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.StoredWorkflows;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowPin;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowVersionService;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class PracticeWorkflowIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final PracticeDefinition DEFINITION = DefinitionTestFixtures.definition();
    private static final ItemKind KIND = new ItemKind("scm.pull_request");
    private static final String READS = DefinitionTestFixtures.WORKFLOW_READS;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    WorkflowVersionService packages;

    @Autowired
    PracticeVersions contract;

    @Autowired
    PracticeWorkflows workflows;

    @Autowired
    StoredWorkflows stored;

    @Autowired
    PracticeMeanings meanings;

    @Autowired
    ReviewDigests reviewDigests;

    @Autowired
    PracticeWorkspacePurgeContributor purge;

    @Autowired
    OwnerScope owners;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    @Test
    void shouldGiveReviewsOnePackageForTwoPracticesAndKeepItOnAnEdit() {
        long workspace = workspace("package");
        var first = practice(workspace, "names-issue");
        var second = practice(workspace, "says-how-to-verify");
        long untouched = id(first.getCurrentVersion());
        long workflow = packages.save(workspace, "hand-off", files("Read both."), "4f2a9c1e");
        long one = id(versions.appendWithWorkflow(first, DEFINITION, new WorkflowPin(workflow, "names-issue"), null));
        long two = id(versions.appendWithWorkflow(second, DEFINITION, new WorkflowPin(workflow, "verify"), null));

        var pinned = workflows.pinned(workspace, Set.of(untouched, one, two));
        assertThat(pinned).containsOnlyKeys(one, two);
        assertThat(Objects.requireNonNull(pinned.get(one)).practiceKey()).isEqualTo("names-issue");
        assertThat(Objects.requireNonNull(pinned.get(two)).practiceKey()).isEqualTo("verify");
        var shared = Objects.requireNonNull(pinned.get(one)).workflow();
        assertThat(Objects.requireNonNull(pinned.get(two)).workflow()).isEqualTo(shared);
        assertThat(shared.id()).isEqualTo(workflow);
        assertThat(shared.key()).isEqualTo("hand-off");
        assertThat(shared.version()).isEqualTo(1);
        assertThat(shared.name()).isEqualTo("Hand-off");
        assertThat(shared.digest()).hasSize(64);
        assertThat(shared.runsTogether()).isTrue();
        assertThat(shared.steps())
                .containsExactly(new PinnedWorkflow.Step("read-linked-issue", "Reading the linked issue"));
        assertThat(shared.modelPurposes()).isEqualTo(Map.of("names-issue", List.of("check"), "verify", List.of()));
        assertThat(workflows.files(workspace, workflow)).isEqualTo(files("Read both."));

        var edited = versions.append(first, DefinitionTestFixtures.withCriteria(DEFINITION, "Name the issue."), null);
        assertThat(edited.getWorkflow()).isEqualTo(new WorkflowPin(workflow, "names-issue"));
        assertThat(versions.appendFromCatalog(first, DEFINITION, null).getWorkflow())
                .isNull();
    }

    @Test
    void shouldKeepTheMeaningButNotTheAnswerWhenOnlyThePackageChanges() {
        long workspace = workspace("reuse");
        var practice = practice(workspace, "names-issue");
        long none = id(practice.getCurrentVersion());
        long old = id(named(practice, packages.save(workspace, "hand-off", files("Read once."), null), "names-issue"));
        long corrected = packages.save(workspace, "hand-off", files("Read twice."), null);
        long now = id(named(practice, corrected, "names-issue"));
        long same = id(named(practice, corrected, "names-issue"));
        long otherKey = id(named(practice, corrected, "verify"));

        var all = Set.of(none, old, now, same, otherKey);
        assertThat(meanings.withCurrentMeaning(workspace, all)).isEqualTo(all);
        assertThat(reviewDigests.withSameDigest(workspace, now)).containsExactlyInAnyOrder(now, same);
        assertThat(reviewDigests.withSameDigest(workspace, none)).containsExactly(none);
        assertThat(contract.sameQuestion(workspace, all))
                .isEqualTo(Map.of(
                        none, Set.of(none),
                        old, Set.of(old),
                        now, Set.of(now, same),
                        same, Set.of(now, same),
                        otherKey, Set.of(otherKey)));
    }

    @Test
    void shouldProposeAgainWhenThePackageOfThePracticeChanged() {
        long workspace = workspace("propose");
        var practice = practice(workspace, "names-issue");
        var edit = DefinitionTestFixtures.withCriteria(DEFINITION, "Name the issue.");
        named(practice, packages.save(workspace, "hand-off", files("Read once."), null), "names-issue");
        long first = id(versions.propose(practice, edit, null));
        assertThat(id(versions.propose(practice, edit, null))).isEqualTo(first);
        long corrected = packages.save(workspace, "hand-off", files("Read twice."), null);
        named(practice, corrected, "names-issue");

        var second = versions.propose(practice, edit, null);
        assertThat(id(second)).isNotEqualTo(first);
        assertThat(second.getWorkflow()).isEqualTo(new WorkflowPin(corrected, "names-issue"));
    }

    /** The check of the table counts the escaped text, which is twice as long for quotes. */
    @Test
    void shouldStoreTheLargestPackageAndExportItWithItsPractice() {
        long workspace = workspace("largest");
        var practice = practice(workspace, "names-issue");
        var files = new HashMap<>(files("Read once."));
        files.put("workflow.ts", "\"".repeat(760 * 1024));
        long workflow = packages.save(workspace, "hand-off", files, null);
        long version = id(named(practice, workflow, "names-issue"));

        assertThat(stored.folder(workspace, version)).isEqualTo(new FolderWorkflow("hand-off", "names-issue", files));
        assertThat(stored.folder(workspace("largest-other"), version)).isNull();
    }

    /** The same text is refused as a save, and taken from the catalog, so that a large entry stops no workspace. */
    @Test
    void shouldLimitASaveButNotWhatTheCatalogGives() {
        long workspace = workspace("limit");
        var paths =
                IntStream.range(0, 100).mapToObj(i -> i + "/" + "p".repeat(190)).toList();
        var clause = new AppliesWhenClause(paths, null, null, null);
        var large = new PracticeDefinition(
                DEFINITION.name(),
                DEFINITION.reviewOn(),
                new AppliesWhen(Collections.nCopies(60, clause), "Not for this work."),
                DEFINITION.about(),
                DEFINITION.reads(),
                DEFINITION.reviewedBy(),
                DEFINITION.criteria(),
                DEFINITION.script(),
                DEFINITION.scan(),
                DEFINITION.lineNotes(),
                DEFINITION.guidance(),
                DEFINITION.questions());
        assertThatThrownBy(() -> versions.create(
                        new PracticeVersionService.NewPractice(workspace, "too-large", KIND, large, null, 0, null)))
                .hasMessageContaining("within 768 KiB");

        var adopted = versions.create(new PracticeVersionService.NewPractice(
                workspace, "adopted", KIND, large, null, 0, null, PracticeState.ACTIVE, "adopted"));
        assertThatThrownBy(() ->
                        versions.append(adopted, DefinitionTestFixtures.withCriteria(large, "Name the issue."), null))
                .hasMessageContaining("within 768 KiB");
        assertThatThrownBy(() ->
                        versions.propose(adopted, DefinitionTestFixtures.withCriteria(large, "Name the issue."), null))
                .hasMessageContaining("within 768 KiB");
        assertThat(versions.appendFromCatalog(adopted, large, null).getNumber()).isEqualTo(2);

        // A proposal from before the limit can be proposed again and put in use.
        long proposal = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO practice_version(workspace_id, practice_id, number, definition, tried, identity_key,
                    comparability_class)
                SELECT workspace_id, practice_id, 3, jsonb_set(definition, '{criteria}', '"Name the issue."'), true,
                    identity_key, comparability_class
                FROM practice_version WHERE practice_id = ? AND number = 2 RETURNING id
                """, Long.class, adopted.getId()));
        var before = DefinitionTestFixtures.withCriteria(large, "Name the issue.");
        assertThat(id(versions.propose(adopted, before, null))).isEqualTo(proposal);
        assertThat(versions.append(adopted, before, null).getNumber()).isEqualTo(4);
        // This release cannot read an earlier version. The refusal still names the size.
        jdbc.update("""
                INSERT INTO practice_version(workspace_id, practice_id, number, definition, identity_key,
                    comparability_class)
                SELECT workspace_id, practice_id, 5, jsonb_set(definition, '{reviewOn}', '"gone"'), identity_key,
                    comparability_class
                FROM practice_version WHERE practice_id = ? AND number = 2
                """, adopted.getId());
        assertThatThrownBy(() -> versions.append(
                        adopted, DefinitionTestFixtures.withCriteria(large, "Name the linked issue."), null))
                .hasMessageContaining("within 768 KiB");
    }

    @Test
    void shouldRefuseAPackageOfAWorkspaceThatIsNotActive() {
        long workspace = workspace("inactive");
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace);
        assertThatThrownBy(() -> packages.save(workspace, "hand-off", files("Read once."), null))
                .hasMessageContaining("not active");
        assertThat(versionsOf(workspace)).isEmpty();
    }

    @Test
    void shouldNeverGiveThePackageOfAnotherWorkspace() {
        long own = workspace("own");
        long other = workspace("other");
        long foreign = packages.save(other, "hand-off", files("Read once."), null);
        assertThat(packages.save(own, "hand-off", files("Read once."), null)).isNotEqualTo(foreign);
        var practice = practice(own, "names-issue");

        assertThat(workflows.files(other, foreign)).isNotEmpty();
        assertThat(workflows.files(own, foreign)).isEmpty();
        assertThatThrownBy(() -> named(practice, foreign, "names-issue"))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageContaining("of this workspace");
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO practice_version(workspace_id, practice_id, number, definition,"
                                + " workflow_version_id, workflow_practice_key)"
                                + " SELECT workspace_id, practice_id, 9, definition, ?, 'names-issue'"
                                + " FROM practice_version WHERE id = ? AND workspace_id = ?",
                        foreign,
                        id(practice.getCurrentVersion()),
                        own))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("sfk_practice_version_workflow");
        assertThatThrownBy(() -> transactions.executeWithoutResult(ignored -> {
                    owners.ofWorkspaceJob(own);
                    workflows.files(other, foreign);
                }))
                .hasStackTraceContaining("another workspace is bound");
        assertThatThrownBy(() -> transactions.executeWithoutResult(ignored -> {
                    owners.ofWorkspaceJob(own);
                    purge.deleteWorkspaceData(other);
                }))
                .hasStackTraceContaining("another workspace is bound");
        assertThat(workflows.files(other, foreign)).isNotEmpty();
    }

    @Test
    void shouldRefuseADefinitionThatThePackageCannotCheck() {
        long workspace = workspace("fit");
        var practice = practice(workspace, "names-issue");
        long workflow = packages.save(workspace, "hand-off", files("Read once."), null);
        assertThatThrownBy(() -> named(practice, workflow, "missing")).hasMessageContaining("package names");
        assertThatThrownBy(() -> named(
                        practice,
                        packages.save(
                                workspace,
                                "issues",
                                DefinitionTestFixtures.workflowFiles("Read once.", "scm.issue", READS),
                                null),
                        "names-issue"))
                .hasMessageContaining("another item kind");
        assertThatThrownBy(() -> named(
                        practice,
                        packages.save(
                                workspace,
                                "optional",
                                DefinitionTestFixtures.workflowFiles(
                                        "Read once.", "scm.pull_request", READS.replace("REQUIRED", "OPTIONAL")),
                                null),
                        "names-issue"))
                .hasMessageContaining("same read sources");
        assertThatThrownBy(() -> versions.appendWithWorkflow(
                        practice,
                        DefinitionTestFixtures.withScript(DEFINITION, "export default () => null;"),
                        new WorkflowPin(workflow, "names-issue"),
                        null))
                .hasMessageContaining("Remove the script");
        assertThat(workflows.pinned(workspace, Set.of(id(practice.getCurrentVersion()))))
                .isEmpty();

        named(practice, workflow, "names-issue");
        assertThatThrownBy(() -> versions.propose(
                        practice, DefinitionTestFixtures.withScript(DEFINITION, "export default () => null;"), null))
                .hasMessageContaining("Remove the script");
    }

    @Test
    void shouldGiveTheSameFilesOneVersionAlsoWhenTwoSaveAtOnce() throws Exception {
        long workspace = workspace("versions");
        long first = packages.save(workspace, "hand-off", files("Read once."), null);
        var start = new CountDownLatch(1);
        try (var threads = Executors.newFixedThreadPool(3)) {
            var saves = List.of("Read twice.", "Read twice.", "Read again.").stream()
                    .map(prompt -> threads.submit(() -> {
                        start.await();
                        return packages.save(workspace, "hand-off", files(prompt), null);
                    }))
                    .toList();
            start.countDown();
            assertThat(saves.get(0).get())
                    .isEqualTo(saves.get(1).get())
                    .isNotEqualTo(saves.get(2).get());
        }
        assertThat(packages.save(workspace, "hand-off", files("Read once."), null))
                .isEqualTo(first);
        assertThat(versionsOf(workspace)).containsExactly(1, 2, 3);
        assertThatThrownBy(() -> bound(
                        workspace,
                        () -> jdbc.update(
                                "UPDATE workflow_version SET source_commit = 'a' WHERE workspace_id = ?", workspace)))
                .hasStackTraceContaining("workflow versions are immutable");
    }

    @Test
    void shouldRefuseInTheDatabaseToDeleteAPackageThatAPracticeVersionNames() {
        long workspace = workspace("delete");
        long used = packages.save(workspace, "hand-off", files("Read once."), null);
        long unused = packages.save(workspace, "hand-off", files("Read twice."), null);
        named(practice(workspace, "names-issue"), used, "names-issue");

        assertThatThrownBy(() -> delete(workspace, used)).hasStackTraceContaining("sfk_practice_version_workflow");
        assertThat(delete(workspace, unused)).isOne();
        assertThat(versionsOf(workspace)).containsExactly(1);
    }

    private int delete(long workspace, long workflow) {
        return bound(
                workspace,
                () -> jdbc.update(
                        "DELETE FROM workflow_version WHERE id = ? AND workspace_id = ?", workflow, workspace));
    }

    @Test
    void shouldPurgeThePackagesOfOneWorkspaceUnderTheBindingOfAPerson() {
        long gone = workspace("gone");
        long kept = workspace("kept");
        named(practice(gone, "names-issue"), packages.save(gone, "hand-off", files("Read once."), null), "names-issue");
        packages.save(kept, "hand-off", files("Read once."), null);
        transactions.executeWithoutResult(ignored -> {
            owners.ofJob(987_654L);
            purge.deleteWorkspaceData(gone);
        });
        assertThat(versionsOf(gone)).isEmpty();
        assertThat(versionsOf(kept)).containsExactly(1);
    }

    private List<Integer> versionsOf(long workspace) {
        return bound(
                workspace,
                () -> jdbc.queryForList(
                        "SELECT version FROM workflow_version WHERE workspace_id = ? ORDER BY version",
                        Integer.class,
                        workspace));
    }

    /** Row security shows the table only to a transaction that is bound to the workspace. */
    private <T> T bound(long workspace, Supplier<T> read) {
        return Objects.requireNonNull(transactions.execute(ignored -> {
            owners.ofWorkspaceJob(workspace);
            return read.get();
        }));
    }

    private PracticeVersion named(Practice practice, long workflow, String key) {
        return versions.appendWithWorkflow(practice, DEFINITION, new WorkflowPin(workflow, key), null);
    }

    private long workspace(String suffix) {
        var owner = persistUser("workflow-owner-" + suffix);
        return Objects.requireNonNull(
                createWorkspace("workflow-" + suffix, "Workflows", "workflow-org", AccountType.ORG, owner)
                        .getId());
    }

    private Practice practice(long workspace, String slug) {
        return versions.create(
                new PracticeVersionService.NewPractice(workspace, slug, KIND, DEFINITION, null, 0, null));
    }

    private static long id(PracticeVersion version) {
        return Objects.requireNonNull(version.getId());
    }

    private static Map<String, String> files(String prompt) {
        return DefinitionTestFixtures.workflowFiles(prompt, "scm.pull_request", READS);
    }
}
