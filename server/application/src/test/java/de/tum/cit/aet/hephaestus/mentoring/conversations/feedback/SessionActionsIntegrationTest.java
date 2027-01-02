package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionResult;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.actions.spi.IntegrationActions.TakeBack;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.queries.ObservedItems;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.PointsOnWork.Points;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackPlanDTO.Removal;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSwitchFixtures;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.CommentRemovals;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Entry;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspacePurgeBlockedException;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RestoreRows;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * A comment of the shared session goes from the plan through the outbox of the integrations to the tool, and its receipt
 * ends it in the plan. Only the tool and the question whether a point may be written have fixed answers.
 */
class SessionActionsIntegrationTest extends AbstractToolCommentIntegrationTest {
    private static final String SLUG = "tool-comment";

    @Autowired
    private OwnerScope owners;

    @Autowired
    private Members members;

    @Autowired
    private ObservedItems items;

    @Autowired
    private FeedbackDecisions decisions;

    @Autowired
    private QuestionMeters questions;

    @Autowired
    private CommentRemovals comments;

    @Autowired
    private OutboundEgressGuard egress;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private MeetingTransactions meetings;

    private EntryKey entry;
    private CommentTool tool;
    private ActionTestSupport.Outbox outbox;

    @BeforeEach
    void connectTheTool() {
        RestoreRows.turnOff(fixtureSql);
        entry = changeOf(new ItemKind(ItemKind.GITHUB_PULL_REQUEST));
        MentoringSwitchFixtures.allowShared(ws, connection);
        var points = mock(PointsOnWork.class);
        when(points.hold(anyLong(), any())).thenReturn(new Points(Map.of(), Map.of()));
        when(points.prepare(anyLong(), any())).thenReturn(ScopedValue.where(ScopedValue.newInstance(), true));
        tool = new CommentTool(hephaestus(), item);
        outbox = ActionTestSupport.outbox(
                context,
                tool,
                tool.integration(),
                new SessionActions(sends, points, owners, members, items, decisions, questions));
    }

    @Test
    void shouldSayTheEntryFromTheReceiptAndSendOnceWhenTheAnswerOfTheToolWasLost() {
        tool.losesAnswer = true;
        say();
        assertThat(tool.writes).as("a decision only saves").isEmpty();

        assertThat(run()).containsInstanceOf(ActionResult.Reread.class);
        assertThat(entry(entry).state()).isEqualTo(Entry.State.SAYING);
        assertThat(run()).containsInstanceOf(ActionResult.Done.class);

        assertThat(entry(entry))
                .extracting(Entry::state, Entry::receipt)
                .containsExactly(Entry.State.SAID, "comment-1");
        assertThat(intent().state()).isEqualTo(Intent.State.CONFIRMED);
        assertThat(run()).isEmpty();
        assertThat(tool.writes)
                .as("one write, and no transaction holds a lock while the tool answers")
                .containsExactly(false);
    }

    @Test
    void shouldHoldTheEntryAndSendNothingAgainWhenNobodyCanProveTheWrite() {
        tool.losesAnswer = true;
        say();
        run();
        tool.forget();

        while (run().isPresent()) {}

        assertThat(intent().state()).isEqualTo(Intent.State.UNCERTAIN);
        assertThat(entry(entry))
                .extracting(Entry::state, Entry::held, Entry::unsure)
                .containsExactly(Entry.State.SAYING, "w1", true);
        assertThat(tool.writes).hasSize(1);
    }

    @Test
    void shouldSendNothingAndFreeTheEntryWhenTheWorkChangedAfterTheDecision() {
        say();
        plans.push(ws, item, "push-1", "B");

        assertThat(run()).isPresent();

        assertThat(tool.writes).isEmpty();
        assertThat(intent().state()).isEqualTo(Intent.State.NOT_ATTEMPTED);
        assertThat(entry(entry)).extracting(Entry::state, Entry::held).containsExactly(Entry.State.PLANNED, null);
    }

    @Test
    void shouldRemoveTheCommentOnlyAfterTheHoldOnSendsEnds() {
        var removals = new AuthorRemovals(plans, sends, comments, outbox.actions(), egress, Clock.systemUTC());
        say();
        run();
        transactions.executeWithoutResult(_ -> removals.ask(ws, item, "w1"));
        RestoreRows.turnOn(fixtureSql);
        try {
            assertThat(removals.shown(ws, item))
                    .hasEntrySatisfying(
                            entry, shown -> assertThat(shown.state()).isEqualTo(Removal.HELD));
            assertThat(run()).containsInstanceOf(ActionResult.Defer.class);
            assertThat(tool.comments()).isEqualTo(1);
        } finally {
            RestoreRows.turnOff(fixtureSql);
        }

        assertThat(run()).containsInstanceOf(ActionResult.Done.class);

        assertThat(tool.comments()).isZero();
        assertThat(removals.shown(ws, item))
                .hasEntrySatisfying(entry, shown -> assertThat(shown.state()).isEqualTo(Removal.REMOVED));
    }

