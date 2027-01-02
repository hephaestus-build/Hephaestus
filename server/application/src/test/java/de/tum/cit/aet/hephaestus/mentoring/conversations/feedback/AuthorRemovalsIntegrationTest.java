package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionResult;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.actions.outbox.CheckResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.AuthorRemovals.Shown;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackDeliveriesDTO.Removal;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Answer;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Entry;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends.Send;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.PlanUpdates;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.RestoreRows;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.server.ResponseStatusException;

/** The author of a change wants a comment of Hephaestus off it. */
class AuthorRemovalsIntegrationTest extends AbstractToolCommentIntegrationTest {
    @Autowired
    private AuthorRemovals removals;

    @Autowired
    private MeetingTransactions meetings;

    @BeforeEach
    void allowSends() {
        RestoreRows.turnOff(fixtureSql);
    }

    @ParameterizedTest
    @ValueSource(strings = {ItemKind.GITHUB_PULL_REQUEST, ItemKind.GITLAB_MERGE_REQUEST})
    void shouldRemoveTheCommentOnceWhenItsAuthorAsks(String kind) {
        var entry = commentOn(new ItemKind(kind));
        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.AVAILABLE)));

        ask("w1");
        ask("w1");
        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.ASKED)));

        assertThat(toolRemoves(new ActionResult.Done(null))).isTrue();
        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.REMOVED)));
        assertThat(entry(entry)).extracting(Entry::state, Entry::tookBack).containsExactly(Entry.State.SAID, true);

        ask("w1");
        assertThat(toolRemoves(new ActionResult.Done(null)))
                .as("nothing is left to remove")
                .isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {ItemKind.GITHUB_PULL_REQUEST, ItemKind.GITLAB_MERGE_REQUEST})
    void shouldTryAgainAfterTheToolRefused(String kind) {
        var entry = commentOn(new ItemKind(kind));
        ask("w1");
        assertThat(toolRemoves(new ActionResult.Failed(ActionStopReason.REJECTED)))
                .isTrue();
        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.FAILED)));
        assertThat(entry(entry).tookBack()).isFalse();

        ask("w1");
        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.ASKED)));
        assertThat(toolRemoves(new ActionResult.Done(null))).isTrue();
        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.REMOVED)));
    }

    /** The card of the second thing knows only the edit that told it. */
    @Test
    void shouldRemoveTheWholeCommentWhenTheAuthorNamesAnEditOfIt() {
        var entry = commentOn(new ItemKind(ItemKind.GITHUB_PULL_REQUEST));
        var second = found("review-2", "B");
        decide("w2", second);
        sends.receipt(ws, item, "w2", COMMENT, List.of());

        ask("w2");

        var asked = new Shown("w1", Removal.ASKED);
        assertThat(shown()).isEqualTo(Map.of(entry, asked, second, asked));
        assertThat(toolRemoves(new ActionResult.Done(null))).isTrue();
        assertThat(List.of(entry(entry), entry(second))).allMatch(Entry::tookBack);
    }

    @Test
    void shouldSayThatTheRemovalWaitsWhileHephaestusSendsNothing() {
        var entry = commentOn(new ItemKind(ItemKind.GITHUB_PULL_REQUEST));
        RestoreRows.turnOn(fixtureSql);

        ask("w1");

        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.HELD)));
        RestoreRows.turnOff(fixtureSql);
        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.ASKED)));
    }

    /** The backup cannot say whether the removal ran after it was taken, so the tool is asked first. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRemoveTheCommentOnceAfterARestore(boolean gone) {
        var entry = commentOn(new ItemKind(ItemKind.GITHUB_PULL_REQUEST));
        ask("w1");
        var held = ActionTestSupport.raiseBarrier(context);
        assertThat(holdsTheTool()).isTrue();
        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.HELD)));

        ActionTestSupport.liftBarrier(context, held, gone ? new CheckResult.Found(null) : new CheckResult.Absent());
        ask("w1");

        assertThat(toolRemoves(new ActionResult.Done(null))).isEqualTo(!gone);
        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", Removal.REMOVED)));
        ask("w1");
        assertThat(toolRemoves(new ActionResult.Done(null))).isFalse();
    }

    @Test
    void shouldNotKnowASendThatWroteNoComment() {
        commentOn(new ItemKind(ItemKind.GITHUB_PULL_REQUEST));

        assertThatThrownBy(() -> ask("w9")).isInstanceOf(EntityNotFoundException.class);

        assertThat(toolRemoves(new ActionResult.Done(null))).isFalse();
    }

    /** The comment is still there, so the answer yes means that the removal did not happen. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldAskAPersonWhetherTheCommentIsThereWhenNobodyCanProveTheRemoval(boolean there) {
        var entry = commentOn(new ItemKind(ItemKind.GITHUB_PULL_REQUEST));
        ask("w1");
        assertThat(toolRemoves(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED)))
                .isTrue();
        assertThat(entry(entry).unsure()).isTrue();

        sends.settle(ws, item, Objects.requireNonNull(entry(entry).held()), author, there);

        assertThat(shown()).isEqualTo(Map.of(entry, new Shown("w1", there ? Removal.FAILED : Removal.REMOVED)));
    }

    /** The shared session and the author want the same comment off the work at the same time. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLetOneOfTheSessionAndTheAuthorRemoveTheComment(boolean authorFirst) {
        var entry = commentOn(new ItemKind(ItemKind.GITHUB_PULL_REQUEST));
        plans.disputeDecided(
                ws, item, UUID.randomUUID(), List.of(PlanUpdates.gone(entry.problem(), ItemPlans.Became.WITHDRAWN)));
        var takeBack = new Send(
                "w2",
                Sessions.shared(item),
                Intent.Kind.TAKE_BACK,
                List.of(entry),
                List.of(),
                plans.picture(ws, item).n(),
                "",
                List.of(),
                Map.of(),
                Set.of());
        Supplier<Boolean> session = () -> sends.send(ws, item, takeBack) instanceof Answer.Done;
        Supplier<Boolean> wish = () -> {
            try {
                ask("w1");
                return true;
            } catch (ResponseStatusException refused) {
                return false;
            }
        };

        var met = meetings.meet(
                Tx.stopping(authorFirst ? wish : session, "item_news_head"), Tx.running(authorFirst ? session : wish));

        assertThat(met.secondWaited()).isTrue();
        assertThat(List.of(met.first(), met.second())).containsExactly(true, false);
        assertThat(entry(entry).state()).isEqualTo(Entry.State.SAYING);
    }

    private Map<?, Shown> shown() {
        return removals.shown(ws, item);
    }

    private void ask(String key) {
        transactions.executeWithoutResult(_ -> removals.ask(ws, item, key));
    }
}
