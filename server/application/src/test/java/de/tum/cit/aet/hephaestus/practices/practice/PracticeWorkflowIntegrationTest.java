package de.tum.cit.aet.hephaestus.practices.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.practices.catalog.BundledPracticeCatalog;
import de.tum.cit.aet.hephaestus.practices.catalog.BundledPracticeCatalogLoader;
import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeMeanings;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewDigests;
import de.tum.cit.aet.hephaestus.practices.version.AppliesWhen;
import de.tum.cit.aet.hephaestus.practices.version.AppliesWhenClause;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.FolderWorkflow;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeIdentities;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReviewDigest;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.SourceContractPins;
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
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class PracticeWorkflowIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final PracticeDefinition DEFINITION = DefinitionTestFixtures.definition();
    private static final ItemKind KIND = new ItemKind("scm.pull_request");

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
    BundledPracticeCatalogLoader bundled;

    @Autowired
    PracticeMeanings meanings;

    @Autowired
    ReviewDigests reviewDigests;

    @Autowired
    PracticeReviewDigest digests;

    @Autowired
    SourceContractPins pins;

    @Autowired
    PracticeIdentities identities;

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
                .containsExactly(new PinnedWorkflow.Step("read-linked-issue", "Reading the linked issue", "READ"));
        assertThat(shared.modelPurposes()).isEqualTo(Map.of("names-issue", List.of("check"), "verify", List.of()));
        assertThat(workflows.files(workspace, workflow)).isEqualTo(files("Read both."));

        var edited = versions.append(first, DefinitionTestFixtures.withCriteria(DEFINITION, "Name the issue."), null);
        assertThat(edited.getWorkflow()).isEqualTo(new WorkflowPin(workflow, "names-issue"));
        assertThat(versions.prepareCatalog(first, DEFINITION, null, true, null).getWorkflow())
                .isNull();
    }

    @Test
    void shouldGiveAnotherPackageItsOwnMeaningAndItsOwnAnswer() {
        long workspace = workspace("reuse");
        var practice = practice(workspace, "names-issue");
        long none = id(practice.getCurrentVersion());
        long old = id(named(practice, packages.save(workspace, "hand-off", files("Read once."), null), "names-issue"));
        long corrected = packages.save(workspace, "hand-off", files("Read twice."), null);
        long now = id(named(practice, corrected, "names-issue"));
        long same = id(named(practice, corrected, "names-issue"));
        long otherKey = id(named(practice, corrected, "verify"));

        var all = Set.of(none, old, now, same, otherKey);
        assertThat(meanings.withCurrentMeaning(workspace, all)).containsExactly(otherKey);
        long again = id(named(practice, corrected, "names-issue"));
        assertThat(meanings.withCurrentMeaning(workspace, Set.of(none, old, now, same, otherKey, again)))
                .as("the package that was in use last with this check")
                .containsExactlyInAnyOrder(now, same, again);
        assertThat(reviewDigests.withSameDigest(workspace, now)).containsExactlyInAnyOrder(now, same, again);
        assertThat(reviewDigests.withSameDigest(workspace, none)).containsExactly(none);
        assertThat(contract.sameQuestion(workspace, all))
                .isEqualTo(Map.of(
                        none, Set.of(none),
                        old, Set.of(old),
                        now, Set.of(now, same, again),
                        same, Set.of(now, same, again),
                        otherKey, Set.of(otherKey)));
    }

    @Test
    void shouldStartANewClassForAnotherPackageAndKeepTodaysClassWithoutOne() {
        long workspace = workspace("class");
        var practice = practice(workspace, "names-issue");
        var none = practice.getCurrentVersion();
        long once = packages.save(workspace, "hand-off", files("Read once."), null);
        long twice = packages.save(workspace, "hand-off", files("Read twice."), null);
        var old = named(practice, once, "names-issue");
        var now = named(practice, twice, "names-issue");
        var otherKey = named(practice, twice, "verify");
        var proposed = versions.proposeWithWorkflow(practice, DEFINITION, new WorkflowPin(once, "verify"), null);

        assertThat(List.of(none, old, now, otherKey, proposed))
                .as("one definition, so the digest does not tell them apart")
                .extracting(PracticeVersion::getReviewDigest)
                .containsOnly(none.getReviewDigest());
        assertThat(List.of(none, old, now, otherKey, proposed))
                .extracting(PracticeVersion::getComparabilityClass)
                .doesNotHaveDuplicates();
        assertThat(none.getComparabilityClass()).isEqualTo(none.getReviewDigest());
        assertThat(versions.appendWithWorkflow(practice, DEFINITION, null, null).getComparabilityClass())
                .isEqualTo(none.getComparabilityClass());
    }

    @Test
    void shouldKeepTheStoredClassOfACheckOnAnEditBesideItAndOnAReturnToIt() {
        long workspace = workspace("class-edit");
        var practice = practice(workspace, "names-issue");
        long once = packages.save(workspace, "hand-off", files("Read once."), null);
        long twice = packages.save(workspace, "hand-off", files("Read twice."), null);
        var converted = named(practice, once, "names-issue");
        // An earlier release or a conversion can store a class that this release would not give.
        var stored = "v7:" + "a".repeat(64);
        long earlier =
                Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO practice_version(workspace_id, practice_id, number, definition, identity_key,
                    comparability_class, workflow_version_id, workflow_practice_key)
                SELECT workspace_id, practice_id, number + 1, definition, identity_key, ?, workflow_version_id,
                    workflow_practice_key
                FROM practice_version WHERE id = ? AND workspace_id = ? RETURNING id
                """, Long.class, stored, converted.getId(), workspace));
        jdbc.update(
                "UPDATE practice SET current_version_id = ? WHERE id = ? AND workspace_id = ?",
                earlier,
                practice.getId(),
                workspace);

        var edited = versions.append(
                practice, DefinitionTestFixtures.withLineNotes(DEFINITION, !DEFINITION.lineNotes()), null);
        assertThat(edited.getComparabilityClass()).as("only line notes changed").isEqualTo(stored);
        assertThat(named(practice, twice, "names-issue").getComparabilityClass())
                .as("another package")
                .isNotEqualTo(stored);
        assertThat(named(practice, once, "names-issue").getComparabilityClass())
                .as("the check that was in use last with this class")
                .isEqualTo(stored);
    }

    /** A shipped check is in a class of the catalog, so its results stay comparable with those of the old script. */
    @Test
    void shouldGiveEachShippedPackageADeclaredClass() {
        var declared = bundled.index().findValues("classes").stream()
                .flatMap(classes -> classes.valueStream())
                .map(group -> group.path(0).asString())
                .collect(Collectors.toSet());
        var shipped = bundled.catalog().practices().stream()
                .filter(entry -> entry.definition().workflow() != null)
                .map(this::shippedClass)
                .toList();
        assertThat(shipped).hasSize(34).doesNotHaveDuplicates().isSubsetOf(declared);
    }

    private String shippedClass(BundledPracticeCatalog.BundledEntry<CatalogPracticeDocument> entry) {
        var document = entry.definition();
        var workflow = Objects.requireNonNull(document.workflow());
        return identities.comparabilityClass(
                identities.keyOf(entry.slug(), document.kind().value()).orElseThrow(),
                digests.of(pins.comparable(document.definition())),
                workflow.practice(),
                workflow.digest());
    }

    @Test
    void shouldKeepTheClassOfAShippedPackageUntilTheWorkspaceChangesIt() {
        long workspace = workspace("class-shipped");
        var offer = bundled.catalog().practices().stream()
                .filter(entry -> entry.definition().workflow() != null
                        && entry.definition().definition().scan() == null)
                .findFirst()
                .orElseThrow();
        var folder = Objects.requireNonNull(offer.definition().workflow());
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace,
                offer.slug(),
                offer.definition().kind(),
                offer.definition().definition(),
                null,
                0,
                null,
                PracticeState.ACTIVE,
                offer.slug()));
        String shippedClass = shippedClass(offer);
        long shipped = packages.save(workspace, folder.key(), folder.files(), null);
        var changed = new HashMap<>(folder.files());
        changed.merge("workflow.ts", "\n// Changed here.\n", String::concat);
        long local = packages.save(workspace, folder.key(), changed, null);
        var definition = offer.definition().definition();

        var converted =
                versions.appendWithWorkflow(practice, definition, new WorkflowPin(shipped, folder.practice()), null);
        assertThat(converted.getComparabilityClass()).isEqualTo(shippedClass);
        assertThat(versions.appendWithWorkflow(practice, definition, new WorkflowPin(local, folder.practice()), null)
                        .getComparabilityClass())
                .as("the package was changed in the workspace")
                .isNotEqualTo(shippedClass);

        long pinned = workspace("class-pin");
        var otherPin = DefinitionTestFixtures.onCurrentContract(definition);
        assertThat(otherPin.reads().contract()).isNotEqualTo(definition.reads().contract());
        var kept = versions.create(new PracticeVersionService.NewPractice(
                pinned,
                offer.slug(),
                offer.definition().kind(),
                otherPin,
                null,
                0,
                null,
                PracticeState.ACTIVE,
                offer.slug(),
                new WorkflowPin(packages.save(pinned, folder.key(), folder.files(), null), folder.practice())));
        assertThat(kept.getCurrentVersion().getReviewDigest()).isNotEqualTo(converted.getReviewDigest());
        assertThat(kept.getCurrentVersion().getComparabilityClass())
                .as("the shipped package, with another accepted pin in the definition")
                .isEqualTo(shippedClass);

        var adopted = versions.create(new PracticeVersionService.NewPractice(
                workspace("class-adopted"),
                offer.slug(),
                offer.definition().kind(),
                definition,
                null,
                0,
                null,
                PracticeState.ACTIVE,
                offer.slug(),
                null));
        assertThat(adopted.getCurrentVersion().getComparabilityClass())
                .as("the definition without its package is another check")
                .isNotEqualTo(shippedClass);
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
        assertThat(versions.prepareCatalog(
                                adopted,
                                DefinitionTestFixtures.withLineNotes(large, !large.lineNotes()),
                                null,
                                true,
                                null)
                        .getNumber())
                .isEqualTo(2);

        // A proposal from before the limit can be proposed again and put in use.
        long proposal = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO practice_version(workspace_id, practice_id, number, definition, tried, identity_key,
                    comparability_class)
                SELECT workspace_id, practice_id, 3, jsonb_set(definition, '{criteria}', '"Name the issue."'), true,
                    identity_key, comparability_class
                FROM practice_version WHERE practice_id = ? AND number = 1 RETURNING id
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
                                DefinitionTestFixtures.workflowFiles("Read once.", "scm.issue"),
                                null),
                        "names-issue"))
                .hasMessageContaining("another item kind");
        assertThatThrownBy(() -> versions.appendWithWorkflow(
                        practice,
                        DefinitionTestFixtures.withScript(DEFINITION, "export default () => null;"),
                        new WorkflowPin(workflow, "names-issue"),
                        null))
                .hasMessageStartingWith("Practice scripts are now workflows.");
        assertThat(workflows.pinned(workspace, Set.of(id(practice.getCurrentVersion()))))
                .isEmpty();

        named(practice, workflow, "names-issue");
        assertThatThrownBy(() -> versions.propose(
                        practice, DefinitionTestFixtures.withScript(DEFINITION, "export default () => null;"), null))
                .hasMessageStartingWith("Practice scripts are now workflows.");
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
        return DefinitionTestFixtures.workflowFiles(prompt, "scm.pull_request");
    }
}
