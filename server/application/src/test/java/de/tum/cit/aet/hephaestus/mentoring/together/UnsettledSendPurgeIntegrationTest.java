package de.tum.cit.aet.hephaestus.mentoring.together;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans.ProblemUpdate;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends.Send;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeBlockedException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** A purge keeps the only record of a comment that can be on the work, until a person says whether it is there. */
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
    private long item;

    @BeforeEach
    void setUpUnprovenComment() {
        User person = persistUser("purge-author");
        author = accountId(person);
        workspace = createWorkspace("purge-send", "Purge", "purge-send-org", AccountType.ORG, person);
        ws = workspace.getId();
        var selectedKind = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
        item = WorkFixtures.supply(ws, WorkFixtures.active(ws, selectedKind), selectedKind, "7001", null)
                .itemId();
        var entry = new EntryKey(UUID.randomUUID(), People.person(author), Place.WORK);
        plans.reviewCompleted(
                ws,
                item,
                "review-1",
                "A",
                List.of(new ProblemUpdate(
                        entry.problem(), List.of(entry.person()), true, false, false, null, List.of("nightly"))));
        assertThat(sends.send(
                        ws,
                        item,
                        new Send(
                                "w1",
                                Sessions.shared(item),
                                Intent.Kind.TELL,
                                List.of(entry),
                                List.of(),
                                plans.picture(ws, item).n(),
                                "The nightly job has no error path.",
                                List.of(),
                                Map.of())))
                .isInstanceOf(Answer.Done.class);
        sends.attempt(ws, item, "w1");
        sends.uncertain(ws, item, "w1");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldPurgeOnlyAfterAPersonSaidWhetherTheCommentIsThere(boolean posted) {
        assertThatThrownBy(() -> lifecycle.purgeWorkspace(workspace.getWorkspaceSlug()))
                .isInstanceOf(WorkspacePurgeBlockedException.class)
                .hasMessageContaining("say whether the comment is there");

        // The refusal changed nothing, so the person can still answer.
        assertThat(status()).isEqualTo("ACTIVE");
        assertThat(sends.hold(ws, item, "w1").orElseThrow().state()).isEqualTo(Intent.State.UNCERTAIN);

        sends.settle(ws, item, "w1", author, posted);
        lifecycle.purgeWorkspace(workspace.getWorkspaceSlug());

        assertThat(status()).isEqualTo("PURGED");
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList("SELECT intent_key FROM send_intent WHERE workspace_id = ?", String.class, ws))
                .isEmpty();
    }

    private String status() {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT status FROM workspace WHERE id = ?", String.class, ws));
    }
}
