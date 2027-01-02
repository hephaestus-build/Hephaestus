package de.tum.cit.aet.hephaestus.reviews.workflows;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.WorkspacePurgeAdmission;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class WorkflowStoreIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String ASKS = """
        {"name":"Comments","reads":[],"criteria":[
          {"key":"clarity","question":"Is it clear?","expectation":"It is clear.","instructions":"Judge it.",
           "basis":[{"kind":"PRACTICE","practice":"clear-words"}],"learning":["kind-words"],"form":"RUBRIC","options":[
             {"key":"unclear","label":"Unclear","description":"It is not.","example":"Fix it.","interpretation":"NOT_MET"},
             {"key":"clear","label":"Clear","description":"It is.","interpretation":"MET"}]}]}
        """;
    private static final String PACKAGE = """
        {"source":"export default 1;","dependencies":[]}
        """;

    @Autowired
    WorkflowVersionRepository versions;

    @Autowired
    RuntimePackages packages;

    @Autowired
    WorkflowWorkspacePurgeContributor purge;

    @Autowired
    PublishedCriteria published;

    @Autowired
    WorkspacePurgeAdmission admission;

    @Autowired
    OwnerScope owners;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    @Test
    void shouldFindTheWorkflowThatAsksAboutAPracticeInAnyOfItsVersions() {
        long workspace = workspace("asks");
        long before = versionOf(workspace, published.practice(workspace, "clear-words", "As it was."));
        long helped = versionOf(workspace, published.practice(workspace, "kind-words", "Be kind."));
        long unasked = versionOf(workspace, published.practice(workspace, "short-words", "Be short."));
        long workflow =
                published.publish(workspace, "comments", 1, ASKS, PACKAGE).version();
        long now = versionOf(workspace, published.practice(workspace, "clear-words", "As it is now."));

        bound(workspace, () -> {
            var active = packages.active(workspace, Set.of(before, now, helped, unasked));
            for (long asked : List.of(before, now, helped))
                assertThat(Objects.requireNonNull(active.get(asked)).version())
                        .map(RuntimePackages.Published::id)
                        .contains(workflow);
            assertThat(Objects.requireNonNull(active.get(unasked)).version()).isEmpty();
            assertThat(packages.trial(workspace, before, "comments", workflow)).isPresent();
            assertThat(packages.trial(workspace, unasked, "comments", workflow)).isEmpty();
            assertThat(versions.practiceBasis(workspace, "comments", workflow))
                    .extracting(WorkflowVersionRepository.PracticeBasis::getVersionId)
                    .containsExactly(before);
            assertThat(versions.practiceBasis(workspace, "another", workflow)).isEmpty();
            assertThat(versions.practicesOf(workspace, "comments"))
                    .extracting(WorkflowVersionRepository.PracticeLink::getVersionId)
                    .containsExactlyInAnyOrder(now, helped);
            return true;
        });
        published.turnOff(workspace, "comments");
        bound(workspace, () -> {
            assertThat(Objects.requireNonNull(
                                    packages.active(workspace, Set.of(now)).get(now))
                            .version())
                    .isEmpty();
            assertThat(packages.trial(workspace, now, "comments", workflow)).isPresent();
            return true;
        });
    }

    @Test
    void shouldNeverGiveTheWorkflowOfAnotherWorkspaceNorChangeAVersion() {
        long own = workspace("own");
        long other = workspace("other");
        long foreign = workflow(other);
        long practice = versionOf(own, published.practice(own, "clear-words", "Ours."));

        bound(own, () -> {
            assertThat(versions.practiceBasis(own, "comments", foreign)).isEmpty();
            assertThat(versions.practiceBasis(other, "comments", foreign)).isEmpty();
            assertThat(packages.published(own, foreign)).isEmpty();
            assertThat(packages.trial(own, practice, "comments", foreign)).isEmpty();
            assertThat(Objects.requireNonNull(
                                    packages.active(own, Set.of(practice)).get(practice))
                            .version())
                    .isEmpty();
            // The name of the other workspace does not help either: row security sees only the bound one.
            assertThat(packages.published(other, foreign)).isEmpty();
            return true;
        });
        assertThatThrownBy(() -> bound(
                        own,
                        () -> jdbc.update(
                                "INSERT INTO workflow_head(workspace_id,workflow_key,active_version_id,setting_revision)"
                                        + " VALUES (?,'comments',?,0)",
                                own,
                                foreign)))
                .hasStackTraceContaining("foreign key constraint");
        assertThatThrownBy(() -> bound(
                        other, () -> jdbc.update("UPDATE workflow_version SET digest=digest WHERE id=?", foreign)))
                .hasStackTraceContaining("workflow versions are immutable");
    }

    @Test
    void shouldPurgeTheWorkflowsOfOneWorkspaceOnlyInItsPurge() {
        long gone = workspace("gone");
        long kept = workspace("kept");
        workflow(gone);
        workflow(kept);
        assertThatThrownBy(() -> transactions.executeWithoutResult(ignored -> purge.deleteWorkspaceData(gone)))
                .hasStackTraceContaining("lifecycle admission required");
        assertThatThrownBy(() -> bound(kept, () -> {
                    purge.deleteWorkspaceData(gone);
                    return true;
                }))
                .hasStackTraceContaining("Cannot switch workspaces");

        transactions.executeWithoutResult(ignored -> {
            owners.ofJob(987_654L);
            admission.admitWorkspacePurge(gone);
            purge.deleteWorkspaceData(gone);
        });

        for (var table : List.of("workflow_version", "workflow_head", "reviews.criterion_version")) {
            assertThat(count(gone, table)).as(table).isZero();
            assertThat(count(kept, table)).as(table).isOne();
        }
    }

    private long workflow(long workspace) {
        published.practice(workspace, "clear-words", "Say what you mean.");
        published.practice(workspace, "kind-words", "Be kind.");
        return published.publish(workspace, "comments", 1, ASKS, PACKAGE).version();
    }

    private long versionOf(long workspace, long entry) {
        return bound(
                workspace,
                () -> jdbc.queryForObject(
                        "SELECT current_version_id FROM learning_entry WHERE id=?", Long.class, entry));
    }

    private long count(long workspace, String table) {
        return bound(
                workspace,
                () -> jdbc.queryForObject(
                        "SELECT count(*) FROM " + table + " WHERE workspace_id=?", Long.class, workspace));
    }

    /** Row security shows the tables only to a transaction that is bound to the workspace. */
    private <T> T bound(long workspace, Supplier<T> work) {
        return Objects.requireNonNull(transactions.execute(ignored -> {
            owners.ofWorkspaceJob(workspace);
            return work.get();
        }));
    }

    private long workspace(String suffix) {
        var owner = persistUser("workflow-owner-" + suffix);
        return Objects.requireNonNull(
                createWorkspace("workflow-" + suffix, "Workflows", "workflow-org", AccountType.ORG, owner)
                        .getId());
    }
}
