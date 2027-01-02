package de.tum.cit.aet.hephaestus.reviews.workflows;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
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
            @Autowired LearningEntries learning,
            @Autowired WorkspaceRepository workspaces) {
        long workspace = Objects.requireNonNull(transactions.execute(ignored -> {
            var created = workspaces.saveAndFlush(Workspace.create("fresh", "Fresh", "fresh-org", AccountType.ORG));
            events.publishEvent(new WorkspaceCreatedEvent(created.getId()));
            return created.getId();
        }));
        transactions.executeWithoutResult(ignored -> {
            owners.ofWorkspaceJob(workspace);
            var installed = learning.inUse(workspace).stream()
                    .filter(entry -> entry.type() == LearningType.PRACTICE)
                    .map(LearningEntries.Entry::versionId)
                    .toList();
            var active = runtime.active(workspace, installed).values().stream()
                    .flatMap(selection -> selection.version().stream())
                    .collect(Collectors.groupingBy(RuntimePackages.Published::workflow, Collectors.counting()));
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
            var work = items.all().stream()
                    .filter(item -> workflow.canReview(item, items.declared(item.kind())))
                    .toList();
            assertThat(work).as(workflow.key()).isNotEmpty();
            var offered = work.stream()
                    .flatMap(item -> items.declared(item.kind()).events().keySet().stream())
                    .map(EventType::wire)
                    .collect(Collectors.toSet());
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
}
