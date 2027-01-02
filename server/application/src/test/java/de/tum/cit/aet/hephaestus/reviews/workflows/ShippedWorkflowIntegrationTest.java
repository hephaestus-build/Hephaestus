package de.tum.cit.aet.hephaestus.reviews.workflows;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.learning.catalog.CatalogLock;
import de.tum.cit.aet.hephaestus.learning.catalog.PracticeCatalogInstallationManager;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeState;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.learning.version.RuntimePackages;
import de.tum.cit.aet.hephaestus.learning.version.ShippedWorkflows;
import de.tum.cit.aet.hephaestus.learning.version.WorkflowPin;
import de.tum.cit.aet.hephaestus.learning.version.WorkflowVersionService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

class ShippedWorkflowIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    OwnerScope owners;

    @Autowired
    TransactionOperations transactions;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    RuntimePackages runtime;

    @Autowired
    JsonMapper json;

    @Test
    void shouldGiveANewWorkspaceTheWorkflowsThatAskAboutItsPractices(
            @Autowired ApplicationEventPublisher events,
            @Autowired PracticeRepository practices,
            @Autowired WorkspaceRepository workspaces) {
        long workspace = Objects.requireNonNull(transactions.execute(ignored -> {
            var created = workspaces.saveAndFlush(Workspace.create("fresh", "Fresh", "fresh-org", AccountType.ORG));
            events.publishEvent(new WorkspaceCreatedEvent(created.getId()));
            return created.getId();
        }));
        transactions.executeWithoutResult(ignored -> {
            owners.ofWorkspaceJob(workspace);
            var installed = practices.findByWorkspaceId(workspace).stream()
                    .map(practice -> practice.getCurrentVersion().getId())
                    .toList();
            var active = runtime.active(workspace, installed).values().stream()
                    .map(selection -> selection.version().orElseThrow())
                    .collect(Collectors.groupingBy(RuntimePackages.Published::workflow, Collectors.counting()));
            // No question is about these three practices yet.
            assertThat(active.remove("default")).isEqualTo(3);
            assertThat(active.keySet()).isEqualTo(ShippedWorkflows.ASKING.keySet());
            ShippedWorkflows.ASKING.forEach((workflow, shipped) -> assertThat(
                            jdbc.queryForList("""
                    SELECT asks.key FROM workflow_head h JOIN reviews.workflow_version_criterion asks
                        ON asks.workspace_id=h.workspace_id AND asks.workflow_version_id=h.active_version_id
                    WHERE h.workspace_id=? AND h.workflow_key=? ORDER BY asks.position
                    """, String.class, workspace, workflow))
                    .isEqualTo(json.readTree(shipped.at("/files/criteria.json").asString())
                            .required("criteria")
                            .valueStream()
                            .map(one -> one.required("key").asString())
                            .toList()));
        });
    }

    /** Words that no tool knows would leave a Workflow on and never start it, and no screen would say so. */
    @Test
    void shouldStartEachShippedWorkflowAtItsEventsOnWorkOfATool(
            @Autowired ApplicationEventPublisher events,
            @Autowired WorkspaceRepository workspaces,
            @Autowired WorkflowsInUse workflows,
            @Autowired ItemDescriptorRegistry items) {
        long workspace = Objects.requireNonNull(transactions.execute(ignored -> {
            var created = workspaces.saveAndFlush(Workspace.create("started", "Started", "started", AccountType.ORG));
            events.publishEvent(new WorkspaceCreatedEvent(created.getId()));
            return created.getId();
        }));
        var on = Objects.requireNonNull(transactions.execute(ignored -> workflows.all(workspace)));
        assertThat(on)
                .extracting(WorkflowInUse::key)
                .containsExactlyInAnyOrderElementsOf(ShippedWorkflows.ASKING.keySet());
        assertThat(on).allSatisfy(workflow -> {
            var work = items.all().stream().filter(workflow::canReview).toList();
            assertThat(work).as(workflow.key()).isNotEmpty();
            var offered = work.stream()
                    .flatMap(item -> item.events().stream())
                    .map(event -> event.name().common())
                    .collect(Collectors.toSet());
            // GitHub names a submitted review as work of its own, not as an event of the pull request.
            offered.add("review_submitted");
            assertThat(offered).as(workflow.key()).containsAll(workflow.events());
            assertThat(workflow.events()).as(workflow.key()).isNotEmpty();
        });
    }

    @Test
    void shouldLeaveOutAWorkflowThatAsksAboutAPracticeWhichTheWorkspaceDoesNotHave(
            @Autowired WorkflowVersionService workflows) {
        long workspace = createWorkspace("bare", "Bare", "bare-org", AccountType.ORG, persistUser("bare-owner"))
                .getId();
        transactions.executeWithoutResult(ignored -> {
            workflows.installAsking(workspace);
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM workflow_version WHERE workspace_id=?", Long.class, workspace))
                    .isZero();
        });
    }

    @Test
    void shouldInstallOnceWithoutPracticesAndRefuseAnUnpublishedPinWithTheSameKey(
            @Autowired WorkflowVersionService workflows,
            @Autowired PracticeVersionService practices,
            @Autowired CatalogLock catalog,
            @Autowired WorkspaceLocks workspaces) {
        long workspace = createWorkspace("empty", "Empty", "empty-org", AccountType.ORG, persistUser("empty-owner"))
                .getId();
        WorkFixtures.active(workspace, new ItemKind("github.pull_request"));
        transactions.executeWithoutResult(ignored -> {
            catalog.acquire();
            assertThat(workspaces.lock(workspace)).isPresent();
            owners.ofWorkspaceJob(workspace);
            workflows.installShipped(workspace);
            workflows.installShipped(workspace);
            assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM workflow_head h JOIN workflow_version v
                    ON h.workspace_id=v.workspace_id AND h.active_version_id=v.id AND h.workflow_key=v.workflow_key
                WHERE h.workspace_id=? AND v.runtime_package IS NOT NULL AND v.version=1
                """, Long.class, workspace)).isEqualTo(15L);

            long custom = workflows.save(workspace, "default", DefinitionTestFixtures.workflowFiles("Custom."), null);
            var practice = practices.create(new PracticeVersionService.NewPractice(
                    workspace,
                    "own",
                    new PracticeKind("change"),
                    DefinitionTestFixtures.definition(),
                    null,
                    0,
                    null,
                    PracticeState.ACTIVE,
                    false,
                    new WorkflowPin(custom, "own")));
            long version = Objects.requireNonNull(practice.getCurrentVersion().getId());
            var selected = selection(workspace, version);
            assertThat(selected.version()).isEmpty();
            assertThat(selected.reason()).isEqualTo("UNSUPPORTED");

            // The offline writer records the original ID on the successor and leaves the practice pin intact.
            long successor = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO workflow_version(workspace_id,workflow_key,version,digest,files,runtime_package,created_at)
                VALUES (?, 'default', 3, repeat('f',64), '{"workflow.ts":"custom"}',
                    jsonb_build_object('convertedFrom',CAST(? AS text),'dependencies',jsonb_build_array()), now())
                RETURNING id
                """, Long.class, workspace, custom));
            jdbc.update("""
                UPDATE workflow_head SET active_version_id=?, draft_version_id=?, setting_revision=4
                WHERE workspace_id=? AND workflow_key='default'
                """, successor, custom, workspace);
            workflows.installShipped(workspace);
            assertThat(selection(workspace, version).version().orElseThrow().id())
                    .isEqualTo(successor);
            assertThat(jdbc.queryForObject("""
                SELECT draft_version_id FROM workflow_head
                WHERE workspace_id=? AND workflow_key='default' AND setting_revision=4
                """, Long.class, workspace)).isEqualTo(custom);
        });
    }

    @Test
    void shouldPreserveABlockedDefaultWhenInstallingTheCatalog(@Autowired PracticeCatalogInstallationManager catalog) {
        long workspace = createWorkspace("refusal", "Refusal", "refusal-org", AccountType.ORG, persistUser("refused"))
                .getId();
        transactions.executeWithoutResult(ignored -> {
            owners.ofWorkspaceJob(workspace);
            jdbc.update("""
                INSERT INTO workflow_head(workspace_id,workflow_key,setting_revision,active_blocked_reason)
                VALUES (?, 'default', 3, 'CONFLICT')
                """, workspace);
        });
        catalog.install(workspace);
        transactions.executeWithoutResult(ignored -> {
            owners.ofWorkspaceJob(workspace);
            assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM workflow_head WHERE workspace_id=? AND active_version_id IS NOT NULL
                """, Long.class, workspace)).isEqualTo(14L);
            assertThat(jdbc.queryForObject("""
                SELECT active_blocked_reason FROM workflow_head
                WHERE workspace_id=? AND workflow_key='default' AND setting_revision=3
                """, String.class, workspace)).isEqualTo("CONFLICT");
        });
    }

    private RuntimePackages.Selection selection(long workspace, long practiceVersion) {
        return Objects.requireNonNull(
                runtime.active(workspace, List.of(practiceVersion)).get(practiceVersion));
    }
}