    @Test
    void shouldStillRemoveAnOldCommentAndKnowThatItIsGone() {
        var removals = new AuthorRemovals(plans, sends, comments, outbox.actions(), egress, Clock.systemUTC());
        say();
        run();
        ActionTestSupport.pruneEnded(context, Duration.ZERO);

        transactions.executeWithoutResult(_ -> removals.ask(ws, item, "w1"));
        assertThat(run()).containsInstanceOf(ActionResult.Done.class);
        ActionTestSupport.pruneEnded(context, Duration.ZERO);

        assertThat(tool.comments()).isZero();
        assertThat(transactions.<TakeBack>execute(
                        _ -> outbox.actions().takeBack(ws, Long.toString(item), "comment-1", "again", Instant.now())))
                .isEqualTo(TakeBack.GONE);
    }

    @Test
    void shouldStartNoWriteAfterThePurgeReadWhichWritesStarted() {
        say();

        var met = meetings.meet(Tx.stopping(this::purge, "AND write_started_at IS NOT NULL"), Tx.running(this::run));

        assertThat(met.secondWaited()).as("the start waits for the purge").isTrue();
        assertThat(tool.writes).isEmpty();
        assertNothingIsLeftToSend();
    }

    @Test
    void shouldRefuseThePurgeThatMeetsTheStartOfAWrite() {
        say();
        var refused = new CountDownLatch(1);
        tool.whenWritten = () -> {
            try {
                assertThat(refused.await(30, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException stopped) {
                throw new IllegalStateException(stopped);
            }
        };

        var met = meetings.meet(Tx.stopping(this::run, "UPDATE agent_action SET write_started_at"), Tx.running(() -> {
            try {
                return catchThrowable(this::purge);
            } finally {
                refused.countDown();
            }
        }));

        assertThat(met.secondWaited()).as("the purge waits for the start").isTrue();
        assertThat(met.second()).isInstanceOf(WorkspacePurgeBlockedException.class);
        assertThat(entry(entry).state()).isEqualTo(Entry.State.SAID);
        assertThat(tool.writes).hasSize(1);
    }

    @Test
    void shouldEndAWaitingCommentWithItsWorkspaceAndNeverSendIt() {
        say();

        purge();

        assertNothingIsLeftToSend();
        assertThat(run()).isEmpty();
        assertThat(tool.writes).isEmpty();
    }

    /** The server stopped before the write, and the owner deleted the workspace meanwhile. Nobody can resume it. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldStartNoWriteAfterARestartWhenTheDeletionOfTheWorkspaceIsStored(boolean claimed) {
        say();
        if (claimed) assertThat(jdbc.update("""
                UPDATE agent_action SET state = 'EXECUTING', lease_epoch = lease_epoch + 1, attempts = attempts + 1,
                    leased_until = now() - interval '1 minute'
                WHERE workspace_id = ? AND lane_key = ?
                """, ws, lane())).isOne();
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED', deletion_requested_at = now() WHERE id = ?", ws);

        assertThat(run()).isPresent();

        assertThat(tool.writes).isEmpty();
        assertThat(intent().state()).isEqualTo(Intent.State.NOT_ATTEMPTED);
        assertThat(lifecycle.finishStoppedDeletion(ws, Instant.now().plusSeconds(60)))
                .as("nothing uncertain holds the deletion")
                .isTrue();
    }

    private void say() {
        decide("w1", entry);
        transactions.executeWithoutResult(_ -> queue(outbox.actions(), "w1"));
    }

    private Intent intent() {
        return sends.hold(ws, item, "w1").orElseThrow();
    }

    private String lane() {
        return "integration:" + ws + ":" + connection + ":do:w1";
    }

    private Optional<ActionResult> run() {
        ActionTestSupport.due(jdbc, lane());
        return ActionTestSupport.runLane(context, outbox.executor(), jdbc, lane());
    }

    private Object purge() {
        return WorkspacePurgeFixture.purgeIdle(lifecycle, SLUG);
    }

    private void assertNothingIsLeftToSend() {
        for (String table : List.of("send_intent", "agent_action"))
            assertThat(Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                            .queryForObject(
                                    "SELECT count(*) FROM " + table + " WHERE workspace_id = ?", Long.class, ws)))
                    .as(table)
                    .isZero();
    }
}
