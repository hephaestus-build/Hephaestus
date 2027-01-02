package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Told;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends.Send;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Nobody knows whether a comment is on the work, and nobody can say it in a closed workspace. */
class UnsettledSendPurgeIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private ItemPlans plans;

    @Autowired
    private ItemSends sends;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private Workspace workspace;
    private long ws;
    private long author;
    private long kept;

    @BeforeEach
    void setUpUnprovenComment() {
        ProviderUser person = persistUser("purge-author");
        author = accountId(person);
        workspace = createWorkspace("purge-send", "Purge", "purge-send-org", AccountType.ORG, person);
        ws = workspace.getId();
        kept = createWorkspace("purge-kept", "Kept", "purge-kept-org", AccountType.ORG, person)
                .getId();
        for (long each : List.of(ws, kept)) sendUnprovenComment(each);
    }

    private void sendUnprovenComment(long workspaceId) {
        var selectedKind = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
        long item = WorkFixtures.supply(
                        workspaceId, WorkFixtures.active(workspaceId, selectedKind), selectedKind, "7001", null)
                .itemId();
        var entry = new EntryKey(UUID.randomUUID(), People.person(author), Place.WORK);
        plans.reviewCompleted(
                workspaceId,
                item,
                UUID.randomUUID(),
                "review-1",
                "A",
                List.of(PlanUpdates.said(entry.problem(), Told.onWork(entry.person()))));
        assertThat(sends.send(
                        workspaceId,
                        item,
                        new Send(
                                "w1",
                                Sessions.shared(item),
                                Intent.Kind.TELL,
                                List.of(entry),
                                List.of(),
                                plans.picture(workspaceId, item).n(),
                                "The nightly job has no error path.",
                                List.of(),
                                Map.of(entry, "The nightly job"),
                                Set.of())))
                .isInstanceOf(Answer.Done.class);
        sends.attempt(workspaceId, item, "w1");
        sends.uncertain(workspaceId, item, "w1");
    }

    @Test
    void shouldEraseTheClosedWorkspaceAtItsDate() {
        Instant date = Instant.now();
        jdbc.update(
                "UPDATE workspace SET status = 'SUSPENDED', closing_at = ?, erase_after = ? WHERE id = ?",
                Timestamp.from(date.minusSeconds(60)),
                Timestamp.from(date),
                ws);

        assertThat(lifecycle.eraseClosedWorkspace(ws, date.plusSeconds(1))).isTrue();

        assertErasedWithOneUnsettledComment();
    }

    @Test
    void shouldDeleteTheWorkspaceWhenItsOwnerAsks() {
        var context = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);

        assertThat(lifecycle.purgeWorkspace(context, ownerOf(workspace))).isTrue();

        assertErasedWithOneUnsettledComment();
    }

    private void assertErasedWithOneUnsettledComment() {
        assertThat(status()).isEqualTo("PURGED");
        var owner = PostgreSQLTestContainer.ownerJdbc();
        // The owner of the tables reads both workspaces, so the row security hides nothing here.
        assertThat(owner.queryForList(
                        "SELECT workspace_id FROM send_intent WHERE workspace_id IN (?, ?)", Long.class, ws, kept))
                .as("the purge deletes the sends of its own workspace and no others")
                .containsExactly(kept);
        assertThat(owner.queryForList(
                        "SELECT CAST(new_value AS jsonb) ->> 'unsettledComments' FROM config_audit_event"
                                + " WHERE workspace_id = ? AND CAST(new_value AS jsonb) ->> 'status' = 'PURGED'",
                        String.class,
                        ws))
                .containsExactly("1");
    }

    private String status() {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT status FROM workspace WHERE id = ?", String.class, ws));
    }
}
